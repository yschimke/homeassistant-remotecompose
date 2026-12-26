"""`terrazzo/custom_cards/build`: a design for a custom card Terrazzo has no drawing for, built by the
Card Designs add-on from this home's data (rules: `custom_cards.py`).

It reads as the person who asked, sends the add-on no state or reading, and changes nothing. The
person's approval is their choice of the answer's `design_id` for the card
(`terrazzo/design_selections/set`); until then a dashboard keeps showing what it does today.
"""
import json
import logging
import time

import voluptuous as vol
from homeassistant.auth.permissions.const import POLICY_READ
from homeassistant.components import websocket_api
from homeassistant.core import callback
from homeassistant.helpers import device_registry as dr
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers.json import json_bytes

from . import addon_designs, card_writer_runs, custom_cards, design_server, edits
from .const import DOMAIN
from .edit_sessions import SessionError

_LOGGER = logging.getLogger(__name__)

# How long the add-on's list of adapters is trusted; it changes only when the add-on is updated.
ADAPTERS_FOR = 300


@websocket_api.websocket_command({
    vol.Required("type"): "terrazzo/custom_cards/build",
    vol.Required("card"): dict,
    vol.Optional("dark", default=False): bool,
    vol.Optional("have"): str,
})
@websocket_api.require_admin
@websocket_api.async_response
async def ws_build(hass, connection, msg):
    """The design for `card`, or `available: false` when the add-on is missing, too old, or draws no
    such card. `can_write` says whether `write` could have one made, or another in place of one
    written here (card_writer_runs.py), and `why_not` why it couldn't. An administrator's, as the
    add-on is."""
    try:
        built, reviewed = await _async_build(hass, connection.user, msg["card"], msg["dark"])
    except addon_designs.NoAddon:
        connection.send_result(msg["id"], {"available": False})
        return
    except (addon_designs.Refused, custom_cards.Unreadable, SessionError, TimeoutError) as failure:
        connection.send_error(msg["id"], "build_failed", str(failure) or "Timed out")
        return
    answer = custom_cards.answer(built, msg.get("have")) if built else {"available": False}
    if not reviewed:
        why_not = card_writer_runs.can_write(hass)
        answer |= {"can_write": True} if why_not is None else {"can_write": False, "why_not": why_not}
    connection.send_result(msg["id"], answer)


async def _async_build(hass, user, card, dark):
    """The add-on's answer for [card], or None, and whether its adapter is one that ships with it."""
    state = hass.data[DOMAIN]
    # One that ships with the add-on was reviewed, so it goes before one written here.
    shipped = custom_cards.adapter_for(await _async_adapters(hass, user), card)
    entry = shipped or state["card_adapters"].entry(card)
    if entry is None:
        return None, False
    reviewed = shipped is not None
    commands = custom_cards.commands(entry)
    if commands and entry["integration"] not in hass.config.components:
        return None, reviewed
    answers = {}
    for name, command in commands.items():
        answers[name] = await edits.async_ha_command(hass, user, command)
    entities, devices = home(hass, user)
    # Through Home Assistant's own encoder: an integration's answer may hold dates and the like.
    body = json.loads(json_bytes(custom_cards.request(
        card, answers, entities, devices, dark, entry.get("text")
    )))
    builds = state.setdefault("custom_card_builds", custom_cards.Builds())
    key = custom_cards.digest(entry, body)
    built = builds.get(key)
    if built is None:
        status, text = await design_server.async_as_user(
            hass, user, "POST", custom_cards.BUILD_PATH, body
        )
        if status != 200:
            _LOGGER.warning("The card design add-on refused a %s: %s", card.get("type"), text[:300])
            if not reviewed:
                # Written here for another card of its type, or before the home changed.
                return None, reviewed
            raise addon_designs.Refused(text[:300], status)
        built = json.loads(text)
        builds.put(key, built)
    return built, reviewed


async def _async_adapters(hass, user):
    state = hass.data[DOMAIN]
    found, at = state.get("custom_card_adapters", (None, 0))
    if found is not None and time.monotonic() - at < ADAPTERS_FOR:
        return found
    status, text = await design_server.async_as_user(hass, user, "GET", custom_cards.ADAPTERS_PATH)
    # An add-on older than this answers 404: it draws none.
    found = json.loads(text) if status == 200 else {}
    state["custom_card_adapters"] = (found, time.monotonic())
    return found


@callback
def home(hass, user):
    """The devices and entities [user] may see: what they are, never a state or a reading."""
    registry = er.async_get(hass)
    devices = dr.async_get(hass)
    entities = []
    used = {}
    for state in hass.states.async_all():
        if not user.permissions.check_entity(state.entity_id, POLICY_READ):
            continue
        found = registry.async_get(state.entity_id)
        device = devices.async_get(found.device_id) if found and found.device_id else None
        if device is not None:
            used[device.id] = device
        entities.append({
            "entity_id": state.entity_id,
            "name": (found and (found.name or found.original_name)) or state.name,
            "device_id": device.id if device else None,
            "area_id": (found and found.area_id) or (device.area_id if device else None),
            "device_class": state.attributes.get("device_class"),
            "icon": state.attributes.get("icon"),
            "entity_category": found.entity_category if found else None,
        })
    return entities, [
        {
            "id": device.id,
            "name": device.name_by_user or device.name,
            "model": device.model,
            "area_id": device.area_id,
        }
        for device in used.values()
    ]


@callback
def async_register(hass):
    websocket_api.async_register_command(hass, ws_build)
