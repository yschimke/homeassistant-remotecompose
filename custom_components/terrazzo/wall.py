"""The wall display API: dashboards as a primitive grid, each card's `.rc` and named values, and
taps, for devices that should not parse Lovelace or Home Assistant's state objects (ESPHome panels,
e-paper frames, kiosks). Design: `docs/architecture/wall-display-api.md`; the rules are in
`wall_api.py`.

Every endpoint is a plain Home Assistant API view: `Authorization: Bearer <access token>`, a
long-lived one for a device, and the device sees what that user may see. A card's design and
values come from a card design server's `POST /api/cards/resolve`: the one at
TERRAZZO_DESIGN_SERVER_URL, else the card design add-on (design_server.py finds it), else, for a home
without the add-on, ha.coo.ee, once Terrazzo's options turn that on (_design_server).

Calls to a server of the home's own carry the device's token, which the add-on checks with Core.
ha.coo.ee never gets it, and gets the cards and states without what a design doesn't need
(wall_api.hosted_card, hosted_states).
"""
import asyncio
import base64
import hashlib
import io
import json
import logging
import math
import os
import time
from datetime import timedelta
from types import SimpleNamespace
from typing import NamedTuple

import voluptuous as vol
from aiohttp import ClientError, ClientTimeout, web
from homeassistant.auth.permissions.const import POLICY_CONTROL, POLICY_READ
from homeassistant.components.http import HomeAssistantView
from homeassistant.const import EVENT_STATE_CHANGED
from homeassistant.core import Context, callback
from homeassistant.exceptions import HomeAssistantError, ServiceNotFound, TemplateError, Unauthorized
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.template import Template
from homeassistant.util import dt as dt_util

from . import design_server, edits, wall_api, wall_pages, wall_panel_settings, wall_panels, wall_pending
from .const import CONF_DASHBOARD, CONF_HOSTED_DESIGNS, DOMAIN
from .design_account_route import Rejected, Unreachable
from .design_route import ADDON_PORT

_LOGGER = logging.getLogger(__name__)

RESOLVE_TIMEOUT = ClientTimeout(total=30)
# A burst of state changes (a scene) is resolved once: a woken poll waits this long first.
SETTLE = 0.15
# A text whose template reads the time, or every state there is, is rendered again at most this often
# (s), as Home Assistant does.
TEXT_FRESH_FOR = 60
# A graph's history is read from the recorder at most this often (s). Its last reading is the state now.
HISTORY_FRESH_FOR = 300
# A card without a design is asked for again at most this often (s).
SKIPPED_FOR = 300
# The linked account's design list isn't asked for again for this long after it couldn't be read (s).
ACCOUNT_RETRY = 60
# Resolves in flight per poll.
PARALLEL = 4
# A hub nobody polled for this long is dropped.
IDLE = 600
# Blobs are content-addressed and small; keep the most recent in memory.
BLOB_CACHE = 256
# Scaled pictures kept, by (source URL, box, fit, format); fonts' manifest, for this long.
PICTURE_CACHE = 64
# A picture is fetched from its source at most this often (s) for one size: a panel showing a
# camera, or several panels, don't pull a still each poll. `fresh=1` (a tap) fetches it now.
PICTURE_FRESH_FOR = 60
FONTS_FOR = 300
# The longest glyph query passed on: a few dozen characters, percent-encoded.
GLYPH_QUERY_MAX = 2048
# A picture larger than this isn't fetched.
MAX_PICTURE_BYTES = 10 * 1024 * 1024
ENV_DESIGN_SERVER = "TERRAZZO_DESIGN_SERVER_URL"
LOVELACE_UPDATED = "lovelace_updated"
REGISTRIES_UPDATED = ("device_registry_updated", "entity_registry_updated")

_last_epoch = 0


def _next_epoch():
    """The time in milliseconds, but never one given before: two hubs made within a millisecond would
    otherwise take each other's cursors, and a panel would miss that everything changed."""
    global _last_epoch
    _last_epoch = max(_last_epoch + 1, int(time.time() * 1000))
    return _last_epoch


def _json(data, status=200):
    response = web.json_response(data, status=status)
    response.headers["Cache-Control"] = "no-store"
    return response


def _error(failure):
    return _json({"message": failure.message}, status=failure.status)


def _look(request):
    """The card style, light or dark, palette, and player a request asks for. The player is the
    display a small device draws on and what it can play, `(density, font_scale, width, height,
    profile, scale)` from those query names: the design server makes each design for it (wall_api.player).
    Then its picture limit, the colour it wants behind its cards, and how it lays them out."""
    query = getattr(request, "query", request)  # A request, or its query.
    return (
        query.get("style") or "classic",
        query.get("dark", "").lower() in ("1", "true", "yes"),
        query.get("palette") or None,
        wall_api.player(
            query.get("density"),
            query.get("font_scale"),
            query.get("width"),
            query.get("height"),
            query.get("profile"),
            query.get("scale"),
        ),
        wall_api.picture_max(query.get("picture_max")),
        wall_api.color(query.get("card_background")),
        wall_api.chosen_layout(query.get("layout")),
    )


async def _wall_dashboards(hass, user):
    """The dashboards [user] may see that a wall can show, as `/dashboards` lists them."""
    configs = {}
    for key, (dashboard, config) in edits.visible_dashboards(hass, user).items():
        try:
            cards = await dashboard.async_load(False)
        except HomeAssistantError:
            continue
        if wall_api.has_cards(cards):
            configs[key] = config
    return wall_api.dashboard_list(configs, _chosen_dashboard(hass))


async def _settings(hass, user, query):
    """The settings dashboard for the panel asking: its home (`home=`), theme and mode (the look's
    `style=` and `dark=`) marked, and its home dashboard's first cards as each theme's preview."""
    dashboards = await _wall_dashboards(hass, user)
    home = query.get("home") or next((d["url_path"] for d in dashboards if d["default"]), None)
    try:
        preview = wall_api.preview_cards((await _dashboard(hass, user, home))[1]) if home else []
    except wall_api.WallError:
        preview = []
    style, dark = _look(query)[:2]
    # The buttons' slot: a sensor this user can read that has a state.
    entity = next(
        (
            state.entity_id
            for state in hass.states.async_all("sensor")
            if state.state not in ("unavailable", "unknown")
            and user.permissions.check_entity(state.entity_id, POLICY_READ)
        ),
        wall_api.SETTINGS_ENTITY,
    )
    return wall_api.settings_config(dashboards, home, style, dark, preview, entity)


def _details(hass, user, entity):
    """The details dashboard of [entity]. Raises WallError(404) when there is none for [user]."""
    if not _has_details(hass, user, entity):
        raise wall_api.WallError(404, f"No entity {entity}")
    state = hass.states.get(entity)
    unit = hass.config.units.temperature_unit
    return wall_api.titled_sections(
        wall_api.details_config(entity, state.state, state.attributes, unit)
    )


def _has_details(hass, user, entity):
    """Whether there is such an entity, and [user] may read it."""
    return user.permissions.check_entity(entity, POLICY_READ) and hass.states.get(entity) is not None


async def raw_configs(hass, user, wanted=None):
    """url_path → config as it is saved, of the dashboards [user] may see that a wall can show: all, or
    those [wanted]."""
    configs = {}
    for key, (dashboard, _) in edits.visible_dashboards(hass, user).items():
        path = key or wall_api.DEFAULT_DASHBOARD
        if wanted is not None and path not in wanted:
            continue
        try:
            config = await dashboard.async_load(False)
        except HomeAssistantError:
            continue
        if wall_api.has_cards(config):
            configs[path] = config
    return configs


async def _composed(hass, user, panel_id):
    """The dashboard of the views chosen for a panel, without the cards hidden on it. Raises
    WallError(404) for another user's panel: it has what that user may see."""
    panel = wall_panels.panels_of(hass).panels.of(panel_id, user.id)
    if panel is None:
        raise wall_api.WallError(404, f"No panel {panel_id}")
    pages, hidden = panel.settings.get("pages") or [], panel.settings.get("hidden") or []
    home = panel.settings.get("start")
    if home is None or wall_pages.panel_of(home):
        listed = await _wall_dashboards(hass, user)
        home = next((d["url_path"] for d in listed if d["default"]), wall_api.DEFAULT_DASHBOARD)
    configs = await raw_configs(hass, user, {home, *(page["dashboard"] for page in pages)})
    config = wall_pages.compose(configs, pages, hidden, home)
    if pages and not config["views"]:
        # All of them were deleted since.
        config = wall_pages.compose(configs, [], hidden, home)
    return wall_api.titled_sections(config)


def _panel_settings(hass, user, panel_id):
    """The dashboard of a panel's own settings: cards of its device's entities. Raises WallError(404)
    for another user's panel."""
    panel = wall_panels.panels_of(hass).panels.of(panel_id, user.id)
    if panel is None:
        raise wall_api.WallError(404, f"No panel {panel_id}")
    registry = er.async_get(hass)
    entities = {}
    for key, domain in wall_panel_settings.ENTITIES.items():
        entity = registry.async_get_entity_id(domain, DOMAIN, wall_panel_settings.unique_id(panel_id, key))
        # One that somebody disabled has no state.
        if entity is not None and hass.states.get(entity) is not None:
            entities[key] = entity
    return wall_api.titled_sections(wall_panel_settings.config(panel, entities))


