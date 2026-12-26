"""Edit sessions in Home Assistant: where they are kept, the dashboards they change, and the
WebSocket commands the phone app and the panel use (docs/architecture/dashboard-editing.md).

Every command runs as the signed-in user of the connection it arrives on: anyone who can see a
dashboard can start a session on it, read it and leave notes; only an administrator can apply or
undo a draft, which is Home Assistant's own rule for saving a dashboard. The MCP server reaches
the same sessions as its pinned user (`mcp_view.py`); its agent applies a draft only for an
administrator the app or panel has shown that draft to (`terrazzo/edit/seen`) or who told it to
(`async_agent_apply`).
"""
import asyncio
import base64
import binascii
import copy
import time

import voluptuous as vol
from aiohttp import ClientError, ClientTimeout
from homeassistant.auth.permissions.const import POLICY_READ
from homeassistant.components import websocket_api
from homeassistant.core import callback
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.dispatcher import async_dispatcher_connect, async_dispatcher_send
from homeassistant.helpers.storage import Store
from homeassistant.util import slugify

from . import cloud_relay, edit_sessions
from .const import DOMAIN, MCP_URL
from .edit_sessions import Conflict, SessionError

STORAGE_KEY = f"{DOMAIN}.edit_sessions"
STORAGE_VERSION = 1
SIGNAL_SESSION = f"{DOMAIN}_edit_session"


class Edits:
    """This home's edit sessions, saved to `.storage/terrazzo.edit_sessions` as they change."""

    def __init__(self, hass, store, sessions):
        self.hass = hass
        self._store = store
        self.sessions = sessions
        # When an agent signed in to this Home Assistant last listened for requests
        # (await_request): while recent, a new session needs no prompt handed over.
        self.listening_at = 0.0
        # Open subscriptions per session: a draft nobody is watching is announced on the phone.
        self.watchers = {}
        # The newest draft as the person's app drew it, per session: (draft id, PNG bytes). In
        # memory only: the app shares it again whenever it draws the draft.
        self.renders = {}
        # The running cloud relays, per session (cloud_relay.py).
        self.relays = {}
        # Screens the person shared with the agent, per session: {share id: PNG bytes}, the
        # newest [SCREENSHOTS_KEPT]. In memory only (docs/architecture/screen-share.md).
        self.screenshots = {}
        sessions.on_forget = self.forget

    def forget(self, session_ids):
        """Drop what is kept in memory beside sessions that are gone: their images and renders."""
        for session_id in session_ids:
            self.screenshots.pop(session_id, None)
            self.renders.pop(session_id, None)

    @classmethod
    async def async_load(cls, hass):
        store = Store(hass, STORAGE_VERSION, STORAGE_KEY)
        data = await store.async_load() or {}
        return cls(hass, store, edit_sessions.EditSessions(data.get("sessions")))

    @callback
    def changed(self, session):
        self.save()
        async_dispatcher_send(self.hass, SIGNAL_SESSION, session["id"])

    @callback
    def save(self):
        """Save without telling the session's watchers: for what they don't show (a draft seen)."""
        self._store.async_delay_save(lambda: {"sessions": self.sessions.to_data()}, 1)


def edits_of(hass):
    edits = hass.data.get(DOMAIN, {}).get("edits")
    if edits is None:
        raise SessionError("Terrazzo isn't set up")
    return edits


def dashboard_key(url_path):
    """How dashboards are known here: by url_path, with None for Overview. Home Assistant now lists
    Overview as an ordinary dashboard at "lovelace", so an app names it that way."""
    return None if url_path in (None, "", "lovelace") else url_path


def visible_dashboards(hass, user):
    """Lovelace's dashboards by url_path (None for Overview) that [user] may see. Lovelace's data
    shape differs across Home Assistant releases."""
    data = hass.data.get("lovelace")
    dashboards = getattr(data, "dashboards", None)
    if dashboards is None and isinstance(data, dict):
        dashboards = data.get("dashboards")
    visible = {}
    for url_path, dashboard in (dashboards or {}).items():
        config = getattr(dashboard, "config", None) or {}
        if isinstance(config, dict) and config.get("require_admin") and not user.is_admin:
            continue
        visible[dashboard_key(url_path)] = (dashboard, config)
    return visible


def dashboard_for(hass, user, url_path):
    found = visible_dashboards(hass, user).get(dashboard_key(url_path))
    if found is None:
        raise SessionError(f"No dashboard {url_path or 'Overview'}")
    return found[0]


async def current_config(dashboard, url_path):
    try:
        return await dashboard.async_load(False)
    except HomeAssistantError as failure:
        # ConfigNotFound: Home Assistant generates this dashboard; it has no saved cards.
        raise SessionError(
            f"Dashboard {url_path or 'Overview'} has no saved configuration to edit"
        ) from failure


def mcp_url(hass):
    """The MCP endpoint as an agent outside the home should reach it, when HA knows its URL."""
    try:
        from homeassistant.helpers.network import NoURLAvailableError, get_url

        try:
            return get_url(hass, prefer_external=True) + MCP_URL
        except NoURLAvailableError:
            return MCP_URL
    except ImportError:
        return MCP_URL


def _now():
    return time.time()


