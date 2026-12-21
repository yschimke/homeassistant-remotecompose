"""This Home Assistant's link to a card design server account, and the proxy for its designs.

The phone app, signed in to card designs, links its device token here
(`terrazzo/design_account/link`, an administrator's), and every signed-in user's client then loads
the account's private `user:` designs through ACCOUNT_DESIGNS_URL with its Home Assistant session:
the web panel and the desktop app need no sign-in of their own. Rules and caps are in
`design_account_route.py`.

Everyone signed in to this Home Assistant can draw the linked account's designs: the link is the
household's, as the dashboards that name them are. Nothing is published or changed upstream; only
the account's list and the blobs it names are read.
"""
import json
import logging
import time

import voluptuous as vol
from aiohttp import ClientError, ClientTimeout, web
from homeassistant.components import websocket_api
from homeassistant.components.http import HomeAssistantView
from homeassistant.core import callback
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.storage import Store

from .const import DOMAIN
from .design_account_route import (
    ACCOUNT_DESIGNS_URL,
    MAX_BLOB_BYTES,
    MAX_LIST_BYTES,
    NOT_LINKED,
    REJECTED,
    AccountCache,
    Rejected,
    Unreachable,
    UPSTREAM_BLOB,
    UPSTREAM_DESIGNS,
    BadToken,
    account_entries,
    account_refusals,
    blob_entry,
    blob_ok,
    blob_sha,
    manifest,
    status,
    token_claims,
)

_LOGGER = logging.getLogger(__name__)

STORAGE_VERSION = 1
STORAGE_KEY = f"{DOMAIN}.design_account"
UPSTREAM_TIMEOUT = ClientTimeout(total=20)


class DesignAccount:
    """The linked token (`token`, `login`, `expires_at`, `linked_by`, `linked_at`), kept in
    `.storage`, and the account's design list, kept in memory for a minute."""

    def __init__(self, hass, store, link):
        self.hass = hass
        self.store = store
        self.cache = AccountCache(link)

    @property
    def link(self):
        return self.cache.link

    @property
    def rejected(self):
        return self.cache.rejected

    @classmethod
    async def async_load(cls, hass):
        store = Store(hass, STORAGE_VERSION, STORAGE_KEY, private=True)
        return cls(hass, store, await store.async_load())

    async def async_set(self, link, entries=None):
        """Links [link] (None unlinks), with its design list when it was just fetched."""
        self.cache.relink(link)
        if entries is not None:
            if isinstance(entries, tuple) and len(entries) == 2:
                entry_list, refusals = entries
            else:
                entry_list, refusals = entries, {}
            self.cache.keep(self.cache.generation, entry_list, time.monotonic(), refusals=refusals)
        if link is None:
            await self.store.async_remove()
        else:
            await self.store.async_save(link)

    async def async_entries(self, fresh=False):
        """The account's manifest entries. Raises Rejected or Unreachable."""
        return await self.cache.entries(self._fetch_entries, time.monotonic(), fresh=fresh)

    async def _fetch_entries(self, token):
        try:
            async with async_get_clientsession(self.hass).get(
                UPSTREAM_DESIGNS,
                headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
                allow_redirects=False,
                timeout=UPSTREAM_TIMEOUT,
            ) as response:
                if response.status in (401, 403):
                    raise Rejected(REJECTED)
                if response.status != 200:
                    raise Unreachable(f"the design server answered {response.status}")
                body = await _read_capped(response, MAX_LIST_BYTES)
        except (ClientError, TimeoutError) as failure:
            raise Unreachable(f"couldn't reach the design server: {failure}") from failure
        try:
            listing = json.loads(body)
            return account_entries(listing), account_refusals(listing)
        except ValueError as failure:
            raise Unreachable("the design server's design list wasn't one") from failure

    async def async_blob(self, sha):
        """Blob [sha] when the account's list names it, checked against its entry; None when it
        doesn't. Raises Rejected or Unreachable."""
        generation = self.cache.generation
        entries = await self.async_entries()
        entry = blob_entry(entries, sha)
        if entry is None:
            # Maybe published within the last minute.
            entry = blob_entry(await self.async_entries(fresh=True), sha)
        if entry is None:
            return None
        try:
            async with async_get_clientsession(self.hass).get(
                UPSTREAM_BLOB.format(sha=sha),
                allow_redirects=False,
                timeout=UPSTREAM_TIMEOUT,
            ) as response:
                if response.status != 200:
                    raise Unreachable(f"the design server answered {response.status}")
                data = await _read_capped(response, min(entry["bytes"], MAX_BLOB_BYTES))
        except (ClientError, TimeoutError) as failure:
            raise Unreachable(f"couldn't reach the design server: {failure}") from failure
        if not blob_ok(entry, data):
            raise Unreachable("the design server's blob didn't match its hash")
        if generation != self.cache.generation:
            # Re-linked meanwhile: only the new account's designs are served.
            return None if blob_entry(await self.async_entries(), sha) is None else data
        return data


class TooLarge(Unreachable):
    """An upstream answer over its cap."""