async def _dashboard(hass, user, url_path, query=None):
    """(url_path or None, the dashboard's config). [query] is the request's, which the settings
    dashboard is made from. Raises WallError."""
    if url_path == wall_api.SETTINGS_DASHBOARD:
        return url_path, await _settings(hass, user, query or {})
    if (entity := wall_api.details_entity(url_path)) is not None:
        return url_path, _details(hass, user, entity)
    if (panel_id := wall_pages.panel_of(url_path)) is not None:
        return url_path, await _composed(hass, user, panel_id)
    if (panel_id := wall_panel_settings.panel_of(url_path)) is not None:
        return url_path, _panel_settings(hass, user, panel_id)
    key = None if url_path in (None, "", wall_api.DEFAULT_DASHBOARD) else url_path
    found = edits.visible_dashboards(hass, user).get(key)
    if found is None:
        raise wall_api.WallError(404, f"No dashboard {url_path}")
    try:
        config = await found[0].async_load(False)
    except HomeAssistantError:
        raise wall_api.WallError(
            422,
            f"Dashboard {url_path} is generated by Home Assistant and has no saved cards; take "
            "control of it (Edit dashboard → ⋮ → Take control) to show it on a wall display.",
        ) from None
    return key, wall_api.titled_sections(config)


class DesignServer(NamedTuple):
    """Where a request's designs come from, and how to ask there."""

    url: str
    # The headers every call to it carries: the device's token, never for ha.coo.ee.
    headers: dict
    # ha.coo.ee, which is sent less (wall_api.hosted_card, hosted_states).
    hosted: bool


async def _design_server(hass, request):
    """The DesignServer for [request]: TERRAZZO_DESIGN_SERVER_URL, else the add-on, else ha.coo.ee.
    Raises WallError(503) when there is none: the add-on is installed but stopped, or may be, or
    the options haven't turned ha.coo.ee on."""
    url = os.environ.get(ENV_DESIGN_SERVER)
    if not url:
        try:
            info = await design_server.async_find(hass, strict=True)
        except design_server.NotKnown:
            raise wall_api.WallError(503, wall_api.ADDON_UNKNOWN) from None
        url = wall_api.addon_url(info, ADDON_PORT)
        if url is None:
            entries = hass.config_entries.async_entries(DOMAIN)
            if not entries or not entries[0].options.get(CONF_HOSTED_DESIGNS, False):
                raise wall_api.WallError(503, wall_api.HOSTED_OFF)
            url = wall_api.HOSTED_DESIGNS
    hosted = wall_api.is_hosted(url)
    authorization = None if hosted else request.headers.get("Authorization")
    headers = {"Authorization": authorization} if authorization else {}
    return DesignServer(url.rstrip("/"), headers, hosted)


def _linked_account(hass):
    """Who is linked to this Home Assistant's designs (design_account.py), or None. The name of the
    account, never its token."""
    account = hass.data.get(DOMAIN, {}).get("design_account")
    return (account.link.get("login") or True) if account is not None and account.link else None


def _state_text(hass, user, entity):
    """[entity]'s state string if [user] may read it, else None."""
    if not user.permissions.check_entity(entity, POLICY_READ):
        return None
    state = hass.states.get(entity)
    return None if state is None else state.state


def _shown(hass, user, card):
    """The card a wall display draws for [card] now (through `conditional` wrappers). Raises
    WallError(404) while its conditions hide it."""
    shown = wall_api.shown_card(card, lambda entity: _state_text(hass, user, entity), user.id)
    if shown is None:
        raise wall_api.WallError(404, "This card is hidden by its conditions.")
    return shown


def _rendered(hass, user, card):
    """[card] with its texts' templates rendered by Home Assistant, as its own markdown card shows
    them, and what each read (a RenderInfo), to know when to render it again."""
    infos = []

    def render(content, config):
        try:
            info = Template(content, hass).async_render_to_info({"config": config, "user": user.name})
            infos.append(info)
            return str(info.result())
        except TemplateError as failure:
            _LOGGER.debug("A text on a wall display: %s", failure)
            return "This text's template has an error."

    return wall_api.render_texts(card, render), infos


def _with_printers(hass, user, card):
    """[card] with the entities its printer cards draw (wall_api.with_printers), of what [user] may
    read."""
    if not wall_api.printer_cards(card):
        return card
    from homeassistant.helpers import device_registry as dr
    from homeassistant.helpers import entity_registry as er

    devices = dr.async_get(hass)

    def registered(entry):
        if entry.platform != wall_api.PRINTER_PLATFORM:
            return wall_api.Registered(entry.device_id, entry.platform)
        device = devices.async_get(entry.device_id) if entry.device_id else None
        name = device and (device.name_by_user or device.name)
        return wall_api.Registered(
            entry.device_id, entry.platform, name, user.permissions.check_entity(entry.entity_id, POLICY_READ)
        )

    states = {
        state.entity_id: state
        for state in hass.states.async_all(("sensor", "binary_sensor", "button"))
        if user.permissions.check_entity(state.entity_id, POLICY_READ)
    }
    entries = {entry.entity_id: registered(entry) for entry in er.async_get(hass).entities.values()}
    return wall_api.with_printers(card, states, entries)


def _readable(hass, user, card):
    """[card]'s entities' states that [user] may read, by entity id. A graph's row that draws another
    entity's reading has that for its state, and a set point a panel asked for is already moved."""
    out = {}
    pending = _wall(hass).pending
    sources = wall_api.reading_sources(card)
    for entity in [*wall_api.entity_ids(card), *wall_api.printer_entities(card)]:
        if (source := sources.get(entity)) is not None:
            if _has_details(hass, user, source["entity"]):
                read = hass.states.get(source["entity"])
                out[entity] = SimpleNamespace(
                    state=wall_api.reading(source, read.state, read.attributes),
                    attributes=wall_api.reading_attributes(source),
                )
        elif user.permissions.check_entity(entity, POLICY_READ) and (
            state := hass.states.get(entity)
        ) is not None:
            out[entity] = pending.shown(entity, state)
    return out


def _resolve_states(hass, user, card):
    """[card]'s readable states plus the shared entities' ([wall_api.SHARED_ENTITIES]) the user may
    read: what a resolve sends, so a design's `HA:sun.sun.*` values are this home's sun."""
    out = _readable(hass, user, card)
    for entity in wall_api.SHARED_ENTITIES:
        if entity not in out and user.permissions.check_entity(entity, POLICY_READ):
            if (state := hass.states.get(entity)) is not None:
                out[entity] = state
    return out


def _pictures(hass, user, card):
    """entity id → `entity_picture` for [card]'s entities [user] may read: its own, or that of the
    `camera_image` drawn for it."""
    cameras = wall_api.camera_pictures(card)
    out = {}
    for entity, state in _readable(hass, user, card).items():
        if camera := cameras.get(entity):
            may_read = user.permissions.check_entity(camera, POLICY_READ)
            state = hass.states.get(camera) if may_read else None
        if state is not None and isinstance(state.attributes.get("entity_picture"), str):
            out[entity] = state.attributes["entity_picture"]
    return out


async def _recorded(hass, windows, sources=None):
    """The readings of each entity over its hours in [windows], from the recorder. One in [sources]
    has the readings of the entity named there."""
    sources = sources or {}
    end = dt_util.utcnow()

    def points(recorded):
        out = {}
        for (entity, hours, _), states in recorded.items():
            start = end - timedelta(hours=hours)
            for wanted, window in windows.items():
                source = sources.get(wanted) or {"entity": wanted}
                if (source["entity"], window) != (entity, hours):
                    continue
                read = [
                    (state.last_updated.timestamp(), wall_api.reading(source, state.state, state.attributes))
                    for state in states
                ]
                out[wanted] = wall_api.readings(read, start.timestamp(), end.timestamp())
        return out

    wanted = {}
    for entity, hours in windows.items():
        source = sources.get(entity) or {"entity": entity}
        key = (source["entity"], hours)
        wanted[key] = wanted.get(key, False) or source.get("attribute") is not None
    asked = [(entity, hours, attributes) for (entity, hours), attributes in wanted.items()]
    return await _read_recorder(hass, asked, end, points) or {}


async def _changed(hass, entity):
    """[entity]'s last changes of state as (time, state), newest first, or None if the recorder can't
    say."""
    end = dt_util.utcnow()

    def points(recorded):
        states = next(iter(recorded.values()), [])
        since = end - timedelta(hours=wall_api.DETAILS_HOURS)
        return wall_api.last_changes([(state.last_changed, state.state) for state in states], since)

    return await _read_recorder(hass, [(entity, wall_api.DETAILS_HOURS, False)], end, points)


async def _read_recorder(hass, asked, end, take):
    """[take] of the states recorded for each (entity, hours, whether with attributes) in [asked], up
    to [end]. It runs beside the event loop. None without a recorder, or when it fails."""
    if not asked or "recorder" not in hass.config.components:
        return None
    from homeassistant.components.recorder import get_instance
    from homeassistant.components.recorder.history import get_significant_states

    def read():
        recorded = {}
        for hours, attributes in {(hours, attributes) for _, hours, attributes in asked}:
            entities = [entity for entity, *how in asked if how == [hours, attributes]]
            found = get_significant_states(
                hass,
                end - timedelta(hours=hours),
                entity_ids=entities,
                significant_changes_only=False,
                no_attributes=not attributes,
            )
            recorded.update({(entity, hours, attributes): states for entity, states in found.items()})
        return take(recorded)

    try:
        return await get_instance(hass).async_add_executor_job(read)
    except Exception:  # noqa: BLE001 - the recorder's own database errors; the card says it has none.
        _LOGGER.warning("Couldn't read history for a wall display", exc_info=True)
        return None