def _not_created(hass, session):
    """Whether [session] builds a dashboard Home Assistant doesn't have (yet)."""
    if not edit_sessions.is_new_dashboard(session):
        return False
    return session["url_path"] not in _all_dashboard_paths(hass)


def _all_dashboard_paths(hass):
    data = hass.data.get("lovelace")
    dashboards = getattr(data, "dashboards", None)
    if dashboards is None and isinstance(data, dict):
        dashboards = data.get("dashboards")
    return {None if path in (None, "lovelace") else path for path in (dashboards or {})}


def has_open_drafts(hass):
    """Whether any dashboard, or one still being built, has a draft open: what the drafts inbox
    lists for an administrator."""
    edits = hass.data.get(DOMAIN, {}).get("edits")
    if edits is None:
        return False
    now = _now()
    found = edits.sessions.for_dashboards(_all_dashboard_paths(hass), now)
    found += edits.sessions.new_dashboards(None, now, is_admin=True)
    return any(session["drafts"] for session in found)


def _visible_session(hass, user, session_id):
    """A session, if [user] may see the dashboard it edits. A dashboard still being built is the
    business of whoever started it, and of administrators."""
    edits = edits_of(hass)
    session = edits.sessions.get(session_id, _now())
    if _not_created(hass, session):
        if session["created_by"] != user.id and not user.is_admin:
            raise SessionError(f"No edit session {session_id}; it may have expired")
    else:
        dashboard_for(hass, user, session["url_path"])
    return edits, session


async def async_start(hass, user, url_path, request, scope=None, answered=False):
    """Opens an edit session. [answered] when an agent opens it with a tool (MCP or a conversation
    turn): that agent answers it, so the dashboard agent doesn't start a competing first turn on
    it (`EditSessions.assistant_pending`); a note the person leaves later still gets one."""
    edits = edits_of(hass)
    if isinstance(scope, dict) and scope.get("kind") == edit_sessions.NEW_DASHBOARD:
        clean = edit_sessions.new_dashboard_scope(scope.get("title"), scope.get("icon"))
        # Not a path Home Assistant has, nor one another new dashboard is about to take.
        taken = _all_dashboard_paths(hass) | {
            s["url_path"] for s in edits.sessions.new_dashboards(user.id, _now(), is_admin=True)
        }
        path = edit_sessions.new_dashboard_path(clean["title"], taken)
        baseline = edit_sessions.new_dashboard_baseline(clean["title"])
        session = edits.sessions.create(path, request, baseline, user.id, _now(), clean)
    else:
        baseline = await current_config(dashboard_for(hass, user, url_path), url_path)
        session = edits.sessions.create(dashboard_key(url_path), request, baseline, user.id, _now(), scope)
    if answered:
        session["assistant"] = {"handled": 0, "error": None}
    edits.changed(session)
    return session


async def async_session_config(hass, user, session):
    """The dashboard [session] edits as it is now: for one not created yet, its empty start."""
    if _not_created(hass, session):
        return session["baseline"]
    return await current_config(dashboard_for(hass, user, session["url_path"]), session["url_path"])


def open_sessions_for_agent(hass, user):
    """Open sessions on visible dashboards and new ones, without stored dashboard configs."""
    return [edit_sessions.summary(session) for session in _open_for(hass, user, _now())]


def _open_for(hass, user, now):
    """Open sessions [user] may see: on visible dashboards, and building ones not created yet."""
    sessions = edits_of(hass).sessions
    found = sessions.for_dashboards(visible_dashboards(hass, user), now)
    seen = {s["id"] for s in found}
    found += [
        s for s in sessions.new_dashboards(user.id, now, user.is_admin)
        if s["id"] not in seen and _not_created(hass, s)
    ]
    return sorted(found, key=lambda s: s["updated_at"], reverse=True)


async def async_session_for_agent(hass, user, session_id, offered=None):
    """What an agent reads: the session without its stored configs, the dashboard as it is now,
    and the newest draft, each draft saying whether [user] has seen it in the app (`seen`).
    [offered]: the tools the agent has, which its `next` hint names."""
    _, session = _visible_session(hass, user, session_id)
    result = edit_sessions.summary(session)
    for listed, draft in zip(result["drafts"], session["drafts"]):
        listed["seen"] = edit_sessions.EditSessions.seen_by(draft, user.id)
    result["dashboard"] = await async_session_config(hass, user, session)
    result["latest_draft"] = session["drafts"][-1]["config"] if session["drafts"] else None
    result["next"] = edit_sessions.next_step(session, offered, user.id)
    return result


def _entity_exists(hass, user):
    """Whether [user] may read an entity: only those count as existing, so a draft can't probe for
    others."""
    return lambda entity_id: (
        hass.states.get(entity_id) is not None and user.permissions.check_entity(entity_id, POLICY_READ)
    )


def missing_entity_warnings(hass, user, config):
    """What to tell the agent about a taken draft's cards for entities this home doesn't have: the
    dashboard had them already (`edit_sessions.validate_draft` refuses new ones)."""
    missing = edit_sessions.missing_entities(config, _entity_exists(hass, user))
    if not missing:
        return []
    return [
        f"The dashboard already had cards for {', '.join(missing[:8])}"
        f"{f' and {len(missing) - 8} more' if len(missing) > 8 else ''}, which this home doesn't "
        "have. They are still there and show as unavailable: tell the person, and offer to remove them."
    ]


