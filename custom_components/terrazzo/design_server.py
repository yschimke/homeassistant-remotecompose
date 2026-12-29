"""The private card design server: the Terrazzo Card Designs add-on (design-server/addon), when this
Home Assistant runs it.

The app asks `terrazzo/design_server` whether there is one, and then reaches its API at
DESIGNS_URL with its own Home Assistant token: this view passes the call on to the add-on with that
token (the add-on checks it with Core) and the person's username. A browser opens the add-on's
pages, UI Builder among them, through its admin-only ingress panel instead.
"""
import json
import logging
import os
import secrets
import time

import voluptuous as vol
from aiohttp import ClientError, ClientTimeout, web
from homeassistant.components import websocket_api
from homeassistant.components.http import HomeAssistantView
from homeassistant.core import callback
from homeassistant.helpers.aiohttp_client import async_get_clientsession

from . import addon_designs, onboarding
from .const import DOMAIN
from .design_route import (
    ADDON_PORT,
    DESIGNS_URL,
    OPEN_URL,
    app_path,
    downstream_headers,
    find_addon,
    ingress_request,
    page_path,
    page_url,
    requires_admin,
    upstream_headers,
)

_LOGGER = logging.getLogger(__name__)

# How long a found add-on is trusted before the Supervisor is asked again.
FOUND_FOR = 300
# How long "no add-on" is, for a caller that asks on every request (wall.py).
ABSENT_FOR = 30
SUPERVISOR_TIMEOUT = ClientTimeout(total=10)
# Installing pulls the add-on's image, which takes minutes on a slow connection or a Raspberry Pi.
INSTALL_TIMEOUT = ClientTimeout(total=900)
DESIGN_TIMEOUT = ClientTimeout(total=60)
# How long a one-time link to the add-on's pages stays good.
LINK_FOR = 60


class NotKnown(Exception):
    """The Supervisor didn't say whether this Home Assistant has the add-on."""


async def async_find(hass, fresh=False, strict=False):
    """The design add-on's Supervisor info (`slug`, `hostname`, `state`, `version`,
    `ingress_url`, ...), or None: no Supervisor, no add-on, or the Supervisor didn't answer.
    [strict] tells the last apart: it raises NotKnown, so None means there is no add-on."""
    state = hass.data.setdefault(DOMAIN, {})
    found, at = state.get("design_server", (None, 0))
    if not fresh and found is not None and time.monotonic() - at < FOUND_FOR:
        return found
    if strict and "design_server" in state and found is None and time.monotonic() - at < ABSENT_FOR:
        return None
    if not _has_supervisor():
        return None
    try:
        addon = find_addon((await _supervisor(hass, "GET", "/addons"))["addons"])
        info = await _supervisor(hass, "GET", f"/addons/{addon['slug']}/info") if addon else None
    except (ClientError, TimeoutError, KeyError, ValueError) as failure:
        _LOGGER.warning("Couldn't ask the Supervisor for the card design add-on: %s", failure)
        if strict and found is None:
            raise NotKnown(str(failure)) from failure
        return found
    state["design_server"] = (info, time.monotonic())
    return info


def can_install(hass):
    """Whether this Home Assistant runs under a Supervisor, which can install the add-on."""
    return _has_supervisor()


class SupervisorError(ClientError):
    """The Supervisor refused a call; the message is its own reason."""


class InstallFailed(Exception):
    """Installing or starting the Card Designs add-on failed; the message says where."""


async def async_install(hass):
    """Adds the add-on repository to the Supervisor's store if it lacks it, then installs and
    starts the Card Designs add-on, as Home Assistant's own Z-Wave JS and Matter setups install
    theirs. Returns the add-on's info once started; raises InstallFailed."""
    if not _has_supervisor():
        raise InstallFailed("this Home Assistant has no Supervisor, so it can't run add-ons")
    step = "reading the add-on store"
    try:
        if onboarding.needs_repository(await _supervisor(hass, "GET", "/store/repositories")):
            step = "adding the add-on repository"
            await _supervisor(
                hass,
                "POST",
                "/store/repositories",
                {"repository": onboarding.ADDON_REPOSITORY},
                timeout=INSTALL_TIMEOUT,  # The Supervisor clones and checks it before answering.
            )
            await _supervisor(hass, "POST", "/store/reload", timeout=INSTALL_TIMEOUT)
        step = "finding the Card Designs add-on"
        listed = await _supervisor(hass, "GET", "/store/addons")
        addon = find_addon(listed["addons"] if isinstance(listed, dict) else listed)
        if addon is None:
            raise InstallFailed("the add-on store doesn't list the Card Designs add-on")
        if addon.get("installed"):
            # The store doesn't say whether it runs; its own info does.
            addon = {**addon, **await _supervisor(hass, "GET", f"/addons/{addon['slug']}/info")}
        for action in onboarding.install_steps(addon):
            if action == "install":
                step = "installing the Card Designs add-on"
                await _supervisor(
                    hass, "POST", f"/store/addons/{addon['slug']}/install", timeout=INSTALL_TIMEOUT
                )
            else:
                step = "starting the Card Designs add-on"
                await _supervisor(hass, "POST", f"/addons/{addon['slug']}/start", timeout=INSTALL_TIMEOUT)
    except (ClientError, TimeoutError, KeyError, ValueError) as failure:
        raise InstallFailed(f"{step}: {failure}") from failure
    info = await async_find(hass, fresh=True)
    if info is None:
        raise InstallFailed("the Supervisor doesn't report the add-on after installing it")
    return info