async def _said(hass, entity, states):
    """What Home Assistant calls each of [entity]'s [states], in its own language: a door's `on` is
    Open."""
    from homeassistant.helpers import entity_registry as er
    from homeassistant.helpers.translation import async_translate_state

    domain = wall_api.domain_of(entity)
    entry = er.async_get(hass).async_get(entity)
    now = hass.states.get(entity)
    device_class = now.attributes.get("device_class") if now else None
    platform, key = (entry.platform, entry.translation_key) if entry else (None, None)
    return {
        state: async_translate_state(hass, state, domain, platform, key, device_class)
        for state in states
    }


async def _resolve(hass, user, server, card, look, history=None):
    """The design [server]'s resolve of [card] with the current states of its entities [user] may
    read: (sha, exact, values). An entity they may not read, or that doesn't exist, is sent as
    unavailable, as Home Assistant's own card shows it: the card still has its exact design, with
    that slot's unavailable values. Raises WallError."""
    printers = {}
    if wall_api.printer_cards(card):
        card = _with_printers(hass, user, card)
        card, printers = wall_api.sent_printers(card, _readable(hass, user, card))
    if not server.hosted:
        states = {**_sent_states(hass, user, card), **printers}
        return await _post_resolve(hass, server, card, states, look, history)
    # ha.coo.ee gets only what this card draws: not its `bindings:` entities, which a resolve
    # doesn't read, and the sun only once a design turns out to read it.
    drawn = wall_api.hosted_card(wall_api.strip_wrapper_meta(card, wall_api.own_designs(card)))
    states = wall_api.hosted_states({**_sent_states(hass, user, drawn), **printers})
    unread = set(wall_api.SHARED_ENTITIES) - set(wall_api.entity_ids(drawn))
    shared = {entity: states.pop(entity) for entity in unread & set(states)}
    # A text's template can read any entity here: its words stay at home, and go back into the answer.
    words = []
    sent = {**wall_api.wrapper_meta(card), **wall_api.mask_texts(drawn, words)}
    sha, exact, values = await _post_resolve(hass, server, sent, states, look, history)
    if shared and wall_api.reads_shared(values):
        sha, exact, values = await _post_resolve(hass, server, sent, {**states, **shared}, look, history)
    return sha, exact, wall_api.unmask(values, words)


async def _resolve_sized(hass, user, server, card, look, history=None):
    """[_resolve] of [card], and whether the cards in it that have a size got it: a server from before
    cards had one draws them as tall as they come."""
    if not wall_api.has_sizes(card):
        return True, await _resolve(hass, user, server, card, look, history)
    try:
        found = await _resolve(hass, user, server, card, look, history)
        if found[1]:
            return True, found
    except wall_api.WallError as failure:
        if failure.status != 404:
            raise
    return False, await _resolve(hass, user, server, wall_api.without_sizes(card), look, history)


def _sent_states(hass, user, card):
    states = {
        entity: {"state": state.state, "attributes": dict(state.attributes)}
        for entity, state in _resolve_states(hass, user, card).items()
    }
    pictures = _pictures(hass, user, card)
    for entity in states.keys() & wall_api.camera_pictures(card).keys():
        states[entity]["attributes"].pop("entity_picture", None)
        if entity in pictures:
            states[entity]["attributes"]["entity_picture"] = pictures[entity]
    for entity in wall_api.entity_ids(card):
        states.setdefault(entity, {"state": "unavailable", "attributes": {}})
    if any(entity == wall_api.NO_ENTITY for entity, _ in wall_api.slot_entries(card) or []):
        states[wall_api.NO_ENTITY] = {"state": "idle", "attributes": {}}
    return states


async def _own_designs(hass, card):
    """The linked account's entries of the own designs (`user:`) that [card] and the cards in it are
    set to: which designs an account has is for the server to be told, never the account's token.
    Empty without a link, or when its list was never read: those cards have their ordinary designs."""
    ids = wall_api.own_designs(card)
    account = hass.data.get(DOMAIN, {}).get("design_account") if ids else None
    if account is None or account.link is None:
        return []
    wall = _wall(hass)
    if time.monotonic() >= wall.account_retry:
        try:
            wall.account_entries = (account.link, await account.async_entries())
        except (Rejected, Unreachable) as failure:
            _LOGGER.debug("Couldn't list the linked account's designs: %s", failure)
            if isinstance(failure, Rejected):
                wall.account_entries = (None, [])  # The account no longer lets this home have them.
            wall.account_retry = time.monotonic() + ACCOUNT_RETRY
    link, entries = wall.account_entries
    return [entry for entry in entries if entry.get("designId") in ids] if link is account.link else []


async def _with_blobs(hass, own, missing):
    """[own] with the bytes of those the server is [missing], or None when they can't be had."""
    account = hass.data[DOMAIN]["design_account"]
    out = []
    for entry in own:
        if entry.get("sha256") in missing:
            try:
                data = await account.async_blob(entry["sha256"])
            except (Rejected, Unreachable) as failure:
                _LOGGER.warning("Couldn't fetch a linked card design: %s", failure)
                return None
            if data is None:
                return None
            entry = {**entry, "data": base64.b64encode(data).decode()}
        out.append(entry)
    return out


async def _post_resolve(hass, server, card, states, look, history=None):
    """[server]'s answer for [card] with [states]: (sha, exact, values). Raises WallError."""
    style, dark, palette, player = look[:4]
    own = await _own_designs(hass, card)
    named = {entry["designId"] for entry in own}
    design_id = card.get("design_id") if isinstance(card, dict) else None
    card_style = (card.get("card_style") if isinstance(card, dict) else None) or style
    body = {
        "states": states,
        "cardStyle": card_style,
        "dark": dark,
    }
    if isinstance(design_id, str) and design_id.strip():
        body["designId"] = design_id.strip()
    if history:
        body["history"] = history
    # The home's zone, not the add-on's: the sun's times are minutes of the home's local day.
    if time_zone := getattr(hass.config, "time_zone", None):
        body["timeZone"] = time_zone
    if palette:
        body["palette"] = palette
    if player:
        display = {"density": player[0], "fontScale": player[1]}
        if player[2] is not None:
            display.update(width=player[2], height=player[3])
        if player[5] is not None:
            display["scale"] = player[5]
        body["player"] = {"display": display}
        if player[4]:
            body["player"]["profile"] = player[4]
        if background := look[5]:
            body["player"]["colors"] = wall_api.card_colors(background, dark)
    status, match = await _ask_resolve(hass, server, body, own, named, card)
    if status == 409 and own and isinstance(match, dict):
        # The add-on, which hasn't these designs yet.
        own = await _with_blobs(hass, own, match.get("missing") or [])
        if own:
            status, match = await _ask_resolve(hass, server, body, own, named, card)
    if status in (404, 409, 413) and named:
        # A server that doesn't know of own designs, or couldn't get one: the ordinary designs.
        named = set()
        status, match = await _ask_resolve(hass, server, body, [], (), card)
    if status == 404:
        raise wall_api.WallError(404, f"No design draws this {card.get('type')} card yet.")
    if status >= 400 or not isinstance(match, dict):
        raise wall_api.WallError(502, f"The design server answered {status}.")
    sha = match.get("sha256")
    if not isinstance(sha, str) or not wall_api.SHA256.match(sha):
        raise wall_api.WallError(502, "The design server's answer has no design.")
    # A card whose own design is gone (unlinked, removed) has its ordinary size again.
    for design in wall_api.own_designs(card) - named:
        _wall(hass).own_shapes.pop((design, look), None)
    heights = match.get("ownHeights")
    if player and player[2] and isinstance(heights, dict):
        shapes = _wall(hass).own_shapes
        for design, tall in heights.items():
            if shape := wall_api.own_shape(tall):
                # A design published again starts anew.
                made = sorted(entry["sha256"] for entry in own if entry["designId"] == design)
                before, known = shapes.get((design, look), (None, None))
                shapes[design, look] = (made, wall_api.taller(known, shape) if before == made else shape)
    return sha, bool(match.get("exact")), dict(match.get("bindings") or {})


async def _ask_resolve(hass, server, body, own, named, card):
    """(status, JSON) of [server]'s answer to the resolve [body] of [card], with the own designs
    [own], whose ids are [named]. The JSON is None but for a match, or designs the server lacks."""
    sent = wall_api.own_pictures(wall_api.strip_wrapper_meta(card, named))
    body = {"card": wall_api.without_own_keys(sent), **body}
    if own:
        body["ownDesigns"] = own
    try:
        async with async_get_clientsession(hass).post(
            f"{server.url}/api/cards/resolve",
            json=body,
            headers=server.headers,
            timeout=RESOLVE_TIMEOUT,
        ) as response:
            if response.status >= 400 and response.status != 409:
                return response.status, None
            return response.status, await response.json(content_type=None)
    except (ClientError, TimeoutError, ValueError) as failure:
        raise wall_api.WallError(502, f"The design server didn't answer: {failure}") from None


def _by_time(info):
    """Whether a text that read [info] is rendered again by the clock, not by what changed."""
    return info.has_time or info.all_states


def _own_shapes(hass, look):
    """How tall each own design drawn in [look] is at a few widths (wall_api.own_shape), by its id."""
    return {design: shape for (design, drawn), (_, shape) in _wall(hass).own_shapes.items() if drawn == look}


