"""Terrazzo's MCP server: this Home Assistant only, for the one user the owner picked.

Off until **Configure → MCP server user** names a user. From then on `/api/terrazzo/mcp` accepts
Home Assistant access tokens (a long-lived token, or one from HA's own OAuth sign-in) of that user
and of nobody else, and acts with that user's permissions on this instance. There is no address
to point it at another instance, no credential of its own and nothing stored: it is pinned to the
Home Assistant serving it, and removing the user from the option switches it off at once.
"""
import json
import time
from pathlib import Path

from aiohttp import ClientError, ClientTimeout, web
from homeassistant.auth.permissions.const import POLICY_CONTROL, POLICY_READ
from homeassistant.components.http import HomeAssistantView
from homeassistant.components.http.ban import process_wrong_login
from homeassistant.config_entries import ConfigEntryState
from homeassistant.core import Context
from homeassistant.exceptions import HomeAssistantError, Unauthorized
from homeassistant.helpers import device_registry as dr
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers.aiohttp_client import async_get_clientsession

from . import addon_designs, design_server, edits, mcp, preview_data, preview_rules
from .const import CONF_MCP_USER, DOMAIN, MCP_FULL, MCP_METADATA_URL, MCP_URL, PANEL_URL_PATH, mcp_access

SERVER_VERSION = json.loads((Path(__file__).parent / "manifest.json").read_text())["version"]


def _mcp_options(hass):
    for entry in hass.config_entries.async_entries(DOMAIN):
        if entry.state is ConfigEntryState.LOADED:
            return entry.options
    return {}


def _pinned_user_id(hass):
    return _mcp_options(hass).get(CONF_MCP_USER) or None


def _origin(request):
    return f"{request.url.scheme}://{request.url.host}" + (
        f":{request.url.port}" if request.url.port and not request.url.is_default_port() else ""
    )


def _json(body, status=200, headers=None):
    return web.json_response(body, status=status, headers=headers)


MAX_MCP_CLIENTS = 20


def mcp_client(hass, user_id, user_agent, message):
    """Which harness is on the other end, for the sessions it works on (`edit_sessions.agent_client`):
    the `clientInfo` it sent with `initialize`, remembered for its later requests by its User-Agent
    (requests are stateless here), else the User-Agent's first product. MCP doesn't say which model
    a harness runs, so the model stays unknown."""
    known = hass.data.setdefault(DOMAIN, {}).setdefault("mcp_clients", {})
    key = (user_id, user_agent or "")
    params = message.get("params") if isinstance(message, dict) else None
    info = params.get("clientInfo") if isinstance(params, dict) else None
    if isinstance(message, dict) and message.get("method") == "initialize" and isinstance(info, dict):
        known.pop(key, None)
        known[key] = {"name": info.get("title") or info.get("name"), "version": info.get("version")}
        while len(known) > MAX_MCP_CLIENTS:
            known.pop(next(iter(known)))
    found = known.get(key)
    if found is None and user_agent:
        name, _, version = user_agent.split(" ", 1)[0].partition("/")
        found = {"name": name, "version": version or None}
    return edits.edit_sessions.agent_client(edits.edit_sessions.HARNESS, **(found or {}))