ISSUE_OUTDATED = "addon_outdated"


async def async_ensure_updated(hass, wanted):
    """Updates the Card Designs add-on, with a backup of it first, when it is older than [wanted],
    the integration's version: what Z-Wave JS and Matter do for theirs. Newer releases still come
    through the add-on's own update entity; this only stops the integration running ahead of it.
    A failure becomes a repair issue, cleared by the next successful check."""
    from homeassistant.helpers import issue_registry as ir

    # Asked directly, not through async_find, which answers None when the Supervisor fails: that
    # must not read as "no add-on" and clear a repair.
    try:
        addon = find_addon((await _supervisor(hass, "GET", "/addons"))["addons"])
        info = await _supervisor(hass, "GET", f"/addons/{addon['slug']}/info") if addon else None
    except (ClientError, TimeoutError, KeyError, ValueError) as failure:
        _LOGGER.warning("Couldn't ask the Supervisor about the Card Designs add-on: %s", failure)
        # Leave any repair as it is, and let the next reload of the entry check again.
        hass.data.get(DOMAIN, {}).pop("addon_checked", None)
        return
    if info is None or not onboarding.older(info.get("version"), wanted):
        ir.async_delete_issue(hass, DOMAIN, ISSUE_OUTDATED)
        return
    slug = info["slug"]
    try:
        if not info.get("update_available") or onboarding.older(info.get("version_latest"), wanted):
            # The Supervisor reads the store every few hours; the integration may be newer than what
            # it last read, even when it already offers some update.
            await _supervisor(hass, "POST", "/store/reload", timeout=INSTALL_TIMEOUT)
            info = await _supervisor(hass, "GET", f"/addons/{slug}/info")
        if not info.get("update_available") or onboarding.older(info.get("version_latest"), wanted):
            raise SupervisorError(f"the add-on store doesn't offer version {wanted} yet")
        _LOGGER.info("Updating the Card Designs add-on from %s for Terrazzo %s", info.get("version"), wanted)
        await _supervisor(hass, "POST", f"/store/addons/{slug}/update", {"backup": True}, timeout=INSTALL_TIMEOUT)
        info = await _supervisor(hass, "GET", f"/addons/{slug}/info")
        if onboarding.older(info.get("version"), wanted):
            raise SupervisorError(f"the add-on is still {info.get('version')} after updating")
    except (ClientError, TimeoutError, KeyError, ValueError) as failure:
        _LOGGER.warning("Couldn't update the Card Designs add-on: %s", failure)
        ir.async_create_issue(
            hass,
            DOMAIN,
            ISSUE_OUTDATED,
            is_fixable=False,
            severity=ir.IssueSeverity.WARNING,
            translation_key=ISSUE_OUTDATED,
            translation_placeholders={
                "installed": str(info.get("version")),
                "wanted": str(wanted),
                "error": str(failure),
            },
        )
        return
    hass.data.get(DOMAIN, {}).pop("design_server", None)
    ir.async_delete_issue(hass, DOMAIN, ISSUE_OUTDATED)


def _has_supervisor():
    return bool(os.environ.get("SUPERVISOR") and os.environ.get("SUPERVISOR_TOKEN"))


async def _supervisor(hass, method, path, body=None, timeout=SUPERVISOR_TIMEOUT):
    """The `data` of the Supervisor's answer to [method] [path], as Core asks it."""
    async with async_get_clientsession(hass).request(
        method,
        f"http://{os.environ['SUPERVISOR']}{path}",
        json=body,
        headers={"Authorization": f"Bearer {os.environ['SUPERVISOR_TOKEN']}"},
        timeout=timeout,
    ) as response:
        if response.status >= 400:
            try:
                message = (await response.json()).get("message")
            except (ClientError, ValueError, AttributeError):
                message = None
            raise SupervisorError(message or f"the Supervisor answered {response.status}")
        return (await response.json())["data"]