def _facts(hass, entity):
    """What is known of how [entity]'s tile is drawn in the rich layout (wall_api.entity_facts)."""
    from homeassistant.helpers import entity_registry as er

    entry = er.async_get(hass).async_get(entity)
    state = hass.states.get(entity)
    return wall_api.entity_facts(state.attributes if state else {}, entry.unit_of_measurement if entry else None)


def _shaped(config, shapes, look):
    """[config] with its own designs' sizes on [look]'s screen, which its cards are packed by."""
    player, max_share = look[3], look[4]
    if not shapes or player is None:
        return config
    max_area = None if max_share is None else max_share * player[2] * player[3]
    return wall_api.with_own_shapes(config, shapes, player[3], max_area)


class Hub:
    """One dashboard in one look for one user: its cards, the entities they show, and a
    ValueStore. Per user, since what a user may read decides the values."""

    def __init__(self, key, user, url_path, look, config, shapes=None, facts=None):
        """[shapes]: how tall each own design is, where it's known (_own_shapes). [facts]: what is known
        of an entity ([_facts])."""
        self.key = key
        self.user = user
        self.url_path = url_path
        self.look = look
        self.etag = wall_api.config_etag(config)
        self.shapes = shapes or {}
        config = self.config = _shaped(config, self.shapes, look)
        self.layout = wall_api.layout(config, url_path)
        self.cards = {}
        self.by_entity = {}
        self.locks = {}
        self.dirty = set()
        # The cards with an entity's last changes.
        self.changing = set()
        for cid in wall_api.view_card_ids(self.layout):
            self._add(cid)
        # Cards whose last resolve carried a shared value (`HA:sun.sun.*`): a shared entity's change
        # changes them, and only them.
        self.shared_readers = set()
        # Card id → what its texts' templates read (RenderInfos), and when they were rendered.
        self.texts = {}
        # (Entity, hours) → its readings, and when they were read; and the cards with graphs, or
        # with an entity's last changes.
        self.readings = {}
        # Entity → its state's last change when they were read, its last changes, and when.
        self.changes = {}
        self.graphs = set()
        self.store = wall_api.ValueStore(epoch=_next_epoch())
        self.retry = set()
        # A player with a screen size polls screens: each view packed a screen at a time
        # (wall_api.screens), view index → its screen ids, in order. A card found not to draw in a
        # stack is set [apart], one with no design at all is [skip]ped, and the views are packed
        # again ([_pack]), so the list can change; the store stamps each version.
        self.screens = {}
        # Card id → whether it draws inside a stack (a one-card stack of it has a design).
        self.stackable = {}
        cards = {cid: self.cards[cid] for cid in wall_api.view_card_ids(self.layout)}
        self.alike = {
            cid
            for view in self.layout["views"]
            for cid in wall_api.alike({c: cards[c] for c in wall_api.view_card_ids({"views": [view]})})
        }
        self.apart = set()
        # Card id → when it was last found to have no design.
        self.skip = {}
        # The cards their conditions hide now, which take no room on a screen.
        self.hidden = set()
        # Card id → the card with its longest texts so far, for the room it takes, and when they
        # were last rendered. Never a shorter one, so that the screens don't come and go.
        self.sized = {}
        # Card id → the card as it shows now, when only some of the cards in it may hide.
        self.partly = {}
        # The screens whose cards a design server drew without their sizes (_resolve_sized).
        self.unsized = set()
        # The cards with the rich layout, and what is known of the entities that decide how they are
        # drawn: a sensor says its unit only once its integration has started.
        self.rich = wall_api.rich_cards(config, look[6] if len(look) > 6 else None)
        self.find_facts = facts
        self.facts = dict.fromkeys(wall_api.charted_entities(config, self.rich))
        self._learn()
        self.wake = asyncio.Event()
        self._pack()
        self.used = time.monotonic()

    def _add(self, cid):
        """Track card or screen [cid]: its config, the entities that change it, dirty."""
        if cid in self.cards:
            return
        card = wall_api.find_card(self.config, cid)
        self.cards[cid] = card
        if wall_api.changes_of(card):
            self.changing.add(cid)
        for entity in wall_api.watched_entities(card):
            self.by_entity.setdefault(entity, set()).add(cid)
        # One resolve per card at a time, so a later one (with later states) is always stored last.
        self.locks[cid] = asyncio.Lock()
        self.dirty.add(cid)

    def _learn(self):
        """Looks for what isn't known yet of an entity. Whether there is news. One that turned out to be
        neither may only have been unavailable, with no unit, so it is looked at again; one known as a
        percentage or measured stays so, however it is now, so that the screens don't come and go."""
        if not self.find_facts:
            return False
        unsure = [entity for entity, known in self.facts.items() if known in (None, "other")]
        found = {entity: self.find_facts(entity) for entity in unsure}
        is_news = any(found[entity] not in (None, "other") for entity in unsure)
        self.facts.update(found)
        return is_news

    def _pack(self):
        """Pack each view into screens for the player's height, with what's known of which cards
        stack. Returns every screen id."""
        player = self.look[3]
        if player is None or player[3] is None:
            return []
        gone = self.skip.keys() | self.hidden
        wall_api.screens(self.layout, player[3], self.apart, gone, player[2], self.config, player[1],
                         {**{cid: card for cid, (card, _) in self.sized.items()}, **self.partly}, self.rich, self.facts, self.look[0], self.alike)
        for view in self.layout["views"]:
            self._set_screens(view["index"], [screen["id"] for screen in view["screens"]])
        return [sid for ids in self.screens.values() for sid in ids]

    def _set_screens(self, view, ids):
        for sid in ids:
            self._add(sid)
        self.screens[view] = list(ids)
        self.store.set_screens(view, ids)

    def entity_changed(self, entity):
        cids = set(self.by_entity.get(entity, ()))
        if entity in wall_api.SHARED_ENTITIES:
            cids |= self.shared_readers
        for cid, (infos, _) in self.texts.items():
            if any(not _by_time(info) and info.filter(entity) for info in infos):
                cids.add(cid)
        if cids:
            self.dirty |= cids
            self.wake.set()

    def devices_changed(self):
        """A device or its entities were added, renamed or removed: a printer card's may be others."""
        cids = {cid for cid, card in self.cards.items() if wall_api.printer_cards(card)}
        for cid in cids & self.skip.keys():
            self.skip[cid] = -math.inf
        if cids:
            self.dirty |= cids
            self.wake.set()

    async def try_skipped(self, hass, server):
        """Asks again for the cards without a design, each once in [SKIPPED_FOR]: a device may have
        come, or the server may have a design for it now. One that has is packed again."""
        now = time.monotonic()
        due = [cid for cid, at in self.skip.items() if at <= now - SKIPPED_FOR and cid not in self.hidden]
        self.skip.update(dict.fromkeys(due, now))
        gate = asyncio.Semaphore(PARALLEL)

        async def draws(cid):
            async with gate:
                try:
                    card = wall_api.shown_card(
                        self.cards[cid], lambda entity: _state_text(hass, self.user, entity), self.user.id
                    )
                    if card is None:
                        return False
                    card = _rendered(hass, self.user, card)[0]
                    if self.look[3] is not None:
                        card = wall_api.panel_card(card, self.look[3], self.look[4])
                    await _resolve(hass, self.user, server, card, self.look)
                except wall_api.WallError:
                    return False
                return True

        found = [cid for cid, drawn in zip(due, await asyncio.gather(*map(draws, due))) if drawn]
        for cid in found:
            self.skip.pop(cid, None)
            self.stackable = {key: known for key, known in self.stackable.items() if key[0] != cid}
            self.apart.discard(cid)
        if found:
            before = {sid for ids in self.screens.values() for sid in ids}
            # A screen may come back under the name it had, when it had no design to send.
            self.dirty |= set(self._pack()) - before

    def arrange(self, hass):
        """Packs the views again when the cards that are hidden have changed, or a text needs more
        room than it had."""
        if not self.screens:
            return
        cards = {cid: self.cards[cid] for cid in wall_api.view_card_ids(self.layout)}
        hidden = wall_api.hidden_cards(
            cards, lambda entity: _state_text(hass, self.user, entity), self.user.id
        )
        shown = {cid: card for cid, card in cards.items() if cid not in hidden}
        # Both, whatever the first one says.
        is_news = any([self._size_texts(hass, shown), self._learn()])
        partly = {
            cid: wall_api.shown_card(
                self.sized.get(cid, (card,))[0], lambda entity: _state_text(hass, self.user, entity), self.user.id
            )
            for cid, card in shown.items()
            if card.get("type") != wall_api.CONDITIONAL_CARD and wall_api.may_hide_some(card)
        }
        if is_news or hidden != self.hidden or partly != self.partly:
            self.hidden, self.partly = hidden, partly
            self._pack()

    def _size_texts(self, hass, cards):
        """Renders the templates of [cards] that are due. Whether one is new, or longer."""
        width = self.look[3] and self.look[3][2]
        if width is None:
            return False
        scale = self.look[3][1]
        grew = False
        now = time.monotonic()
        for cid, card in cards.items():
            old, at = self.sized.get(cid, (None, None))
            if (old and at > now - TEXT_FRESH_FOR) or not wall_api.has_template(card):
                continue
            card = _rendered(hass, self.user, card)[0]
            if old and wall_api.drawn_height(card, width, scale) <= wall_api.drawn_height(old, width, scale):
                card = old
            else:
                grew = True
            self.sized[cid] = (card, now)
        return grew

    def age_texts(self):
        """Marks dirty the cards with a text that is due to be rendered again."""
        due = time.monotonic() - TEXT_FRESH_FOR
        self.dirty |= {
            cid for cid, (infos, at) in self.texts.items() if at <= due and any(map(_by_time, infos))
        }
        due = time.monotonic() - HISTORY_FRESH_FOR
        if any(at <= due for _, at in self.readings.values()):
            self.readings = {key: kept for key, kept in self.readings.items() if kept[1] > due}
            self.dirty |= self.graphs
        # A line's Today is Yesterday after midnight.
        if any(at <= due for _, _, at in self.changes.values()):
            self.changes.clear()
            self.dirty |= self.changing

    async def _history(self, hass, cid, card):
        """The readings the graphs in [card] draw, of what the user may read, up to the state now."""
        allowed = _resolve_states(hass, self.user, card)
        windows = {e: hours for e, hours in wall_api.history_windows(card).items() if e in allowed}
        (self.graphs.add if windows else self.graphs.discard)(cid)
        missing = {e: hours for e, hours in windows.items() if (e, hours) not in self.readings}
        found = await _recorded(hass, missing, wall_api.reading_sources(card))
        for entity, hours in missing.items():
            self.readings[entity, hours] = (found.get(entity, []), time.monotonic())
        out = {}
        for entity, hours in windows.items():
            past = self.readings[entity, hours][0] if (entity, hours) in self.readings else []
            if past:
                out[entity] = [*past[:-1], allowed[entity].state]
        return out

    async def _with_changes(self, hass, card):
        """[card] with the last changes its texts are, of what the user may read."""
        texts = {}
        for entity in wall_api.changes_of(card):
            if not _has_details(hass, self.user, entity):
                continue
            state = hass.states.get(entity)
            if entity not in self.changes or self.changes[entity][0] != state.last_changed:
                changes = await _changed(hass, entity) or []
                # The recorder writes a moment later than the change.
                if not changes or changes[0][1] != state.state:
                    changes = [(state.last_changed, state.state), *changes]
                self.changes[entity] = (state.last_changed, changes, time.monotonic())
            changes = self.changes[entity][1]
            said = await _said(hass, entity, {state for _, state in changes})
            local = [(dt_util.as_local(at), said[state]) for at, state in changes]
            texts[entity] = wall_api.changes_text(local, dt_util.now())
        return wall_api.with_changes(card, texts)

    async def refresh(self, hass, server, card_ids):
        """Resolve the dirty cards among [card_ids]."""
        todo = [cid for cid in card_ids if cid in self.dirty]
        if not todo:
            return
        self.dirty -= set(todo)
        try:
            await self._resolve_cards(hass, server, todo)
        except asyncio.CancelledError:
            # The device hung up, as a panel does with the poll it holds when it is tapped. The next
            # poll, or one that waits for these cards now, has to resolve them.
            self.dirty |= set(todo)
            self.wake.set()
            raise

    async def _resolve_cards(self, hass, server, todo):
        gate = asyncio.Semaphore(PARALLEL)

        unstacked = []
        undrawn = []

        async def one(cid):
            async with gate, self.locks[cid]:
                try:
                    # States are read once the lock is held: after any resolve still in flight.
                    # A `conditional` is drawn as the card its conditions show; while they hide it
                    # the answer is `hidden`, and when they hold again the card comes whole.
                    card = wall_api.shown_card(
                        self.cards[cid],
                        lambda entity: _state_text(hass, self.user, entity),
                        self.user.id,
                    )
                    if card is None:
                        self.texts.pop(cid, None)
                        if self.store.hide(cid):
                            self.wake.set()
                        return
                    card, infos = _rendered(hass, self.user, card)
                    if infos:
                        self.texts[cid] = (infos, time.monotonic())
                    else:
                        self.texts.pop(cid, None)
                    card = await self._with_changes(hass, card)
                    for entity in wall_api.printer_entities(_with_printers(hass, self.user, card)):
                        self.by_entity.setdefault(entity, set()).add(cid)
                    # A settings theme's screen is drawn in that theme, not the panel's.
                    theme, card = wall_api.theme_of(card)
                    look = self.look if theme is None else theme + self.look[2:]
                    if wall_api.is_rich(cid):
                        look = wall_api.rich_look(look)
                    if self.look[3] is not None:
                        card = wall_api.panel_card(card, self.look[3], self.look[4])
                    history = await self._history(hass, cid, card)
                    card = wall_api.without_bare_graphs(card, history)
                    is_sized, (sha, exact, values) = await _resolve_sized(
                        hass, self.user, server, card, look, history
                    )
                    (self.unsized.discard if is_sized else self.unsized.add)(cid)
                except wall_api.WallError as failure:
                    if failure.status == 404 and wall_api.screen_size(cid) > 1:
                        unstacked.append(cid)  # Packed again once every resolve is done.
                        return
                    if failure.status == 404 and wall_api.screen_size(cid) == 1:
                        # A card with no design: a screen saying so is a page with nothing on it.
                        view, first, _ = wall_api.screen_range(cid)
                        undrawn.extend(c for _, c in wall_api.screen_cards(self.layout, view, first, first))
                        return
                    if self.store.fail(cid, failure.message):
                        self.wake.set()
                    if failure.status == 502:
                        self.retry.add(cid)  # Again on the next poll, not in a loop in this one.
                    return
                if wall_api.reads_shared(values):
                    self.shared_readers.add(cid)
                else:
                    self.shared_readers.discard(cid)
                values.update(
                    wall_api.picture_values(
                        self.url_path, cid, card, _pictures(hass, self.user, card)
                    )
                )
                if self.store.update(cid, sha, wall_api.blob_url(sha), exact, values):
                    # Wakes polls that saw this card dirty but left the resolve to this one.
                    self.wake.set()

        await asyncio.gather(*(one(cid) for cid in todo))
        if unstacked or undrawn:
            self.skip.update(dict.fromkeys(undrawn, time.monotonic()))
            for sid in unstacked:
                await self._set_apart(hass, server, sid)
            # Each pass sets more cards apart or skips them, so this ends.
            await self.refresh(hass, server, self._pack())

    async def _set_apart(self, hass, server, sid):
        """Screen [sid]'s stack has no design: set apart its cards that don't draw in a stack, or,
        when each does on its own, all of them."""
        view, first, last = wall_api.screen_range(sid)
        left_out = wall_api.screen_left_out(sid)
        members = wall_api.screen_cards(self.layout, view, first, last, left_out)
        alone = [cid for index, cid in members if not await self._stacks(hass, server, sid, index, cid)]
        self.apart.update(alone or [cid for _, cid in members])

    async def _stacks(self, hass, server, sid, index, cid):
        """Whether card [cid], the view's [index], draws inside a stack: in the place it has on screen [sid], with
        nothing in the others, or in a stack of its own, it has a design. A heading or a text does, beside a card
        with entities."""
        placed = wall_api.in_its_place(self.config, sid, index)
        key = (cid, None if placed is None else json.dumps(placed, sort_keys=True, default=str))
        if key in self.stackable:
            return self.stackable[key]
        card = self.cards[cid]
        if cid in self.hidden:
            return True  # Asked again once it shows.
        result = True
        if card.get("type") not in ("heading", "markdown"):
            shown = wall_api.shown_card(
                placed or card, lambda entity: _state_text(hass, self.user, entity), self.user.id
            )
            if shown is not None:
                stack = wall_api.panel_card(shown, self.look[3], self.look[4])
                if placed is None:
                    stack = {"type": "vertical-stack", "cards": [stack]}
                look = wall_api.rich_look(self.look) if wall_api.is_rich(sid) else self.look
                try:
                    await _resolve_sized(hass, self.user, server, stack, look)
                except wall_api.WallError as failure:
                    if failure.status != 404:
                        return True  # Not known yet: try it in its run.
                    result = False
        self.stackable[key] = result
        return result