def submit(hass, user, session_id, config, summary, relay_id=None):
    edits, _ = _visible_session(hass, user, session_id)
    draft = edits.sessions.submit(
        session_id,
        config,
        summary,
        _entity_exists(hass, user),
        user.id,
        _now(),
        relay_id,
    )
    session = edits.sessions.get(session_id, _now())
    edits.changed(session)
    return draft


# The longest await_feedback holds an agent's request: under common reverse-proxy idle timeouts.
FEEDBACK_WAIT_SECONDS = 25
# An agent counts as listening this long after its last await_request.
LISTENING_SECONDS = 90


def agent_listening(hass):
    """Whether an agent signed in to this Home Assistant is listening for requests now."""
    edits = hass.data.get(DOMAIN, {}).get("edits")
    return edits is not None and _now() - edits.listening_at < LISTENING_SECONDS


async def async_await_request(hass, user, since, timeout=FEEDBACK_WAIT_SECONDS):
    """Open sessions on dashboards [user] can see started after [since] (a cursor from an earlier
    call), waiting up to [timeout] seconds for one. Listening this way is what lets a person start
    a session in the app with nothing to hand over."""
    edits = edits_of(hass)
    woke = asyncio.Event()

    @callback
    def changed(_session_id):
        woke.set()

    unsubscribe = async_dispatcher_connect(hass, SIGNAL_SESSION, changed)
    try:
        deadline = time.monotonic() + max(0, min(timeout, FEEDBACK_WAIT_SECONDS))
        while True:
            edits.listening_at = _now()
            fresh = [s for s in _open_for(hass, user, _now()) if s["created_at"] > since]
            left = deadline - time.monotonic()
            if fresh or left <= 0:
                break
            woke.clear()
            try:
                await asyncio.wait_for(woke.wait(), left)
            except asyncio.TimeoutError:
                pass
    finally:
        unsubscribe()
        edits.listening_at = _now()
    fresh.sort(key=lambda s: s["created_at"])
    cursor = max([since] + [s["created_at"] for s in fresh])
    return {"cursor": cursor, "requests": [edit_sessions.summary(s) for s in fresh]}


def agent_message(hass, user, session_id, text):
    edits, _ = _visible_session(hass, user, session_id)
    message = edits.sessions.agent_message(session_id, text, user.id, _now())
    edits.changed(edits.sessions.get(session_id, _now()))
    return message


def agent_seen(hass, user, session_id, status=None, client=None):
    edits, _ = _visible_session(hass, user, session_id)
    session = edits.sessions.agent_seen(session_id, status, user.id, _now(), client)
    edits.changed(session)
    return session


async def async_await_feedback(hass, user, session_id, since, timeout=FEEDBACK_WAIT_SECONDS):
    """The person's notes after [since], waiting up to [timeout] seconds for one, and whether the
    session is still open. The agent's own activity wakes nothing: only a note or a decision does."""
    agent_seen(hass, user, session_id, "Waiting for feedback")
    woke = asyncio.Event()

    @callback
    def changed(changed_id):
        if changed_id == session_id:
            woke.set()

    unsubscribe = async_dispatcher_connect(hass, SIGNAL_SESSION, changed)
    try:
        deadline = time.monotonic() + max(0, min(timeout, FEEDBACK_WAIT_SECONDS))
        while True:
            _, session = _visible_session(hass, user, session_id)
            notes, cursor = edit_sessions.EditSessions.feedback(session, since)
            left = deadline - time.monotonic()
            if notes or session["status"] != edit_sessions.OPEN or left <= 0:
                break
            woke.clear()
            try:
                await asyncio.wait_for(woke.wait(), left)
            except asyncio.TimeoutError:
                pass
    finally:
        unsubscribe()
    return {
        "cursor": cursor,
        "feedback": notes,
        "status": session["status"],
        "applied": session["applied"],
    }


MAX_RENDER_BYTES = 1_500_000


def draft_render(hass, user, session_id):
    """The newest render the person's app shared for [session_id]: (draft id, PNG) or None."""
    edits, _ = _visible_session(hass, user, session_id)
    return edits.renders.get(session_id)


def latest_draft(hass, user, session_id):
    """[session_id]'s newest draft as (draft id, config), or None before the first."""
    _, session = _visible_session(hass, user, session_id)
    if not session["drafts"]:
        return None
    draft = session["drafts"][-1]
    return draft["id"], draft["config"]


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/render",
        vol.Required("session_id"): str,
        vol.Required("draft_id"): str,
        vol.Required("png"): str,
    }
)
@callback
def ws_render(hass, connection, msg):
    """The person's app shares a draft as it drew it, so the agent sees exactly that."""
    try:
        edits, session = _visible_session(hass, connection.user, msg["session_id"])
        edits.sessions.draft(session, msg["draft_id"])
        png = base64.b64decode(msg["png"], validate=True)
        if not (0 < len(png) <= MAX_RENDER_BYTES and png.startswith(b"\x89PNG\r\n\x1a\n")):
            raise SessionError(f"A render is a PNG of at most {MAX_RENDER_BYTES // 1000} KB")
    except (SessionError, binascii.Error, ValueError) as failure:
        _send_failure(connection, msg, failure if isinstance(failure, SessionError) else SessionError("Invalid PNG"))
        return
    # One render per session, and none for a session that is gone: the sessions' own bound
    # (expiry, MAX_SESSIONS) bounds what renders hold.
    live = {s["id"] for s in edits.sessions.to_data()}
    for gone in [key for key in edits.renders if key not in live]:
        del edits.renders[gone]
    edits.renders[msg["session_id"]] = (msg["draft_id"], png)
    # The app shares what it drew on screen: that person has seen this draft.
    edits.sessions.shown(msg["session_id"], msg["draft_id"], connection.user.id, _now())
    edits.save()
    connection.send_result(msg["id"], {"shared": True})


