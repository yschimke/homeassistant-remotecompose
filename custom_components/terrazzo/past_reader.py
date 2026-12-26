"""Reads this home's past and its automations for `home_past.py`'s tools: the recorder's states, the
logbook for what caused a change, and the automations as the editor has them."""
import logging
from datetime import datetime, timedelta

from homeassistant.helpers import area_registry as ar, device_registry as dr, entity_registry as er
from homeassistant.util import dt as dt_util

from . import home_past

_LOGGER = logging.getLogger(__name__)


def _when(at):
    """[at], a datetime or an ISO time, in the home's own time zone, to the second."""
    at = at if isinstance(at, datetime) else dt_util.parse_datetime(str(at))
    return dt_util.as_local(at).isoformat(timespec="seconds") if at is not None else None


async def async_history(hass, user, entity, hours, can_read):
    """`get_history` for [entity], a state the [user] may read."""
    end = dt_util.utcnow()
    start = end - timedelta(hours=hours)
    unit = entity.attributes.get("unit_of_measurement")
    about = {
        "entity_id": entity.entity_id,
        "name": entity.attributes.get("friendly_name") or entity.entity_id,
        "state": entity.state,
        "hours": hours,
    }
    if "recorder" not in hass.config.components:
        return {**about, "error": "This Home Assistant doesn't record history"}
    from homeassistant.components.recorder import get_instance
    from homeassistant.components.recorder.history import get_significant_states

    recorder = get_instance(hass)

    def read():
        return get_significant_states(
            hass, start, end, entity_ids=[entity.entity_id], significant_changes_only=False, no_attributes=True
        )

    try:
        found = await recorder.async_add_executor_job(read)
    except Exception:  # noqa: BLE001 - the recorder's own database errors.
        _LOGGER.warning("Couldn't read history for the agent", exc_info=True)
        return {**about, "error": "Home Assistant couldn't read its history"}
    rows = [(state.last_changed, state.state) for state in found.get(entity.entity_id, [])]
    if not rows:
        return {**about, "changes": [], "note": "Nothing was recorded for it in that time."}
    if home_past.is_numeric(rows, unit):
        return {**about, **home_past.course(rows, unit, _when, start)}
    logged = await _logbook(hass, recorder, entity.entity_id, start, end)
    if logged:
        return {**about, **home_past.changes(logged, _when, can_read, user.id)}
    return {**about, **home_past.plain_changes(rows, _when, start)}


async def _logbook(hass, recorder, entity_id, start, end):
    """The logbook's rows for [entity_id], oldest first; empty without a logbook. It isn't an API
    Home Assistant promises, so a change there costs the causes and not the history."""
    if "logbook" not in hass.config.components:
        return []
    try:
        from homeassistant.components.logbook.helpers import async_determine_event_types
        from homeassistant.components.logbook.processor import EventProcessor

        processor = EventProcessor(hass, async_determine_event_types(hass, [entity_id], None), [entity_id])
        rows = await recorder.async_add_executor_job(processor.get_events, start, end)
    except Exception:  # noqa: BLE001 - see above.
        _LOGGER.debug("Couldn't read the logbook for the agent", exc_info=True)
        return []
    return [row for row in rows if row.get("entity_id") == entity_id]


def _automations_of(hass, automation, entity_id):
    """The automations that name [entity_id], or its device, room, floor or a label on any of them."""
    found = set(automation.automations_with_entity(hass, entity_id))
    entry = er.async_get(hass).async_get(entity_id)
    if entry is None:
        return found
    device = dr.async_get(hass).async_get(entry.device_id) if entry.device_id else None
    # An entity is in its device's room unless it has one of its own.
    area_id = entry.area_id or (device.area_id if device is not None else None)
    area = ar.async_get(hass).async_get_area(area_id) if area_id else None
    labels = set(entry.labels)
    if device is not None:
        found.update(automation.automations_with_device(hass, device.id))
        labels |= device.labels
    if area is not None:
        found.update(automation.automations_with_area(hass, area.id))
        labels |= area.labels
        if area.floor_id:
            found.update(automation.automations_with_floor(hass, area.floor_id))
    for label in labels:
        found.update(automation.automations_with_label(hass, label))
    return found


def automations(hass, entity_id=None, query=None):
    """`get_automations`, for an administrator."""
    from homeassistant.components import automation

    component = hass.data.get(automation.DATA_COMPONENT)
    entities = {entity.entity_id: entity for entity in component.entities} if component is not None else {}
    wanted = set(entities)
    if entity_id is not None and entity_id.startswith("automation."):
        wanted = {entity_id} & wanted
    elif entity_id is not None:
        wanted = _automations_of(hass, automation, entity_id)
    found = []
    for one in sorted(wanted & set(entities)):
        state = hass.states.get(one)
        ran = state.attributes.get("last_triggered") if state is not None else None
        found.append(
            {
                "entity_id": one,
                "name": (state.attributes.get("friendly_name") if state is not None else None) or one,
                "on": state is not None and state.state == "on",
                "last_ran": _when(ran) if ran else None,
                "config": entities[one].raw_config,
            }
        )
    return home_past.automations([a for a in found if home_past.matches(a, query)])