class Wall:
    """The hubs, and the listeners that keep them current."""

    def __init__(self, hass):
        self.hass = hass
        self.hubs = {}
        self.pending = wall_pending.PendingSetPoints(lambda entity: hass.states.get(entity), self._entity_changed)
        self.blobs = {}
        self.fonts = {}
        self.font_manifest = (None, 0, None)
        self.pictures = {}
        # The account link and its designs when they were last read, and when to ask again.
        self.account_entries = (None, [])
        self.account_retry = 0
        # (Own design, the look it was drawn in) → (its entries' shas, wall_api.own_shape). By the whole look:
        # another text size, or a light panel's version of a design, may be taller.
        self.own_shapes = {}
        hass.bus.async_listen(EVENT_STATE_CHANGED, self._state_changed)
        hass.bus.async_listen(LOVELACE_UPDATED, self._lovelace_updated)
        for registry in REGISTRIES_UPDATED:
            hass.bus.async_listen(registry, self._devices_changed)

    @callback
    def _state_changed(self, event):
        entity = event.data.get("entity_id")
        self.pending.reported(entity)
        self._entity_changed(entity)

    @callback
    def _entity_changed(self, entity):
        for hub in self.hubs.values():
            hub.entity_changed(entity)

    @callback
    def _devices_changed(self, _event):
        for hub in self.hubs.values():
            hub.devices_changed()

    @callback
    def _lovelace_updated(self, event):
        url_path = event.data.get("url_path") or None
        for key, hub in list(self.hubs.items()):
            # A panel's own may have views of any dashboard.
            if hub.url_path == url_path or wall_pages.panel_of(hub.url_path):
                del self.hubs[key]
                hub.wake.set()  # Its polls answer `reset`.

    def hub(self, user, url_path, look, config, variant=None):
        """[variant]: what else the hub was made from (the settings' home, the design server), so
        panels that differ only in it keep hubs of their own."""
        now = time.monotonic()
        for key in [k for k, h in self.hubs.items() if now - h.used > IDLE]:
            del self.hubs[key]
        # Another account has other designs under the same names, or none.
        key = (url_path, user.id, look, variant, _linked_account(self.hass))
        hub = self.hubs.get(key)
        used = wall_api.placed_designs(config.get("views")) if self.own_shapes else ()
        known = {**_own_shapes(self.hass, wall_api.rich_look(look)), **_own_shapes(self.hass, look)}
        shapes = {d: shape for d, shape in known.items() if d in used}
        # An own design's size is known once it was drawn: the views are packed again with it.
        if hub is None or hub.etag != wall_api.config_etag(config) or hub.shapes != shapes:
            if hub is not None:
                hub.wake.set()
            hub = self.hubs[key] = Hub(
                key, user, url_path, look, config, shapes, lambda entity: _facts(self.hass, entity)
            )
        hub.used = now
        return hub

    def is_unsized(self, user, url_path, cid):
        """Whether the cards of screen [cid] were drawn without their sizes."""
        return any(
            cid in hub.unsized and hub.url_path == url_path and hub.user.id == user.id
            for hub in self.hubs.values()
        )

    def drawn_config(self, user, url_path, config, at):
        """[config] with the sizes its own designs have on the screen that is touched [at], which is
        only known by its width and font scale: from the hub that draws it."""
        touched = at and (round(at[2]), round(at[3], 2))
        for hub in self.hubs.values():
            player = hub.look[3]
            if not hub.shapes or hub.url_path != url_path or hub.user.id != user.id:
                continue
            if (player[2], round(player[1], 2)) == touched:
                return _shaped(config, hub.shapes, hub.look)
        return config


