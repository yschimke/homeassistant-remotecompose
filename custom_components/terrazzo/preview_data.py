"""Reads what a dashboard shows right now, for `get_preview_data` (rules: `preview_rules.py`).

It only reads: states, registries, the recorder's history and weather forecasts, each entity only if
the user the agent acts for may read it. The snapshot is a copy, so its link can't change or act on
anything, and can't be used to read more.
"""
import json
import logging
from datetime import timedelta

from aiohttp import web
from homeassistant.auth.permissions.const import POLICY_READ
from homeassistant.components.http import HomeAssistantView
from homeassistant.core import Context
from homeassistant.exceptions import HomeAssistantError, ServiceNotFound
from homeassistant.helpers import area_registry as ar
from homeassistant.helpers import device_registry as dr
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers.json import json_bytes
from homeassistant.util import dt as dt_util

from . import preview_rules
from .const import DOMAIN

_LOGGER = logging.getLogger(__name__)

_LINKS = "preview_links"


async def async_snapshot(hass, user, config, extra=()):
    """What [config], and the [extra] entities, show [user] now: (the data `preview --from` reads,
    the ids [config] or [extra] names that aren't there or aren't theirs to read)."""
    now = dt_util.now()
    entities = er.async_get(hass)
    devices = dr.async_get(hass)
    named, device_ids, area_ids = preview_rules.references(config)
    wanted = named | set(extra)
    for entity_id in preview_rules.design_entities(config):
        entry = entities.async_get(entity_id)
        if entry is not None and entry.device_id:
            device_ids.add(entry.device_id)
    for entry in entities.entities.values():
        if entry.device_id in device_ids or _area(entry, devices) in area_ids:
            wanted.add(entry.entity_id)
    readable = {
        entity_id: state
        for entity_id in sorted(wanted)
        if (state := hass.states.get(entity_id)) is not None
        and user.permissions.check_entity(entity_id, POLICY_READ)
    }
    data = {
        "now": now.isoformat(timespec="seconds"),
        "temperature_unit": hass.config.units.temperature_unit,
        "dashboard": config,
        "areas": {area.id: area.name for area in ar.async_get(hass).async_list_areas() if area.id in area_ids},
        "entities": [_entity(state, entities, devices) for state in readable.values()],
        "history": await _history(hass, preview_rules.history_windows(config), readable, now),
        "forecasts": await _forecasts(hass, user, preview_rules.forecast_requests(config), readable),
    }
    # An id found in a template may be no entity at all (`value.split`), so only plain ones count.
    domains = {state.domain for state in hass.states.async_all()}
    missing = [
        entity_id
        for entity_id in sorted(wanted - set(readable))
        if entity_id != "sun.sun" and (entity_id in extra or entity_id.split(".")[0] in domains)
    ]
    # Attributes hold dates, sets and enums: plain JSON from here on, for either way out.
    return json.loads(json_bytes(data)), missing


def _area(entry, devices):
    if entry.area_id or not entry.device_id:
        return entry.area_id
    device = devices.async_get(entry.device_id)
    return device.area_id if device else None


def _entity(state, entities, devices):
    found = {
        "entity_id": state.entity_id,
        "state": state.state,
        "attributes": preview_rules.shown_attributes(state.attributes),
        "has_picture": "entity_picture" in state.attributes,
        "last_changed": state.last_changed.isoformat(),
        "last_updated": state.last_updated.isoformat(),
    }
    entry = entities.async_get(state.entity_id)
    if entry is None:
        return found
    device = devices.async_get(entry.device_id) if entry.device_id else None
    options = entry.options.get(state.domain, {})
    precision = options.get("display_precision")
    return {
        **found,
        "area_id": _area(entry, devices),
        "device": [
            entry.device_id,
            entry.platform,
            device.manufacturer if device else None,
            device.model if device else None,
        ],
        "translation_key": entry.translation_key,
        "precision": precision if precision is not None else options.get("suggested_display_precision"),
    }


async def _history(hass, windows, readable, now):
    """Each graph line's recorded changes, `[time, state]`, over the window its graph shows."""
    by_hours = {}
    for entity_id, hours in windows.items():
        if entity_id in readable:
            by_hours.setdefault(hours, []).append(entity_id)
    if not by_hours or "recorder" not in hass.config.components:
        return {}
    from homeassistant.components.recorder import get_instance
    from homeassistant.components.recorder.history import get_significant_states

    def read(hours, entity_ids):
        return get_significant_states(
            hass,
            dt_util.as_utc(now) - timedelta(hours=hours),
            entity_ids=entity_ids,
            significant_changes_only=False,
            no_attributes=True,
        )

    history = {}
    for hours, entity_ids in by_hours.items():
        try:
            found = await get_instance(hass).async_add_executor_job(read, hours, entity_ids)
        except Exception:  # noqa: BLE001 - the recorder's own database errors; the rest still draws.
            _LOGGER.warning("Couldn't read history for a dashboard preview", exc_info=True)
            continue
        for entity_id, states in found.items():
            history[entity_id] = [[state.last_updated.isoformat(), state.state] for state in states]
    return history


async def _forecasts(hass, user, requests, readable):
    """The forecast lists by entity, then type. `weather.get_forecasts` only answers a question."""
    forecasts = {}
    for kind, entity_ids in requests.items():
        for entity_id in sorted(entity_ids & set(readable)):
            try:
                answer = await hass.services.async_call(
                    "weather",
                    "get_forecasts",
                    {"entity_id": entity_id, "type": kind},
                    blocking=True,
                    return_response=True,
                    context=Context(user_id=user.id),
                )
            except (HomeAssistantError, ServiceNotFound):
                continue  # This one doesn't offer that forecast; its card shows none either.
            found = (answer or {}).get(entity_id) or {}
            if isinstance(found.get("forecast"), list):
                forecasts.setdefault(entity_id, {})[kind] = found["forecast"]
    return forecasts


def link(hass, base_url, data):
    """A link that gives [data] for a few minutes, or None when this instance's URL isn't known."""
    return next(iter(links(hass, base_url, [json_bytes(data)])), None)


def links(hass, base_url, bodies):
    """A link to each of [bodies] (a snapshot's JSON, or a PNG) for a few minutes; none when this
    instance's URL isn't known."""
    if not base_url:
        return []
    held = hass.data.setdefault(DOMAIN, {}).setdefault(_LINKS, preview_rules.Links())
    return [f"{base_url}{preview_rules.PREVIEW_DATA_URL}/{key}" for key in held.add_all(bodies)]


class PreviewDataView(HomeAssistantView):
    """A snapshot by its link. The key in it is the credential, as in Home Assistant's own signed
    paths: an agent draws the picture on a machine that has no sign-in for this home."""

    url = preview_rules.PREVIEW_DATA_URL + "/{key}"
    name = "api:terrazzo:preview-data"
    requires_auth = False

    def __init__(self, hass):
        self._hass = hass

    async def get(self, request, key):
        links = self._hass.data.get(DOMAIN, {}).get(_LINKS)
        body = links.get(key) if links else None
        if body is None:
            return web.json_response({"message": "No such link, or it has expired"}, status=404)
        response = web.Response(body=body, content_type=preview_rules.content_type(body))
        response.headers["Cache-Control"] = "no-store"
        response.headers["Referrer-Policy"] = "no-referrer"
        response.enable_compression()
        return response


def async_register(hass):
    hass.http.register_view(PreviewDataView(hass))