# --- Screens shared with the agent (docs/architecture/screen-share.md) ----------------------

MAX_SCREENSHOT_BYTES = 1_500_000
MAX_SCREENSHOT_SIDE = 1800
SCREENSHOTS_KEPT = 3
# At most this many images in memory for the whole home: about 15 MB at the largest.
SCREENSHOTS_KEPT_IN_ALL = 10


def png_size(png):
    """A PNG's (width, height) from its header, or None when [png] isn't one."""
    if len(png) < 24 or not png.startswith(b"\x89PNG\r\n\x1a\n") or png[12:16] != b"IHDR":
        return None
    return int.from_bytes(png[16:20], "big"), int.from_bytes(png[20:24], "big")


def check_screenshot(png):
    """Refuses anything but a PNG of at most [MAX_SCREENSHOT_BYTES], no side over 1800 px."""
    size = png_size(png) if 0 < len(png) <= MAX_SCREENSHOT_BYTES else None
    if size is None or not all(0 < side <= MAX_SCREENSHOT_SIDE for side in size):
        raise SessionError(
            f"A screenshot is a PNG of at most {MAX_SCREENSHOT_BYTES // 1000} KB and "
            f"{MAX_SCREENSHOT_SIDE} px on its long side"
        )


def request_screenshot(hass, user, session_id, reason):
    """An agent asks to see the person's screen; the app shows them a prompt."""
    edits, _ = _visible_session(hass, user, session_id)
    request = edits.sessions.request_screen(session_id, reason, user.id, _now())
    edits.changed(edits.sessions.get(session_id, _now()))
    return request


def screenshot(hass, user, session_id, share_id):
    """[share_id] as the agent reads it: (the share, its PNG or None)."""
    edits, _ = _visible_session(hass, user, session_id)
    share = edits.sessions.screen_share(session_id, share_id, _now())
    return share, edits.screenshots.get(session_id, {}).get(share_id)


async def async_await_screenshot(hass, user, session_id, share_id, timeout=FEEDBACK_WAIT_SECONDS):
    """[share_id] once the person answered it, waiting up to [timeout] seconds while it's pending:
    (the share, its PNG or None)."""
    woke = asyncio.Event()

    @callback
    def changed(changed_id):
        if changed_id == session_id:
            woke.set()

    unsubscribe = async_dispatcher_connect(hass, SIGNAL_SESSION, changed)
    try:
        deadline = time.monotonic() + max(0, min(timeout, FEEDBACK_WAIT_SECONDS))
        while True:
            share, png = screenshot(hass, user, session_id, share_id)
            left = deadline - time.monotonic()
            if share["status"] != edit_sessions.PENDING or left <= 0:
                return share, png
            woke.clear()
            try:
                await asyncio.wait_for(woke.wait(), left)
            except asyncio.TimeoutError:
                pass
    finally:
        unsubscribe()


def share_screenshot(hass, user, session_id, png, request_id=None):
    """The person's app shares its screen, answering [request_id] or unasked."""
    check_screenshot(png)
    edits, _ = _visible_session(hass, user, session_id)
    share = edits.sessions.share_screen(session_id, user.id, _now(), request_id)
    live = {s["id"] for s in edits.sessions.to_data()}
    edits.forget([key for key in edits.screenshots if key not in live])
    kept = edits.screenshots.setdefault(session_id, {})
    kept[share["id"]] = png
    while len(kept) > SCREENSHOTS_KEPT:
        kept.pop(next(iter(kept)))
    # And across the home: the oldest session's images go first (dicts keep insertion order, and a
    # session shared from again moves to the end).
    edits.screenshots[session_id] = edits.screenshots.pop(session_id)
    while sum(len(images) for images in edits.screenshots.values()) > SCREENSHOTS_KEPT_IN_ALL:
        oldest = next(iter(edits.screenshots))
        images = edits.screenshots[oldest]
        images.pop(next(iter(images)))
        if not images:
            del edits.screenshots[oldest]
    session = edits.sessions.get(session_id, _now())
    edits.changed(session)
    return share, session