async def _read_capped(response, limit):
    """The body of [response], refusing more than [limit] bytes whatever its headers say."""
    if response.content_length is not None and response.content_length > limit:
        raise TooLarge("the design server's answer is too large")
    chunks, total = [], 0
    async for chunk in response.content.iter_chunked(65536):
        total += len(chunk)
        if total > limit:
            raise TooLarge("the design server's answer is too large")
        chunks.append(chunk)
    return b"".join(chunks)


def _account(hass):
    return hass.data[DOMAIN]["design_account"]


@websocket_api.websocket_command({vol.Required("type"): "terrazzo/design_account"})
@callback
def ws_status(hass, connection, msg):
    """Whether this Home Assistant is linked to a design server account, and which: never the
    token, only its fingerprint, so the phone can tell whether its own token is the one held."""
    account = _account(hass)
    connection.send_result(
        msg["id"], status(account.link, account.rejected, connection.user.is_admin)
    )


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/design_account/link", vol.Required("token"): str}
)
@websocket_api.require_admin
@websocket_api.async_response
async def ws_link(hass, connection, msg):
    """Links the design server account [token] is a device token of: checked with the design server
    first, so a token it refuses is never stored."""
    token = msg["token"].strip()
    try:
        login, expiry = token_claims(token)
    except BadToken as failure:
        connection.send_error(msg["id"], "invalid_format", str(failure))
        return
    account = _account(hass)
    try:
        entries = await account._fetch_entries(token)
    except Rejected:
        connection.send_error(msg["id"], "unauthorized", "The design server refused this token")
        return
    except Unreachable as failure:
        connection.send_error(msg["id"], "unavailable", str(failure))
        return
    await account.async_set(
        {
            "token": token,
            "login": login,
            "expires_at": expiry,
            "linked_by": connection.user.id,
            "linked_at": int(time.time() * 1000),
        },
        entries,
    )
    connection.send_result(msg["id"], status(account.link, False, True))


@websocket_api.websocket_command({vol.Required("type"): "terrazzo/design_account/unlink"})
@websocket_api.require_admin
@websocket_api.async_response
async def ws_unlink(hass, connection, msg):
    account = _account(hass)
    await account.async_set(None)
    connection.send_result(msg["id"], status(None, False, True))


def _problem(status_code, code, message):
    # Never kept: a link made a moment later must be seen at once.
    return web.json_response(
        {"code": code, "message": message},
        status=status_code,
        headers={"Cache-Control": "no-store"},
    )


class TerrazzoAccountDesignsView(HomeAssistantView):
    """The linked account's designs, for any signed-in Home Assistant user: `manifest.json`,
    `blobs/<sha256>.rc` and `status`. Nothing else is served, and nothing is forwarded as asked:
    each answer is built here from the fixed upstream."""

    url = ACCOUNT_DESIGNS_URL + "/{path:.*}"
    name = "api:terrazzo:account-designs"
    requires_auth = True

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request, path):
        account = _account(self.hass)
        if path == "status":
            user = request["hass_user"]
            return web.json_response(
                status(account.link, account.rejected, getattr(user, "is_admin", False)),
                headers={"Cache-Control": "no-store"},
            )
        if path == "manifest.json":
            return await self._manifest(request, account)
        if path.startswith("blobs/"):
            sha = blob_sha(path[len("blobs/"):])
            if sha is not None:
                return await self._blob(account, sha)
        return _problem(404, "not_found", "Not part of the account designs API.")

    async def _manifest(self, request, account):
        if account.link is None:
            return _problem(409, "not_linked", NOT_LINKED)
        try:
            entries = await account.async_entries()
        except Rejected as failure:
            return _problem(409, "rejected", str(failure))
        except Unreachable as failure:
            _LOGGER.warning("Couldn't list the linked card design account: %s", failure)
            return _problem(502, "unreachable", str(failure))
        body, etag = manifest(entries, time.time() * 1000, refusals=account.cache.refusals)
        # Not kept by a browser: its revalidation would answer the stored body, whose expiry
        # passes, and DesignRepository refuses an expired manifest. A client that stores manifests
        # itself still revalidates by ETag, which renews with the window (design_account_route).
        headers = {"ETag": etag, "Cache-Control": "no-store"}
        if etag in request.headers.get("If-None-Match", ""):
            return web.Response(status=304, headers=headers)
        return web.Response(body=body, content_type="application/json", headers=headers)

    async def _blob(self, account, sha):
        if account.link is None:
            return _problem(409, "not_linked", NOT_LINKED)
        try:
            data = await account.async_blob(sha)
        except Rejected as failure:
            return _problem(409, "rejected", str(failure))
        except Unreachable as failure:
            _LOGGER.warning("Couldn't fetch a linked card design: %s", failure)
            return _problem(502, "unreachable", str(failure))
        if data is None:
            return _problem(404, "not_found", "Not one of the linked account's designs.")
        return web.Response(
            body=data,
            content_type="application/octet-stream",
            headers={"ETag": f'"{sha}"', "Cache-Control": "private, max-age=31536000, immutable"},
        )


@callback
def async_register(hass):
    hass.http.register_view(TerrazzoAccountDesignsView(hass))
    websocket_api.async_register_command(hass, ws_status)
    websocket_api.async_register_command(hass, ws_link)
    websocket_api.async_register_command(hass, ws_unlink)