class TerrazzoMcpView(HomeAssistantView):
    """MCP's Streamable HTTP transport, stateless: one JSON-RPC message per POST."""

    url = MCP_URL
    name = "api:terrazzo:mcp"
    # Authenticated here instead of by HA's middleware, so a refusal can carry MCP's
    # `WWW-Authenticate` pointer to the OAuth metadata and only the pinned user gets through.
    requires_auth = False

    def __init__(self, hass):
        self.hass = hass

    async def post(self, request):
        hass = self.hass
        pinned = _pinned_user_id(hass)
        if pinned is None:
            return _json({"error": "Terrazzo's MCP server is off"}, status=404)
        # MCP's DNS-rebinding rule: a browser page may only call from this instance's own origin.
        if (origin := request.headers.get("Origin")) and origin != _origin(request):
            return _json({"error": "Cross-origin MCP requests are refused"}, status=403)
        user = self._user(request)
        if user is None:
            if request.headers.get("Authorization"):
                # A wrong token counts towards HA's own login-attempt ban, as on its other APIs.
                await process_wrong_login(request)
            metadata = f"{_origin(request)}{MCP_METADATA_URL}"
            return _json(
                {"error": "A Home Assistant access token is required"},
                status=401,
                headers={"WWW-Authenticate": f'Bearer resource_metadata="{metadata}"'},
            )
        if user.id != pinned or not user.is_active:
            return _json({"error": "This MCP server is pinned to another Home Assistant user"}, status=403)
        try:
            message = await request.json()
        except ValueError:
            return _json(
                {"jsonrpc": "2.0", "id": None, "error": {"code": mcp.PARSE_ERROR, "message": "Invalid JSON"}},
                status=400,
            )
        if isinstance(message, list):
            return _json(
                {"jsonrpc": "2.0", "id": None,
                 "error": {"code": mcp.INVALID_REQUEST, "message": "Batches aren't supported"}},
                status=400,
            )
        client = mcp_client(hass, user.id, request.headers.get("User-Agent"), message)
        # The user or profile can change while the request body is being read.
        options = _mcp_options(hass)
        if options.get(CONF_MCP_USER) != user.id:
            return _json({"error": "MCP access changed"}, status=403)
        home = HassHome(hass, user, _origin(request), client)
        if mcp_access(options) != MCP_FULL:
            home.offered_tools = mcp.DRAFT_TOOLS
        response = await mcp.handle(message, home, SERVER_VERSION)
        if response is None:
            return web.Response(status=202)
        return _json(response)

    async def get(self, request):
        # No server-initiated stream: every answer comes back on its POST.
        return web.Response(status=405, headers={"Allow": "POST"})

    async def delete(self, request):
        return web.Response(status=405, headers={"Allow": "POST"})

    def _user(self, request):
        header = request.headers.get("Authorization", "")
        scheme, _, token = header.partition(" ")
        if scheme.lower() != "bearer" or not token:
            return None
        refresh_token = self.hass.auth.async_validate_access_token(token.strip())
        return refresh_token.user if refresh_token is not None else None


class TerrazzoMcpMetadataView(HomeAssistantView):
    """OAuth protected-resource metadata (RFC 9728): Home Assistant itself issues the tokens."""

    url = MCP_METADATA_URL
    name = "api:terrazzo:mcp:metadata"
    requires_auth = False

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request):
        if _pinned_user_id(self.hass) is None:
            return _json({"error": "Terrazzo's MCP server is off"}, status=404)
        base = _origin(request)
        return _json(
            {
                "resource": f"{base}{MCP_URL}",
                "authorization_servers": [base],
                "bearer_methods_supported": ["header"],
                "resource_name": f"Terrazzo for {self.hass.config.location_name}",
            }
        )


def _started(session):
    """A session just opened, with the dashboard it starts from: an agent drafts from this without
    calling get_dashboard or get_edit_session first."""
    result = edits.edit_sessions.summary(session)
    result["dashboard"] = session["baseline"]
    result["next"] = (
        "Draft from dashboard (its current config) and submit_draft your edits to it with "
        "this session_id; no need to read it again."
    )
    return result