def decline_screenshot(hass, user, session_id, request_id):
    edits, _ = _visible_session(hass, user, session_id)
    share = edits.sessions.decline_screen(session_id, request_id, user.id, _now())
    session = edits.sessions.get(session_id, _now())
    edits.changed(session)
    return share, session


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/screenshot",
        vol.Required("session_id"): str,
        vol.Required("png"): str,
        vol.Optional("request_id"): vol.Any(None, str),
    }
)
@callback
def ws_screenshot(hass, connection, msg):
    """The person tapped Share screen (or Show the agent): their app's screen, for the agent."""
    try:
        try:
            png = base64.b64decode(msg["png"], validate=True)
        except (binascii.Error, ValueError) as failure:
            raise SessionError("Invalid PNG") from failure
        share, session = share_screenshot(
            hass, connection.user, msg["session_id"], png, msg.get("request_id")
        )
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    connection.send_result(
        msg["id"], {"screenshot_id": share["id"]} | _session_reply(hass, session, user=connection.user)
    )


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/screenshot_decline",
        vol.Required("session_id"): str,
        vol.Required("request_id"): str,
    }
)
@callback
def ws_screenshot_decline(hass, connection, msg):
    """The person tapped Don't share: nothing is captured, and the agent hears "declined"."""
    try:
        _, session = decline_screenshot(hass, connection.user, msg["session_id"], msg["request_id"])
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    connection.send_result(msg["id"], _session_reply(hass, session, user=connection.user))


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/seen",
        vol.Required("session_id"): str,
        vol.Required("draft_id"): str,
    }
)
@callback
def ws_seen(hass, connection, msg):
    """The app or panel is showing the person a draft's preview, so their agent may apply that
    draft when they ask it to (apply_draft)."""
    try:
        mark_seen(hass, connection.user, msg["session_id"], msg["draft_id"])
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    connection.send_result(msg["id"], {"seen": True})


async def async_notice_draft(hass, session_id, draft):
    """Tell the person who started [session_id] that their agent's draft is ready, on their
    Terrazzo phones, unless they are watching the session now. Delivered by mobile_app's own
    notify (held by the integration and woken through the push relay when the app is closed)."""
    edits = edits_of(hass)
    if edits.watchers.get(session_id):
        return
    session = edits.sessions.get(session_id, _now())
    registrations = [entry.data for entry in hass.config_entries.async_entries("mobile_app")]
    notice = edit_sessions.draft_notice(session, draft)
    for service in edit_sessions.notice_services(registrations, session["created_by"], slugify):
        if hass.services.has_service("notify", service):
            await hass.services.async_call("notify", service, notice, blocking=False)


async def async_apply(hass, user, session_id, draft_id, person_request=None):
    """Save [draft_id] as the dashboard, only if it still holds the session's starting config.

    The check and the save have no await between them once the dashboard is loaded (Lovelace's
    storage writes its in-memory config before it awaits the file), so no other save can land in
    between: unlike a client, which can only read and then write.

    [person_request] is what the person said, when their agent applies it for them.
    """
    if not user.is_admin:
        raise SessionError("Only an administrator can apply a dashboard draft")
    edits, session = _visible_session(hass, user, session_id)
    if edit_sessions.is_new_dashboard(session):
        return await _async_apply_new(hass, user, edits, session, draft_id, person_request)
    dashboard = dashboard_for(hass, user, session["url_path"])
    if getattr(dashboard, "mode", None) != "storage":
        raise SessionError("This dashboard is a YAML file; copy the draft into the file instead")
    current = await current_config(dashboard, session["url_path"])
    config = edits.sessions.check_apply(session_id, draft_id, current, _now())
    await dashboard.async_save(copy.deepcopy(config))
    edits.changed(edits.sessions.applied(session_id, draft_id, user.id, _now(), person_request))
    return edits.sessions.get(session_id, _now())


def mark_seen(hass, user, session_id, draft_id):
    """[user]'s app or panel showed [draft_id]'s preview: their agent may now apply it when they
    ask (`async_agent_apply`)."""
    edits, _ = _visible_session(hass, user, session_id)
    edits.sessions.shown(session_id, draft_id, user.id, _now())
    edits.save()


async def async_agent_apply(hass, user, session_id, draft_id, person_request=None):
    """[async_apply] for an agent acting for [user] (apply_draft): the same administrator and
    conflict checks, and only a draft [user] has been shown in the app or panel, or that they told
    the agent to apply ([person_request], their words)."""
    if not user.is_admin:
        raise SessionError(
            "Only an administrator can apply a dashboard draft: the person applies it in the "
            "Terrazzo app or panel with an administrator account"
        )
    edits, _ = _visible_session(hass, user, session_id)
    edits.sessions.check_seen(session_id, draft_id, user.id, _now(), person_request)
    return await async_apply(hass, user, session_id, draft_id, person_request)


async def async_undo(hass, user, session_id):
    """Restore the dashboard the session started from, if it still holds the applied draft."""
    if not user.is_admin:
        raise SessionError("Only an administrator can undo an applied draft")
    edits, session = _visible_session(hass, user, session_id)
    if edit_sessions.is_new_dashboard(session):
        return await _async_undo_new(hass, user, edits, session)
    dashboard = dashboard_for(hass, user, session["url_path"])
    current = await current_config(dashboard, session["url_path"])
    baseline = edits.sessions.check_undo(session_id, current, _now())
    await dashboard.async_save(copy.deepcopy(baseline))
    edits.changed(edits.sessions.undone(session_id, _now()))
    # Open again: a cloud agent's next draft is relayed as before.
    if session.get("cloud"):
        async_start_relay(hass, session_id)
    return edits.sessions.get(session_id, _now())