def _username(user):
    """The person's Home Assistant username, as ingress names them (`X-Remote-User-Name`); None
    for a user without one (signed in through another provider)."""
    for credential in user.credentials:
        if credential.auth_provider_type == "homeassistant":
            return credential.data.get("username")
    return None


async def async_as_user(hass, user, method, path, body=None):
    """Calls the add-on's app API at [path] (APP_PATHS) as [user], from inside Home Assistant: the
    `(status, text)` it answers. For an agent's tool call, which has the person's user id but no
    token of theirs to forward (the app's own calls go through TerrazzoDesignsView with its token).

    It goes the way the add-on's admin-only panel does: an ingress session the Supervisor makes for
    [user] (`POST /ingress/session`, as TerrazzoDesignsOpenView does for a browser; held in memory
    and used again for a few minutes, it lapses after 15 minutes unused), then the Supervisor's
    ingress gateway, which names the person to the add-on itself (X-Remote-User-Name, never ours)
    and lets only an administrator into an admin-only panel.
    Nothing long-lived is made, no Home Assistant token is minted or sent, and the add-on's nginx
    check is unchanged: the gateway is the one caller it trusts without a token.

    Raises `addon_designs.NoAddon` when there is no Supervisor, no running add-on, or [user] isn't
    an administrator (the panel is admin-only; the gateway would refuse them as well)."""
    if not user.is_admin:
        raise addon_designs.NoAddon("only an administrator can use the Card Designs add-on's panel")
    info = await async_find(hass)
    if info is None or info.get("state") != "started":
        raise addon_designs.NoAddon("no running Card Designs add-on")
    for fresh in (False, True):
        session = await _ingress_session(hass, user, fresh)
        target = ingress_request(info, session, path)
        if target is None:
            raise addon_designs.NoAddon("the Card Designs add-on has no ingress")
        supervisor_path, headers = target
        try:
            async with async_get_clientsession(hass).request(
                method,
                f"http://{os.environ['SUPERVISOR']}{supervisor_path}",
                data=None if body is None else json.dumps(body),
                headers=headers,
                allow_redirects=False,
                timeout=DESIGN_TIMEOUT,
            ) as response:
                status, text = response.status, await response.text()
        except (ClientError, TimeoutError) as failure:
            hass.data.get(DOMAIN, {}).pop("design_server", None)
            _LOGGER.warning("Couldn't reach the card design add-on: %s", failure)
            raise addon_designs.NoAddon("the Card Designs add-on didn't answer") from failure
        # The gateway's own 401: the session lapsed (or the Supervisor restarted). Once more anew.
        if status != 401 or fresh:
            return status, text
    return status, text


# How long an agent's ingress session is used again: under the Supervisor's 15 minutes, which each
# request renews.
SESSION_FOR = 600


async def _ingress_session(hass, user, fresh):
    """An ingress session the Supervisor made for [user], used again for a few minutes so a run of
    tool calls doesn't leave one behind each. Raises NoAddon when the Supervisor won't make one."""
    sessions = hass.data.setdefault(DOMAIN, {}).setdefault("design_sessions", {})
    now = time.monotonic()
    held = sessions.get(user.id)
    if not fresh and held is not None and now - held[1] < SESSION_FOR:
        sessions[user.id] = (held[0], now)
        return held[0]
    try:
        session = (await _supervisor(hass, "POST", "/ingress/session", {"user_id": user.id}))[
            "session"
        ]
    except (ClientError, TimeoutError, KeyError, ValueError) as failure:
        _LOGGER.warning("Couldn't open an ingress session for the card design add-on: %s", failure)
        raise addon_designs.NoAddon("the Supervisor didn't open the add-on") from failure
    sessions[user.id] = (session, now)
    return session