class HassHome:
    """What the MCP tools may see and do: this instance, through one user's permissions."""

    # The tool names the agent on the other end has, for the `next` hints it is given; None for
    # all of them (Terrazzo's own MCP server). See `edit_sessions.next_step`.
    offered_tools = None

    def __init__(self, hass, user, base_url, client=None):
        self._hass = hass
        self._user = user
        self._base_url = base_url
        # Which agent this is (`edit_sessions.agent_client`), recorded on the sessions it touches.
        self._client = client
        self.name = hass.config.location_name

    def _can(self, entity_id, policy):
        return self._user.permissions.check_entity(entity_id, policy)

    def states(self):
        return [
            _entity(state)
            for state in self._hass.states.async_all()
            if self._can(state.entity_id, POLICY_READ)
        ]

    def device_info(self, entity_id):
        """The registry facts design matching reads (`DeviceInfo`), or None for an unregistered entity."""
        entry = er.async_get(self._hass).async_get(entity_id)
        if entry is None:
            return None
        device = dr.async_get(self._hass).async_get(entry.device_id) if entry.device_id else None
        return {
            "integration": entry.platform,
            "manufacturer": device.manufacturer if device else None,
            "model": device.model if device else None,
            "translationKey": entry.translation_key,
        }

    async def design_index(self):
        """The card design library's suggestion index, cached a few minutes; None when unreachable.
        The request carries nothing about this home: the matching happens here."""
        cached = self._hass.data.setdefault(DOMAIN, {}).get(_DESIGN_INDEX)
        now = time.monotonic()
        if cached and now - cached[0] < DESIGN_INDEX_FOR:
            return cached[1]
        try:
            async with async_get_clientsession(self._hass).get(
                DESIGN_INDEX_URL, timeout=ClientTimeout(total=10)
            ) as response:
                response.raise_for_status()
                index = await response.json(content_type=None)
        except (ClientError, TimeoutError, ValueError):
            return cached[1] if cached else None
        self._hass.data[DOMAIN][_DESIGN_INDEX] = (now, index)
        return index

    async def published_designs(self):
        """The designs the card design library serves anyone (`mcp.published_designs`: its own and
        those people shared, never a private one), cached an hour; None when it can't be reached.
        Read only to check a draft's design ids, so the library's manifest isn't fetched otherwise."""
        cached = self._hass.data.setdefault(DOMAIN, {}).get(_DESIGN_MANIFEST)
        now = time.monotonic()
        if cached and now - cached[0] < DESIGN_MANIFEST_FOR:
            return cached[1]
        try:
            async with async_get_clientsession(self._hass).get(
                DESIGN_MANIFEST_URL, timeout=ClientTimeout(total=20)
            ) as response:
                response.raise_for_status()
                body = await response.read()
            # A large JSON document: parsed off the event loop.
            published = await self._hass.async_add_executor_job(mcp.published_designs, body)
        except (ClientError, TimeoutError, ValueError):
            return cached[1] if cached else None
        self._hass.data[DOMAIN][_DESIGN_MANIFEST] = (now, published)
        return published

    def _addon(self):
        """The Card Designs add-on's app API as this person (`addon_designs.AddonDesigns`)."""

        async def request(method, path, body):
            return await design_server.async_as_user(self._hass, self._user, method, path, body)

        return addon_designs.AddonDesigns(request)

    async def own_designs(self):
        """This person's designs in the Card Designs add-on, with their publish state
        (`addon_designs.summarize`); None when there is no add-on they can use (none running, or
        not an administrator) or it couldn't list them."""
        try:
            return await self._addon().designs()
        except (addon_designs.NoAddon, addon_designs.Refused):
            return None

    async def publish_design(self, ui_id, card, states, style):
        """Publishes UI Builder design [ui_id] privately for this person (`addon_designs.publish`):
        never shared, no dashboard saved."""
        try:
            return await self._addon().publish(ui_id, card, states, style)
        except addon_designs.NoAddon as failure:
            raise mcp.NoDesignAddon(str(failure)) from failure
        except addon_designs.Refused as failure:
            raise mcp.DesignRefused(str(failure), failure.status) from failure

    def state(self, entity_id):
        state = self._hass.states.get(entity_id)
        if state is None or not self._can(entity_id, POLICY_READ):
            return None
        return _entity(state)

    async def switch(self, service, entity_id):
        if not self._can(entity_id, POLICY_CONTROL):
            raise mcp.Unauthorized(f"Your Home Assistant user may not control {entity_id}")
        try:
            # `homeassistant.*` dispatches to the entity's own domain, scenes and scripts included.
            await self._hass.services.async_call(
                "homeassistant",
                service,
                {"entity_id": entity_id},
                blocking=True,
                context=Context(user_id=self._user.id),
            )
        except Unauthorized as failure:
            raise mcp.Unauthorized(f"Your Home Assistant user may not control {entity_id}") from failure
        except HomeAssistantError as failure:
            raise mcp.ToolError(f"Home Assistant refused {service} for {entity_id}: {failure}") from failure

    def _dashboards(self):
        return edits.visible_dashboards(self._hass, self._user)

    def dashboards(self):
        listed = []
        for url_path, (_, config) in self._dashboards().items():
            title = config.get("title") if isinstance(config, dict) else None
            listed.append(
                {
                    "url_path": url_path,
                    "title": title or ("Overview" if url_path is None else url_path),
                    "terrazzo_url": f"{self._base_url}/{PANEL_URL_PATH}?dashboard={url_path or ''}",
                }
            )
        return sorted(listed, key=lambda item: (item["url_path"] is not None, item["title"].casefold()))

    async def dashboard(self, url_path):
        found = self._dashboards().get(edits.dashboard_key(url_path))
        if found is None:
            raise mcp.ToolError(f"No dashboard {url_path or 'Overview'}; use list_dashboards")
        try:
            return await found[0].async_load(False)
        except HomeAssistantError as failure:
            # ConfigNotFound: Home Assistant generates this dashboard; it has no saved cards.
            raise mcp.ToolError(
                f"Dashboard {url_path or 'Overview'} has no saved configuration: {failure}"
            ) from failure


    def _linked(self, session):
        """[session] with the links that open its newest draft, once it has one."""
        if session["drafts"]:
            session.update(edits.edit_sessions.draft_links(self._base_url, session["session_id"]))
        return session

    def edit_sessions(self):
        try:
            return [
                self._linked(session)
                for session in edits.open_sessions_for_agent(self._hass, self._user)
            ]
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure

    async def start_edit_session(self, url_path, request):
        try:
            session = await edits.async_start(self._hass, self._user, url_path, request, answered=True)
            edits.agent_seen(self._hass, self._user, session["id"], "Started the session", self._client)
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure
        return _started(session)

    async def start_new_dashboard(self, title, request):
        try:
            session = await edits.async_start(
                self._hass, self._user, None, request, {"kind": edits.edit_sessions.NEW_DASHBOARD, "title": title},
                answered=True,
            )
            edits.agent_seen(self._hass, self._user, session["id"], "Started the session", self._client)
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure
        return _started(session)

    async def edit_session(self, session_id):
        try:
            edits.agent_seen(self._hass, self._user, session_id, "Reading the request", self._client)
            return self._linked(
                await edits.async_session_for_agent(
                    self._hass, self._user, session_id, self.offered_tools
                )
            )
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure

    async def submit_draft(self, session_id, config, summary):
        try:
            draft = edits.submit(self._hass, self._user, session_id, config, summary)
            edits.agent_seen(self._hass, self._user, session_id, "Draft submitted", self._client)
            await edits.async_notice_draft(self._hass, session_id, draft)
        except edits.edit_sessions.Closed as failure:
            raise mcp.SessionClosed(str(failure), failure.url_path) from failure
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure
        warnings = edits.missing_entity_warnings(self._hass, self._user, config)
        return {
            "draft_id": draft["id"],
            "status": "submitted",
            **({"warnings": warnings} if warnings else {}),
            **edits.edit_sessions.draft_links(self._base_url, session_id),
            "next": edits.edit_sessions.draft_submitted_next(self.offered_tools),
        }

    async def apply_draft(self, session_id, draft_id, person_request=None):
        """Applies [draft_id] for this user, as they asked their agent to (`edits.async_agent_apply`:
        administrators only, a draft the app has shown them or [person_request], their words asking
        for it, the dashboard unchanged)."""
        try:
            session = await edits.async_agent_apply(
                self._hass, self._user, session_id, draft_id, person_request
            )
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure
        return {
            "draft_id": draft_id,
            "status": session["status"],
            "next": (
                "Applied: the dashboard uses this draft now. Tell the person; they can undo it "
                "from the session in the Terrazzo app or panel."
            ),
        }

    async def draft_render(self, session_id):
        """The newest draft drawn: by the person's app when it has drawn that draft (their cards
        and states), else by the design server with made-up sample states, so an agent working
        alone still sees it. None before the first draft. See `mcp.draft_render_result`."""
        try:
            latest = edits.latest_draft(self._hass, self._user, session_id)
            shared = edits.draft_render(self._hass, self._user, session_id)
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure
        if latest is None:
            return None
        draft_id, config = latest
        if shared is not None and shared[0] == draft_id:
            return {"draft_id": draft_id, "drawn_by": mcp.DRAWN_BY_APP, "pngs": [shared[1]]}
        # Drawn once per draft, whether it worked or not: an agent polling for the person's own
        # render doesn't ask the design server again each time.
        cache = self._hass.data.setdefault(DOMAIN, {}).setdefault(_SAMPLE_RENDERS, {})
        key = (session_id, draft_id)
        if key not in cache:
            cache[key] = await self._sample_render(config)
            while len(cache) > SAMPLE_RENDERS_KEPT:
                cache.pop(next(iter(cache)))
        return {"draft_id": draft_id, **cache[key]}

    async def preview_data(self, session_id, url_path, entities, inline):
        """The data that draws [session_id]'s newest draft, or the dashboard at [url_path], with
        what this home shows its user now. Only reads. See `preview_rules.result`."""
        if session_id is None:
            config, of = await self.dashboard(url_path), {"url_path": url_path}
        else:
            try:
                latest = edits.latest_draft(self._hass, self._user, session_id)
            except edits.SessionError as failure:
                raise mcp.ToolError(str(failure)) from failure
            if latest is None:
                raise mcp.ToolError(
                    "There's no draft yet: submit_draft first, or pass the dashboard's url_path"
                )
            config, of = latest[1], {"draft_id": latest[0]}
        data, missing = await preview_data.async_snapshot(self._hass, self._user, config, entities)
        data["of"] = of
        link = None if inline else preview_data.link(self._hass, self._base_url, data)
        return preview_rules.result(data, link, missing, inline)

    def image_links(self, pngs):
        """A short-lived link to each of [pngs], for an agent whose tools can't return images; none
        when this instance doesn't know its own address."""
        return preview_data.links(self._hass, self._base_url, pngs)

    async def request_screenshot(self, session_id, reason):
        """Asks the person to share their screen and waits a little for their tap: (the share, its
        PNG or None). See `mcp.screenshot_result`."""
        try:
            request = edits.request_screenshot(self._hass, self._user, session_id, reason)
            edits.agent_seen(self._hass, self._user, session_id, "Asking to see your screen", self._client)
            return await edits.async_await_screenshot(self._hass, self._user, session_id, request["id"])
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure

    async def await_screenshot(self, session_id, screenshot_id):
        try:
            return await edits.async_await_screenshot(self._hass, self._user, session_id, screenshot_id)
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure

    async def _sample_render(self, config):
        """[config] drawn by the design server with sample states. Only the config is sent; the
        states are invented there. Unreachable or undrawable: no pictures, and why."""
        try:
            async with async_get_clientsession(self._hass).post(
                DRAFT_RENDER_URL, json={"dashboard": config}, timeout=ClientTimeout(total=30)
            ) as response:
                if response.status == 422:
                    return {"drawn_by": mcp.DRAWN_BY_SAMPLE, "pngs": [], "reason": (await response.text())[:500]}
                response.raise_for_status()
                body = await response.json(content_type=None)
        except (ClientError, TimeoutError, ValueError) as failure:
            return {"drawn_by": None, "pngs": [], "reason": f"The design server couldn't draw it: {failure}"}
        return mcp.sample_render(body)

    async def await_request(self, since):
        try:
            return await edits.async_await_request(self._hass, self._user, since)
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure

    async def await_feedback(self, session_id, since):
        try:
            return await edits.async_await_feedback(self._hass, self._user, session_id, since)
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure

    def send_message(self, session_id, text):
        try:
            edits.agent_message(self._hass, self._user, session_id, text)
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure
        return {"status": "sent"}

    def set_status(self, session_id, status):
        try:
            edits.agent_seen(self._hass, self._user, session_id, status, self._client)
        except edits.SessionError as failure:
            raise mcp.ToolError(str(failure)) from failure
        return {"status": "shown"}


# The public card design library's suggestion index (what remote-compose-card.js reads), and
# how long a fetched copy is used.
DESIGN_SERVER_URL = "https://ha.coo.ee"
DESIGN_INDEX_URL = DESIGN_SERVER_URL + "/designs/v1/suggestions.json"
# Draws a draft's cards with sample states when no app has drawn it (`HassHome.draft_render`).
DRAFT_RENDER_URL = DESIGN_SERVER_URL + "/api/studio/render-dashboard"
_SAMPLE_RENDERS = "sample_renders"
SAMPLE_RENDERS_KEPT = 20
DESIGN_INDEX_FOR = 600
_DESIGN_INDEX = "design_index"
# Every design the library serves anyone, for checking a draft's design ids (`published_designs`).
DESIGN_MANIFEST_URL = DESIGN_SERVER_URL + "/designs/v1/manifest.json"
DESIGN_MANIFEST_FOR = 3600
_DESIGN_MANIFEST = "design_manifest"


def _entity(state):
    return {
        "entity_id": state.entity_id,
        "state": state.state,
        "attributes": dict(state.attributes),
        "last_changed": state.last_changed.isoformat(),
    }