# --- New dashboards -------------------------------------------------------------------------


class _CommandReply:
    """Stands in for a WebSocket connection to run one of Home Assistant's own commands as
    [user]: its schema, its admin check and its handler, exactly as a client's call would."""

    def __init__(self, hass, user):
        self.hass = hass
        self.user = user
        self.result = hass.loop.create_future()
        self.subscriptions = {}

    def context(self, msg):
        from homeassistant.core import Context

        return Context(user_id=self.user.id)

    def send_result(self, msg_id, result=None):
        if not self.result.done():
            self.result.set_result(result)

    def send_error(self, msg_id, code, message, *args, **kwargs):
        if not self.result.done():
            self.result.set_exception(SessionError(f"Home Assistant refused: {message}"))

    def async_handle_exception(self, msg, err):
        if not self.result.done():
            self.result.set_exception(SessionError(f"Home Assistant refused: {err}"))

    def send_message(self, message):
        pass


async def _async_ha_command(hass, user, command):
    """Run Home Assistant's WebSocket command [command] (a message without its id) as [user]."""
    handlers = hass.data.get("websocket_api") or {}
    found = handlers.get(command["type"])
    if not found:
        raise SessionError(f"This Home Assistant has no {command['type']}")
    handler, schema = found
    msg = {"id": 1, **command}
    if schema is not False and schema is not None:
        try:
            msg = schema(msg)
        except vol.Invalid as failure:
            raise SessionError(f"Home Assistant refused: {failure}") from failure
    reply = _CommandReply(hass, user)
    try:
        handler(hass, reply, msg)
    except Exception as failure:  # noqa: BLE001 - the command's own refusal, such as Unauthorized
        raise SessionError(f"Home Assistant refused {command['type']}: {failure}") from failure
    return await asyncio.wait_for(reply.result, 30)


async def _async_apply_new(hass, user, edits, session, draft_id, person_request=None):
    """Create the dashboard a new-dashboard session built, with [draft_id] as its config. It is
    created by Lovelace's own `lovelace/dashboards/create`, as the administrator applying it."""
    path = session["url_path"]
    if path in _all_dashboard_paths(hass):
        raise Conflict(
            f"A dashboard at /{path} exists now. Start a new session to build it under another name."
        )
    session_id = session["id"]
    config = edits.sessions.check_apply(session_id, draft_id, session["baseline"], _now())
    scope = session["scope"]
    command = {
        "type": "lovelace/dashboards/create",
        "url_path": path,
        "title": scope.get("title") or path,
        "mode": "storage",
        "show_in_sidebar": True,
        "require_admin": False,
    }
    if scope.get("icon"):
        command["icon"] = scope["icon"]
    await _async_ha_command(hass, user, command)
    dashboard = dashboard_for(hass, user, path)
    await dashboard.async_save(copy.deepcopy(config))
    edits.changed(edits.sessions.applied(session_id, draft_id, user.id, _now(), person_request))
    return edits.sessions.get(session_id, _now())


async def _async_undo_new(hass, user, edits, session):
    """Delete the dashboard a new-dashboard session created, if it still holds the draft."""
    path = session["url_path"]
    dashboard = dashboard_for(hass, user, path)
    current = await current_config(dashboard, path)
    edits.sessions.check_undo(session["id"], current, _now())
    dashboard_id = (getattr(dashboard, "config", None) or {}).get("id")
    if not dashboard_id:
        raise SessionError("Home Assistant doesn't say which dashboard to delete; delete it in Settings")
    await _async_ha_command(hass, user, {"type": "lovelace/dashboards/delete", "dashboard_id": dashboard_id})
    edits.changed(edits.sessions.undone(session["id"], _now()))
    return edits.sessions.get(session["id"], _now())


# --- Cloud relay ----------------------------------------------------------------------------

RELAY_TIMEOUT = ClientTimeout(total=45)


async def _relay_get_json(hass, url, owner):
    async with async_get_clientsession(hass).get(
        url,
        headers={"Authorization": f"Bearer {owner}"},
        timeout=RELAY_TIMEOUT,
        allow_redirects=False,
    ) as response:
        if response.status in (401, 403, 404, 410):
            raise cloud_relay.Ended()
        if response.status != 200:
            raise ClientError(f"design server answered {response.status}")
        return await response.json(content_type=None)