def _wall(hass):
    state = hass.data.setdefault(DOMAIN, {})
    if "wall" not in state:
        state["wall"] = Wall(hass)
    return state["wall"]


def page_of(hass, panel):
    """Which page of its view [panel] has on its screen, as `{"page": 1, "pages": 5}`: those it turns
    through. Empty when that isn't known, as before it has asked for them."""
    dashboard, view, screen = (panel.place.get(key) for key in ("dashboard", "view", "screen"))
    # Its own hub: another panel's has other pages by the same ids, when that one's screen differs.
    hub = _wall(hass).hubs.get(panel.hubs.get(dashboard))
    if hub is None or screen not in hub.screens.get(view, ()):
        return {}
    pages = [sid for sid in hub.screens[view] if sid == screen or not hub.store.is_hidden(sid)]
    return {"page": pages.index(screen) + 1, "pages": len(pages)}


def _chosen_dashboard(hass):
    entries = hass.config_entries.async_entries(DOMAIN)
    return entries[0].options.get(CONF_DASHBOARD, "") if entries else ""


class WallDashboardsView(HomeAssistantView):
    """`GET /dashboards`: the dashboards this user may see and a wall can show, the chosen wall one
    first. For a panel that says which it is (`panel=`), one of the views chosen for it comes before. One without saved cards (Overview, generated by Home Assistant until someone takes
    control of it) is left out: every layout request for it would be refused."""

    url = wall_api.API + "/dashboards"
    name = "api:terrazzo:wall:dashboards"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request):
        user = request["hass_user"]
        dashboards = await _wall_dashboards(self.hass, user)
        panel = wall_panels.panels_of(self.hass).panels.of(request.query.get("panel", ""), user.id)
        if panel is not None and panel.is_composed:
            path = wall_pages.panel_path(panel.id)
            own = {
                "url_path": path,
                "title": panel.name,
                "icon": None,
                "mode": "storage",
                "default": True,
                "layout": f"{wall_api.API}/dashboards/{path}",
            }
            dashboards = [own, *({**dashboard, "default": False} for dashboard in dashboards)]
        if panel is not None:
            path = wall_panel_settings.path(panel.id)
            settings = {
                "url_path": path,
                "title": wall_panel_settings.TITLE,
                "icon": wall_panel_settings.ICON,
                "mode": "storage",
                "default": False,
                "layout": f"{wall_api.API}/dashboards/{path}",
            }
            dashboards = [*dashboards, settings]
        return _json({"dashboards": dashboards})


class WallLayoutView(HomeAssistantView):
    """`GET /dashboards/{url_path}`: one dashboard as a primitive grid. `ETag` is the config's."""

    url = wall_api.API + "/dashboards/{url_path}"
    name = "api:terrazzo:wall:layout"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request, url_path):
        try:
            _, config = await _dashboard(self.hass, request["hass_user"], url_path, request.query)
            layout = wall_api.layout(config, url_path)
        except wall_api.WallError as failure:
            return _error(failure)
        etag = f'"{layout["etag"]}"'
        if request.headers.get("If-None-Match") == etag:
            return web.Response(status=304, headers={"ETag": etag})
        response = _json(layout)
        response.headers["ETag"] = etag
        return response


class WallCardView(HomeAssistantView):
    """`GET /cards/{url_path}/{card_id}`: one card's design, values and tap, resolved now."""

    url = wall_api.API + "/cards/{url_path}/{card_id}"
    name = "api:terrazzo:wall:card"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request, url_path, card_id):
        try:
            _, config = await _dashboard(self.hass, request["hass_user"], url_path, request.query)
            card = _shown(self.hass, request["hass_user"], wall_api.find_card(config, card_id))
            printer = wall_api.printer_entities(_with_printers(self.hass, request["hass_user"], card))
            server = await _design_server(self.hass, request)
            look = _look(request)
            # A settings theme's preview is drawn in that theme, as /values draws it.
            theme, card = wall_api.theme_of(_rendered(self.hass, request["hass_user"], card)[0])
            drawn = wall_api.panel_card(card, look[3], look[4]) if look[3] is not None else card
            if theme is not None:
                look = theme + look[2:]
            _, (sha, exact, values) = await _resolve_sized(
                self.hass,
                request["hass_user"],
                server,
                # No history is read here.
                wall_api.without_bare_graphs(drawn, None),
                wall_api.rich_look(look) if wall_api.is_rich(card_id) else look,
            )
        except wall_api.WallError as failure:
            return _error(failure)
        values.update(
            wall_api.picture_values(
                url_path, card_id, card, _pictures(self.hass, request["hass_user"], card)
            )
        )
        payload = {
            **wall_api.wrapper_meta(card),
            "id": card_id,
            "type": card.get("type"),
            "entities": [*wall_api.entity_ids(card), *(e for e in printer if self.hass.states.get(e))],
            "design": sha,
            "rc": wall_api.blob_url(sha),
            "exact": exact,
            "values": values,
            "tap": wall_api.shown_action(wall_api.resolve_tap(card), request["hass_user"].id),
        }
        return _json(payload)


class WallValuesView(HomeAssistantView):
    """`GET /values/{url_path}?cards=&since=&wait=`: a long poll. Answers at once with what changed
    after cursor `since` (everything, without one), or waits up to `wait` seconds for a change. A panel
    that says which it is (`panel=`, `panel_since=`) also hears here what it is to do
    (wall_panels.py)."""

    url = wall_api.API + "/values/{url_path}"
    name = "api:terrazzo:wall:values"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request, url_path):
        with wall_panels.polling(self.hass, request) as panel:
            return await self._get(request, url_path, panel)

    async def _get(self, request, url_path, panel):
        try:
            key, config = await _dashboard(self.hass, request["hass_user"], url_path, request.query)
            server = await _design_server(self.hass, request)
            # Another design server has other designs, and draws other cards: a hub of its own.
            home = request.query.get("home") if key == wall_api.SETTINGS_DASHBOARD else None
            variant = (home, server.url)
            hub = _wall(self.hass).hub(request["hass_user"], key, _look(request), config, variant)
        except wall_api.WallError as failure:
            return _error(failure)
        panel.wakes(hub.wake)
        panel.plays(hub.url_path or wall_api.DEFAULT_DASHBOARD, hub.key)
        # `screens=<view>`: that view's screens (a player with a screen size), whose list can change
        # as screens without a design are split; else the cards asked for.
        screens_of = request.query.get("screens")
        view = int(screens_of) if screens_of and screens_of.isdigit() else None

        def repacked():
            """Whether the view's list of screens is news to this device."""
            return view is not None and hub.store.screens_since(view, since) is not None

        def wanted_ids():
            if view is not None:
                return list(hub.screens.get(view, []))
            return wall_api.parse_card_ids(request.query.get("cards", ""), hub.cards)

        cursor = request.query.get("since", "")
        since = hub.store.since(cursor)
        # A cursor from before a restart or a dashboard edit: everything again, and a hint to
        # refetch the layout when `etag` moved.
        reset = bool(cursor) and not hub.store.is_current(cursor)
        wait = wall_api.clamp_wait(request.query.get("wait"))

        hub.dirty |= hub.retry
        hub.retry.clear()
        hub.age_texts()
        hub.arrange(self.hass)
        await hub.try_skipped(self.hass, server)
        await hub.refresh(self.hass, server, wanted_ids())
        card_ids = wanted_ids()
        changes = hub.store.changes(card_ids, since)
        deadline = time.monotonic() + wait
        while not changes and not repacked() and not reset and not panel.has_news() and (left := deadline - time.monotonic()) > 0:
            hub.wake.clear()
            if hub.dirty & set(card_ids):
                left = 0  # Changed while we resolved: don't wait for the next one.
            if left:
                try:
                    await asyncio.wait_for(hub.wake.wait(), left)
                except TimeoutError:
                    break
            if _wall(self.hass).hubs.get(hub.key) is not hub:
                reset = True  # The dashboard changed: the device fetches its layout again.
                break
            await asyncio.sleep(SETTLE)
            try:
                # Asked again: ha.coo.ee may have been turned off, or an add-on started, meanwhile.
                moved = server.url != (server := await _design_server(self.hass, request)).url
            except wall_api.WallError as failure:
                return _error(failure)
            if moved:
                reset = True  # The next poll gets that server's hub, whole.
                break
            hub.arrange(self.hass)
            await hub.try_skipped(self.hass, server)
            await hub.refresh(self.hass, server, wanted_ids())
            card_ids = wanted_ids()
            changes = hub.store.changes(card_ids, since)
        hub.used = time.monotonic()
        # Read with the cursor, with no await between: whatever another poll's resolve stored while
        # this one waited is in this answer, never behind the cursor it returns.
        card_ids = wanted_ids()
        changes = hub.store.changes(card_ids, since)
        answer = {
            "cursor": hub.store.cursor(),
            "etag": hub.etag,
            "reset": reset,
            "cards": {} if reset and not changes else changes,
        }
        answer.update(panel.answer())
        if view is not None:
            screens = hub.store.screens_since(view, 0 if reset else since)
            if screens is not None:
                answer["screens"] = screens
                answer["left_out"] = wall_api.left_out(hub.layout, view, hub.skip)
                panel.packed()
        return _json(answer)