@websocket_api.websocket_command({vol.Required("type"): "terrazzo/design_server"})
@websocket_api.async_response
async def ws_design_server(hass, connection, msg):
    """Whether this Home Assistant has a private design server, and where: `url` for the app's API
    calls (with its token), `panel` for a browser, signed in to Home Assistant."""
    info = await async_find(hass, fresh=True)
    if info is None or info.get("state") != "started":
        connection.send_result(msg["id"], {"available": False})
        return
    connection.send_result(
        msg["id"],
        {
            "available": True,
            "url": DESIGNS_URL,
            "panel": f"/hassio/ingress/{info['slug']}",
            "version": info.get("version"),
        },
    )


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/design_server/open", vol.Required("path"): str}
)
@websocket_api.require_admin
@callback
def ws_open(hass, connection, msg):
    """A one-time link (OPEN_URL) that signs a browser in to the add-on's ingress, as the admin-only
    panel would, and opens [path] there: a page the design server's API named, such as the
    `/ui-builder/<id>` Card Studio opened. Good for one use within a minute."""
    path = page_path(msg["path"])
    if path is None:
        connection.send_error(msg["id"], "invalid_format", "Not a design server page")
        return
    links = hass.data.setdefault(DOMAIN, {}).setdefault("design_links", {})
    now = time.monotonic()
    for nonce in [nonce for nonce, link in links.items() if link[2] < now]:
        del links[nonce]
    nonce = secrets.token_urlsafe(32)
    links[nonce] = (connection.user.id, path, now + LINK_FOR)
    connection.send_result(msg["id"], {"url": f"{OPEN_URL}/{nonce}"})


class TerrazzoDesignsOpenView(HomeAssistantView):
    """Spends a one-time link: an ingress session for its user, then the page it names."""

    url = OPEN_URL + "/{nonce}"
    name = "api:terrazzo:designs-open"
    # The browser opening it holds no Home Assistant token; the link stands for the user who asked.
    requires_auth = False

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request, nonce):
        link = self.hass.data.get(DOMAIN, {}).get("design_links", {}).pop(nonce, None)
        if link is None or link[2] < time.monotonic():
            return web.Response(
                status=410,
                text="This link was used or has expired. Open the design from the app again.",
            )
        user_id, path, _ = link
        info = await async_find(self.hass)
        target = page_url(info, path) if info is not None else None
        if target is None:
            return web.Response(status=404, text="The card design add-on isn't running.")
        try:
            session = (
                await _supervisor(self.hass, "POST", "/ingress/session", {"user_id": user_id})
            )["session"]
        except (ClientError, TimeoutError, KeyError, ValueError) as failure:
            _LOGGER.warning("Couldn't open an ingress session for the card design add-on: %s", failure)
            return web.Response(status=502, text="Home Assistant couldn't open the add-on.")
        response = web.HTTPFound(target)
        # As Home Assistant's frontend sets it for an ingress panel.
        response.set_cookie(
            "ingress_session",
            session,
            path="/api/hassio_ingress/",
            secure=request.secure,
            httponly=True,
            samesite="Lax",
        )
        response.headers["Cache-Control"] = "no-store"
        return response


class TerrazzoDesignsView(HomeAssistantView):
    """The design server's app API, for a signed-in Home Assistant user."""

    url = DESIGNS_URL + "/{path:.*}"
    name = "api:terrazzo:designs"
    requires_auth = True

    def __init__(self, hass):
        self.hass = hass

    async def _forward(self, request, path):
        path = app_path(path)
        if path is None:
            return web.json_response({"message": "Not part of the design server's API."}, status=404)
        user = request["hass_user"]
        if requires_admin(path, request.method) and not getattr(user, "is_admin", False):
            return web.json_response(
                {"message": "Administrator access is required for this card design API."},
                status=403,
            )
        info = await async_find(self.hass)
        if info is None or not info.get("hostname"):
            return web.json_response({"message": "No card design add-on."}, status=404)
        headers = upstream_headers(
            request.headers, _username(user), request.host
        )
        body = await request.read() if request.body_exists else None
        try:
            async with async_get_clientsession(self.hass).request(
                request.method,
                f"http://{info['hostname']}:{ADDON_PORT}/{path}",
                params=request.query,
                data=body,
                headers=headers,
                allow_redirects=False,
                timeout=DESIGN_TIMEOUT,
            ) as response:
                return web.Response(
                    status=response.status,
                    body=await response.read(),
                    headers=downstream_headers(response.headers),
                )
        except (ClientError, TimeoutError) as failure:
            # Maybe moved or restarted: look again next time.
            self.hass.data.get(DOMAIN, {}).pop("design_server", None)
            _LOGGER.warning("Couldn't reach the card design add-on: %s", failure)
            return web.json_response({"message": "The card design add-on didn't answer."}, status=502)

    get = post = put = delete = _forward


@callback
def async_register(hass):
    hass.http.register_view(TerrazzoDesignsView(hass))
    hass.http.register_view(TerrazzoDesignsOpenView(hass))
    websocket_api.async_register_command(hass, ws_design_server)
    websocket_api.async_register_command(hass, ws_open)