@callback
def async_start_relay(hass, session_id):
    """Relay [session_id]'s cloud agent drafts into it, unless that already runs."""
    edits = edits_of(hass)
    running = edits.relays.get(session_id)
    if running is not None and not running.done():
        return

    def link():
        try:
            session = edits.sessions.get(session_id, _now())
        except SessionError:
            return None
        return session.get("cloud") if session["status"] == edit_sessions.OPEN else None

    async def submit_as_starter(config, summary, relay_id):
        session = edits.sessions.get(session_id, _now())
        user = await hass.auth.async_get_user(session["created_by"])
        if user is None or not user.is_active:
            raise ValueError("the person who started this session can't sign in")
        try:
            draft = submit(hass, user, session_id, config, summary, relay_id)
        except SessionError as refused:
            raise ValueError(str(refused)) from refused
        await async_notice_draft(hass, session_id, draft)

    def relayed(revision):
        edits.changed(edits.sessions.cloud_relayed(session_id, revision, _now()))

    def ended():
        try:
            edits.changed(edits.sessions.unlink_cloud(session_id, _now()))
        except SessionError:
            pass

    async def get_json(url, owner):
        try:
            return await _relay_get_json(hass, url, owner)
        except (ClientError, TimeoutError, ValueError) as failure:
            raise ConnectionError(str(failure)) from failure

    async def run():
        try:
            await cloud_relay.relay(link, get_json, submit_as_starter, relayed, ended)
        finally:
            if edits.relays.get(session_id) is task:
                del edits.relays[session_id]

    task = hass.async_create_background_task(run(), f"terrazzo_cloud_relay_{session_id}")
    edits.relays[session_id] = task


@callback
def async_start_relays(hass):
    """Pick up every linked session's relay, as after a restart."""
    for session in edits_of(hass).sessions.cloud_linked(_now()):
        async_start_relay(hass, session["id"])


# --- WebSocket commands ---------------------------------------------------------------------


def _send_failure(connection, msg, failure):
    code = "conflict" if isinstance(failure, Conflict) else "invalid"
    connection.send_error(msg["id"], code, str(failure))


def _summary_for(session, user, with_configs=False):
    """What [user]'s app reads of a session: with the cloud link when they started it, so any of
    their clients can pick a cloud agent's request back up."""
    result = edit_sessions.summary(session, with_configs=with_configs)
    cloud = edit_sessions.cloud_for(session, user.id) if user is not None else None
    if cloud is not None:
        result["cloud"] = cloud
    return result


def _list_entry(session, user, listening):
    """A session as the apps' list shows it: its summary, with where it is and a preview of its
    latest draft (`edit_sessions.overview`), so sessions can be told apart without their configs,
    and whether an agent listens ([listening], read once per list), so an app can offer to resume
    a session one will pick up. Clients that don't know these fields ignore them."""
    return _summary_for(session, user) | edit_sessions.overview(session) | {"agent_listening": listening}