class WallBlobView(HomeAssistantView):
    """`GET /blobs/{sha}.rc`: a design's RemoteCompose bytes. Content-addressed, so immutable."""

    url = wall_api.API + "/blobs/{sha}.rc"
    name = "api:terrazzo:wall:blob"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request, sha):
        if not wall_api.SHA256.match(sha):
            return _json({"message": "Not a design"}, status=404)
        headers = {
            "Cache-Control": "private, max-age=31536000, immutable",
            "ETag": f'"{sha}"',
            "Content-Type": "application/octet-stream",
        }
        if request.headers.get("If-None-Match") == f'"{sha}"':
            return web.Response(status=304, headers=headers)
        wall = _wall(self.hass)
        body = wall.blobs.get(sha)
        if body is None:
            try:
                server = await _design_server(self.hass, request)
                async with async_get_clientsession(self.hass).get(
                    f"{server.url}/designs/v1/blobs/{sha}.rc",
                    headers=server.headers,
                    timeout=RESOLVE_TIMEOUT,
                ) as response:
                    if response.status != 200:
                        return _json({"message": "No such design"}, status=404)
                    body = await response.read()
            except wall_api.WallError as failure:
                return _error(failure)
            except (ClientError, TimeoutError):
                return _json({"message": "The design server didn't answer"}, status=502)
            wall.blobs[sha] = body
            while len(wall.blobs) > BLOB_CACHE:
                wall.blobs.pop(next(iter(wall.blobs)))
        return web.Response(body=body, headers=headers)


class WallActionView(HomeAssistantView):
    """`POST /actions/{url_path}/{card_id}` with `{"action": <the ha host action's string>}` (or
    nothing, for the card itself): runs the card's own action as this user. A device
    that asks before a tap posts `"ask": true` first: an action with a `confirmation` for this user
    then answers with the question instead of running."""

    url = wall_api.API + "/actions/{url_path}/{card_id}"
    name = "api:terrazzo:wall:action"

    def __init__(self, hass):
        self.hass = hass

    async def post(self, request, url_path, card_id):
        user = request["hass_user"]
        try:
            _, config = await _dashboard(self.hass, user, url_path, request.query)
            card = _shown(self.hass, user, wall_api.find_card(config, card_id))
            card = _with_printers(self.hass, user, card)
        except wall_api.WallError as failure:
            return _error(failure)
        value = None
        ask = False
        if request.body_exists:
            try:
                body = await request.json()
            except ValueError:
                return _json({"message": "Not JSON"}, status=400)
            if isinstance(body, dict):
                value = body.get("action")
                ask = body.get("ask") is True
        states = _readable(self.hass, user, card)
        unit = self.hass.config.units.temperature_unit
        resolved = wall_api.resolve_tap(card, value, states, unit)
        action = wall_api.shown_action(resolved, user.id)
        call = wall_api.service_call(resolved)
        if call is not None and ask and "confirmation" in action:
            # The device puts the question, and posts the tap again without `ask` on a yes.
            return _json({"ran": None, "action": action})
        if call is None:
            # More-info, navigate and url are the device's: it gets what the card's config says.
            entity = action.get("entity_id") if action["kind"] == "MoreInfo" else None
            if entity and _has_details(self.hass, user, entity):
                action = {**action, "dashboard": wall_api.details_path(entity)}
            if action["kind"] == "Navigate" and wall_pages.panel_of(url_path):
                # To the panel's own copy of that view, which has the hidden cards left out.
                if view := wall_pages.moved(action["path"], config["views"]):
                    action = {**action, "path": f"/{url_path}/{view}"}
            return _json({"ran": None, "action": action})
        domain, service, data = call

        async def run():
            await self.hass.services.async_call(
                domain, service, data, blocking=True, context=Context(user_id=user.id)
            )

        try:
            if (asked := wall_pending.set_point(call)) is not None:
                # A thermostat's own service can take seconds: the card shows the new target now.
                key, target = asked
                if not user.permissions.check_entity(key[0], POLICY_CONTROL):
                    return _json({"message": f"Not allowed: {domain}.{service}"}, status=403)
                if not self.hass.services.has_service(domain, service):
                    return _json({"message": f"No service {domain}.{service}"}, status=400)
                _wall(self.hass).pending.ask(key, target, run)
            else:
                await run()
        except Unauthorized:
            return _json({"message": f"Not allowed: {domain}.{service}"}, status=403)
        except ServiceNotFound:
            return _json({"message": f"No service {domain}.{service}"}, status=400)
        except (HomeAssistantError, ValueError, vol.Invalid) as failure:
            return _json({"message": f"{domain}.{service} failed: {failure}"}, status=400)
        return _json({"ran": f"{domain}.{service}", "action": action})


class WallDetailsView(HomeAssistantView):
    """`POST /details/{url_path}/{card_id}` with `{"action", "x", "y", "width", "font_scale"}`, the action as
    `/actions` takes it and where on the card's document the finger is: the dashboard with the
    details of what it is held on, and nothing runs. `null` when that is no entity."""

    url = wall_api.API + "/details/{url_path}/{card_id}"
    name = "api:terrazzo:wall:details"

    def __init__(self, hass):
        self.hass = hass

    async def post(self, request, url_path, card_id):
        user = request["hass_user"]
        try:
            key, config = await _dashboard(self.hass, user, url_path, request.query)
        except wall_api.WallError as failure:
            return _error(failure)
        value = at = None
        if request.body_exists:
            try:
                body = await request.json()
            except ValueError:
                return _json({"message": "Not JSON"}, status=400)
            if isinstance(body, dict):
                value, at = body.get("action"), wall_api.touched_at(body)
        try:
            card = wall_api.find_card(_wall(self.hass).drawn_config(user, key, config, at), card_id)
            at = wall_api.touched_on(card_id, at)
            if _wall(self.hass).is_unsized(user, key, card_id):
                card = wall_api.without_sizes(card)
            card = _shown(self.hass, user, card)
        except wall_api.WallError as failure:
            return _error(failure)
        entity = wall_api.touched_entity(_rendered(self.hass, user, card)[0], value, at)
        if entity is None or not _has_details(self.hass, user, entity):
            return _json({"dashboard": None})
        return _json({"dashboard": wall_api.details_path(entity)})


class WallFontsView(HomeAssistantView):
    """`GET /fonts/fonts.json`: the faces designs name, each with a sha256 `url` to fetch it at."""

    url = wall_api.API + "/fonts/fonts.json"
    name = "api:terrazzo:wall:fonts"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request):
        try:
            manifest = await _font_manifest(self.hass, await _design_server(self.hass, request))
        except wall_api.WallError as failure:
            return _error(failure)
        response = _json(wall_api.font_manifest(manifest))
        response.headers["Cache-Control"] = "private, max-age=3600"
        return response


class WallFontView(HomeAssistantView):
    """`GET /fonts/{sha}.{ext}`: one face's bytes, checked against its sha256. Immutable."""

    url = wall_api.API + "/fonts/{file}"
    name = "api:terrazzo:wall:font"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request, file):
        match = wall_api.FONT_FILE.match(file)
        if not match:
            return _json({"message": "Not a font"}, status=404)
        sha = match.group(1)
        headers = {"Cache-Control": "private, max-age=31536000, immutable", "ETag": f'"{sha}"'}
        if request.headers.get("If-None-Match") == f'"{sha}"':
            return web.Response(status=304, headers=headers)
        wall = _wall(self.hass)
        body = wall.fonts.get(sha)
        if body is None:
            try:
                server = await _design_server(self.hass, request)
                manifest = await _font_manifest(self.hass, server)
                name = wall_api.font_file(manifest, sha)
                if name is None:
                    return _json({"message": "No such font"}, status=404)
                body = await _fetch_design_server(self.hass, server, f"/designs/v1/fonts/{name}")
            except wall_api.WallError as failure:
                return _error(failure)
            if hashlib.sha256(body).hexdigest() != sha:
                return _json({"message": "The design server's font doesn't match its hash"}, status=502)
            wall.fonts[sha] = body
        content_type = {"ttf": "font/ttf", "otf": "font/otf", "woff": "font/woff", "woff2": "font/woff2"}
        return web.Response(body=body, headers={**headers, "Content-Type": content_type[match.group(2)]})