def _session_reply(hass, session, with_prompt=False, user=None):
    """The session with its configs; [with_prompt], also the prompt to hand an agent again."""
    reply = {
        "session": _summary_for(session, user, with_configs=True),
        # The agent's seen_at is in this clock: the app ages presence against it.
        "server_time": _now(),
        # An agent already listening picks a new session up by itself: no prompt to hand over.
        # In every reply, so a subscription's updates don't hide it again.
        "agent_listening": agent_listening(hass),
    }
    if with_prompt:
        reply["prompt"] = edit_sessions.agent_prompt(
            session, mcp_url(hass), hass.config.location_name
        )
    return reply


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/start",
        vol.Optional("url_path"): vol.Any(None, str),
        vol.Optional("request"): str,
        vol.Optional("scope"): vol.Any(None, dict),
    }
)
@websocket_api.async_response
async def ws_start(hass, connection, msg):
    try:
        session = await async_start(
            hass, connection.user, msg.get("url_path"), msg.get("request"), msg.get("scope")
        )
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    connection.send_result(
        msg["id"], _session_reply(hass, session, with_prompt=True, user=connection.user)
    )


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/list",
        vol.Optional("url_path"): vol.Any(None, str),
        vol.Optional("include_closed"): bool,
        # The open sessions building dashboards that don't exist yet, instead of one dashboard's.
        vol.Optional("new_dashboards"): bool,
    }
)
@callback
def ws_list(hass, connection, msg):
    user = connection.user
    listening = agent_listening(hass)
    try:
        edits = edits_of(hass)
        if msg.get("new_dashboards"):
            sessions = [
                s for s in edits.sessions.new_dashboards(user.id, _now(), user.is_admin)
                if _not_created(hass, s)
            ]
            connection.send_result(msg["id"], {"sessions": [_list_entry(s, user, listening) for s in sessions]})
            return
        url_path = dashboard_key(msg.get("url_path"))
        if url_path not in _all_dashboard_paths(hass) and url_path is not None:
            # A dashboard still being built: its own sessions only.
            sessions = [
                s for s in edits.sessions.for_dashboard(url_path, _now(), msg.get("include_closed", False))
                if edit_sessions.is_new_dashboard(s) and (s["created_by"] == user.id or user.is_admin)
            ]
            if not sessions:
                raise SessionError(f"No dashboard {url_path}")
            connection.send_result(msg["id"], {"sessions": [_list_entry(s, user, listening) for s in sessions]})
            return
        dashboard_for(hass, user, url_path)
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    sessions = edits.sessions.for_dashboard(
        dashboard_key(msg.get("url_path")), _now(), msg.get("include_closed", False)
    )
    connection.send_result(
        msg["id"], {"sessions": [_list_entry(s, user, listening) for s in sessions]}
    )


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/edit/get", vol.Required("session_id"): str}
)
@callback
def ws_get(hass, connection, msg):
    try:
        _, session = _visible_session(hass, connection.user, msg["session_id"])
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    connection.send_result(
        msg["id"], _session_reply(hass, session, with_prompt=True, user=connection.user)
    )


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/edit/subscribe", vol.Required("session_id"): str}
)
@callback
def ws_subscribe(hass, connection, msg):
    """The session now and after every change, until the subscription ends."""
    session_id = msg["session_id"]
    try:
        _, session = _visible_session(hass, connection.user, session_id)
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return

    @callback
    def forward(changed_id):
        if changed_id != session_id:
            return
        try:
            _, current = _visible_session(hass, connection.user, session_id)
        except SessionError:
            return
        reply = _session_reply(hass, current, user=connection.user)
        connection.send_message(websocket_api.event_message(msg["id"], reply))

    edits = edits_of(hass)
    edits.watchers[session_id] = edits.watchers.get(session_id, 0) + 1
    unsubscribe = async_dispatcher_connect(hass, SIGNAL_SESSION, forward)

    @callback
    def stop():
        unsubscribe()
        left = edits.watchers.get(session_id, 1) - 1
        if left > 0:
            edits.watchers[session_id] = left
        else:
            edits.watchers.pop(session_id, None)

    connection.subscriptions[msg["id"]] = stop
    connection.send_result(msg["id"])
    reply = _session_reply(hass, session, user=connection.user)
    connection.send_message(websocket_api.event_message(msg["id"], reply))


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/note",
        vol.Required("session_id"): str,
        vol.Required("text"): str,
        vol.Optional("target"): vol.Any(None, str),
    }
)
@callback
def ws_note(hass, connection, msg):
    try:
        edits, _ = _visible_session(hass, connection.user, msg["session_id"])
        edits.sessions.note(
            msg["session_id"], msg["text"], connection.user.id, _now(), msg.get("target")
        )
        session = edits.sessions.get(msg["session_id"], _now())
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    edits.changed(session)
    connection.send_result(msg["id"], _session_reply(hass, session, user=connection.user))


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/submit",
        vol.Required("session_id"): str,
        vol.Required("config"): dict,
        vol.Optional("summary"): str,
        vol.Optional("relay_id"): str,
    }
)
@callback
def ws_submit(hass, connection, msg):
    """Relay a draft as the signed-in person, with the same checks as MCP submission."""
    try:
        submit(hass, connection.user, msg["session_id"], msg["config"], msg.get("summary"), msg.get("relay_id"))
        _, session = _visible_session(hass, connection.user, msg["session_id"])
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    connection.send_result(msg["id"], _session_reply(hass, session, user=connection.user))


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/cloud",
        vol.Required("session_id"): str,
        vol.Required("server"): str,
        vol.Required("owner"): str,
    }
)
@callback
def ws_cloud(hass, connection, msg):
    """Link the design server request a cloud agent works on to the session: the person's other
    clients can then pick it up, and Home Assistant relays its drafts with no app open."""
    try:
        edits, _ = _visible_session(hass, connection.user, msg["session_id"])
        session = edits.sessions.link_cloud(
            msg["session_id"], msg["server"], msg["owner"], connection.user.id, _now()
        )
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    edits.changed(session)
    async_start_relay(hass, session["id"])
    connection.send_result(msg["id"], _session_reply(hass, session, user=connection.user))


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/edit/discard", vol.Required("session_id"): str}
)
@callback
def ws_discard(hass, connection, msg):
    try:
        edits, _ = _visible_session(hass, connection.user, msg["session_id"])
        session = edits.sessions.discard(msg["session_id"], connection.user.id, _now())
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    edits.changed(session)
    connection.send_result(msg["id"], _session_reply(hass, session, user=connection.user))


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/edit/close", vol.Required("session_id"): str}
)
@callback
def ws_close(hass, connection, msg):
    """Take an applied or discarded session off the list: anyone who may discard it may."""
    try:
        edits, _ = _visible_session(hass, connection.user, msg["session_id"])
        session = edits.sessions.close(msg["session_id"], connection.user.id, _now())
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    edits.changed(session)
    connection.send_result(msg["id"], _session_reply(hass, session, user=connection.user))


@websocket_api.require_admin
@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/edit/apply",
        vol.Required("session_id"): str,
        vol.Required("draft_id"): str,
    }
)
@websocket_api.async_response
async def ws_apply(hass, connection, msg):
    try:
        session = await async_apply(hass, connection.user, msg["session_id"], msg["draft_id"])
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    connection.send_result(msg["id"], _session_reply(hass, session, user=connection.user))


@websocket_api.require_admin
@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/edit/undo", vol.Required("session_id"): str}
)
@websocket_api.async_response
async def ws_undo(hass, connection, msg):
    try:
        session = await async_undo(hass, connection.user, msg["session_id"])
    except SessionError as failure:
        _send_failure(connection, msg, failure)
        return
    connection.send_result(msg["id"], _session_reply(hass, session, user=connection.user))


COMMANDS = (
    ws_start, ws_list, ws_get, ws_subscribe, ws_note, ws_submit, ws_discard, ws_close, ws_apply,
    ws_undo, ws_render, ws_cloud, ws_seen, ws_screenshot, ws_screenshot_decline,
)


def async_register(hass):
    for command in COMMANDS:
        websocket_api.async_register_command(hass, command)
    async_start_relays(hass)