class WallGlyphsView(HomeAssistantView):
    """`GET /glyphs?family=&size=&chars=&bits=…`: a face's glyphs as a glyph pack, from the design
    server's glyph route (`/designs/v1/fonts/glyphs`), for a panel drawing text its own fonts
    lack: another size, or an emoji (`family=emoji&bits=32`, colour). The query passes as it
    is; so do the answer's status, type and ETag (404: the add-on has no glyph route yet)."""

    url = wall_api.API + "/glyphs"
    name = "api:terrazzo:wall:glyphs"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request):
        if not request.query_string or len(request.query_string) > GLYPH_QUERY_MAX:
            return _json({"message": "family, size and chars are required"}, status=400)
        try:
            server = await _design_server(self.hass, request)
        except wall_api.WallError as failure:
            return _error(failure)
        headers = dict(server.headers)
        if etag := request.headers.get("If-None-Match"):
            headers["If-None-Match"] = etag
        try:
            async with async_get_clientsession(self.hass).get(
                f"{server.url}/designs/v1/fonts/glyphs?{request.query_string}",
                headers=headers,
                timeout=RESOLVE_TIMEOUT,
            ) as response:
                body = await response.read()
                out = {"Cache-Control": "private, max-age=86400"}
                for header in ("Content-Type", "ETag", "X-Glyphs"):
                    if value := response.headers.get(header):
                        out[header] = value
                if response.status in (200, 304, 400, 404):
                    return web.Response(status=response.status, body=body or None, headers=out)
                return _json({"message": f"The design server answered {response.status}."}, status=502)
        except (ClientError, TimeoutError):
            return _json({"message": "The design server didn't answer"}, status=502)


async def _fetch_design_server(hass, server, path):
    """The design [server]'s bytes at [path]. Raises WallError."""
    try:
        async with async_get_clientsession(hass).get(
            f"{server.url}{path}",
            headers=server.headers,
            timeout=RESOLVE_TIMEOUT,
        ) as response:
            if response.status == 404:
                raise wall_api.WallError(404, "Not on the design server")
            if response.status != 200:
                raise wall_api.WallError(502, f"The design server answered {response.status}.")
            return await response.read()
    except (ClientError, TimeoutError) as failure:
        raise wall_api.WallError(502, f"The design server didn't answer: {failure}") from None


async def _font_manifest(hass, server):
    """The design [server]'s `fonts.json`, kept for FONTS_FOR seconds."""
    wall = _wall(hass)
    manifest, at, url = wall.font_manifest
    if manifest is not None and url == server.url and time.monotonic() - at < FONTS_FOR:
        return manifest
    body = await _fetch_design_server(hass, server, "/designs/v1/fonts/fonts.json")
    try:
        manifest = json.loads(body)
    except ValueError:
        raise wall_api.WallError(502, "The design server's font manifest isn't JSON") from None
    wall.font_manifest = (manifest, time.monotonic(), server.url)
    return manifest


class WallPictureView(HomeAssistantView):
    """`GET /pictures/{url_path}/{card_id}/{slot}?w=&h=&fit=&format=`: the picture a card's slot
    shows (its entity's `entity_picture`), scaled into a `w`×`h` box for the device."""

    url = wall_api.API + "/pictures/{url_path}/{card_id}/{slot}"
    name = "api:terrazzo:wall:picture"

    def __init__(self, hass):
        self.hass = hass

    async def get(self, request, url_path, card_id, slot):
        user = request["hass_user"]
        try:
            w, h, fit, fmt = wall_api.picture_query(request.query)
            _, config = await _dashboard(self.hass, user, url_path, request.query)
            card = _shown(self.hass, user, wall_api.find_card(config, card_id))
            entity = wall_api.picture_entity(card, slot)
            if entity is None:
                raise wall_api.WallError(404, f"No slot {slot} on {card_id}")
            picture = _pictures(self.hass, user, card).get(entity)
            source = wall_api.picture_source(picture)
            if source is None:
                raise wall_api.WallError(404, f"{entity} has no picture")
            # By entity, not by its picture's URL: a camera's URL moves with its rotating token.
            key = (wall_api.camera_pictures(card).get(entity, entity), w, h, fit, fmt)
            wall = _wall(self.hass)
            cached = wall.pictures.get(key)
            fresh = request.query.get("fresh") == "1"
            if cached is None or fresh or time.monotonic() - cached[3] >= PICTURE_FRESH_FOR:
                body, content_type = await _picture(self.hass, request, source)
            else:
                body = None
        except wall_api.WallError as failure:
            return _error(failure)
        if body is not None:
            digest = hashlib.sha256(body).digest()
            if cached is None or cached[0] != digest:
                try:
                    out, out_type = await self.hass.async_add_executor_job(
                        _scale, body, content_type, w, h, fit, fmt
                    )
                except ValueError as failure:
                    return _json({"message": f"Not a picture: {failure}"}, status=502)
            else:
                out, out_type = cached[1], cached[2]
            wall.pictures.pop(key, None)  # Last in, so the oldest is dropped first.
            cached = wall.pictures[key] = (digest, out, out_type, time.monotonic())
            while len(wall.pictures) > PICTURE_CACHE:
                wall.pictures.pop(next(iter(wall.pictures)))
        _, out, out_type, _ = cached
        etag = '"' + hashlib.sha256(out).hexdigest()[:32] + '"'
        # A camera's still changes behind the same URL: good for as long as it's served from cache.
        cache = f"private, max-age={PICTURE_FRESH_FOR}"
        headers = {"ETag": etag, "Cache-Control": cache}
        if request.headers.get("If-None-Match") == etag:
            return web.Response(status=304, headers=headers)
        return web.Response(body=out, headers={**headers, "Content-Type": out_type})


async def _picture(hass, request, source):
    """(bytes, content type) of a picture: one Home Assistant serves itself is asked for on its
    own address with the device's token; an http(s) one is fetched as it is, with no token."""
    kind, where = source
    headers = {}
    if kind == "local":
        api = hass.config.api
        if api is None:
            raise wall_api.WallError(503, "Home Assistant's HTTP server isn't up")
        scheme = "https" if api.use_ssl else "http"
        where = f"{scheme}://127.0.0.1:{api.port}{where}"
        if auth := request.headers.get("Authorization"):
            headers["Authorization"] = auth
    try:
        async with async_get_clientsession(hass, verify_ssl=kind != "local").get(
            where, headers=headers, timeout=RESOLVE_TIMEOUT, allow_redirects=kind == "remote"
        ) as response:
            if response.status != 200:
                raise wall_api.WallError(502, f"The picture answered {response.status}.")
            if response.content_length and response.content_length > MAX_PICTURE_BYTES:
                raise wall_api.WallError(502, "The picture is too large.")
            body = await wall_api.read_bounded(response.content, MAX_PICTURE_BYTES)
            return body, response.content_type
    except (ClientError, TimeoutError) as failure:
        raise wall_api.WallError(502, f"The picture didn't load: {failure}") from None


def _scale(body, content_type, w, h, fit, fmt):
    """[body] scaled into a [w]×[h] box ([fit]) as [fmt]: (bytes, content type). As it came when
    nothing is asked of it. Runs in the executor. Raises ValueError for what isn't a picture."""
    if w is None and h is None and fmt is None:
        return body, content_type or "application/octet-stream"
    from PIL import Image, ImageOps, UnidentifiedImageError

    try:
        with Image.open(io.BytesIO(body)) as source:
            source.seek(0)  # An animated picture's first frame.
            # A copy: the source is closed when this block ends.
            picture = ImageOps.exif_transpose(source).copy()
    except (UnidentifiedImageError, OSError) as failure:
        raise ValueError(str(failure)) from None
    scaled_w, scaled_h, crop = wall_api.picture_box(picture.width, picture.height, w, h, fit)
    if (scaled_w, scaled_h) != picture.size:
        picture = picture.resize((scaled_w, scaled_h), Image.Resampling.LANCZOS)
    if crop is not None:
        picture = picture.crop(crop)
    fmt = fmt or "jpeg"
    out = io.BytesIO()
    if fmt == "jpeg":
        if picture.mode in ("RGBA", "LA", "P"):
            rgba = picture.convert("RGBA")
            flat = Image.new("RGB", rgba.size, (0, 0, 0))
            flat.paste(rgba, mask=rgba.getchannel("A"))
            picture = flat
        elif picture.mode != "RGB":
            picture = picture.convert("RGB")
        picture.save(out, "JPEG", quality=80, optimize=True)
    else:
        picture.save(out, "PNG", optimize=True)
    return out.getvalue(), wall_api.PICTURE_FORMATS[fmt]


@callback
def async_register(hass):
    for view in (
        WallDashboardsView,
        WallLayoutView,
        WallCardView,
        WallValuesView,
        WallBlobView,
        WallActionView,
        WallDetailsView,
        WallFontsView,
        WallFontView,
        WallGlyphsView,
        WallPictureView,
    ):
        hass.http.register_view(view(hass))
