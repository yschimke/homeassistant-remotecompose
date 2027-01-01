"""The set points a wall panel has asked for and Home Assistant hasn't reported yet: a thermostat's
target temperature, a humidifier's target humidity.

A thermostat behind a cloud service reports a new target seconds after it is asked. Until then its
card would show the old one, so a tap looks ignored, and a second tap would step from the old one
again. The panels' cards are drawn from `shown`, which has the asked-for value, and the next tap steps
on from there. The value goes when Home Assistant reports it, refuses it, or says nothing for
UNCONFIRMED_AFTER.

The app does the same (`PendingSetPoints.kt`), but sends the first press at once. This imports nothing from Home Assistant;
`home-assistant/test/wall_pending_test.py` tests it.
"""
import asyncio
import logging
from types import SimpleNamespace

_LOGGER = logging.getLogger(__name__)

# How long an accepted set point is shown without Home Assistant reporting it (s).
UNCONFIRMED_AFTER = 30
# A set point is sent once nobody has pressed for this long (s), so a row of presses is one call.
SEND_AFTER = 1
# The most a device may round what it was asked for.
MAX_ROUNDING = 0.25
# Each set point service, with the field it sends, which is the attribute that reports it.
SET_POINTS = {
    ("climate", "set_temperature"): "temperature",
    ("humidifier", "set_humidity"): "humidity",
}


def set_point(call):
    """((entity, attribute), value) when [call], (domain, service, data), moves one entity's set point
    and nothing else, else None."""
    domain, service, data = call
    attribute = SET_POINTS.get((domain, service))
    entity = data.get("entity_id")
    if attribute is None or not isinstance(entity, str) or data.keys() != {"entity_id", attribute}:
        return None
    value = _number(data[attribute])
    return None if value is None else ((entity, attribute), data[attribute])


def _number(value):
    return value if isinstance(value, (int, float)) and not isinstance(value, bool) else None


class _Asked:
    """[before]: what was reported when somebody started changing it. [moved]: whether anything else
    was since. [step]: the smallest change asked for on the way."""

    def __init__(self, value, before, step, moved):
        self.value, self.before, self.step, self.moved = value, before, step, moved

    def is_reported_as(self, now):
        # One step short of it is not there yet.
        slack = min(MAX_ROUNDING, (self.step or 0) / 4)
        return now is not None and abs(now - self.value) <= slack + 1e-6


class PendingSetPoints:
    """[state_of]: an entity's state as Home Assistant reports it, or None. [changed]: told the entity
    whose shown set point is another one now."""

    def __init__(self, state_of, changed):
        self._state_of = state_of
        self._changed = changed
        self._asked = {}
        # Calls for one set point go one at a time, and only the newest waits its turn: presses
        # don't flood a rate-limited service or land out of order.
        self._waiting = {}
        self._sending = {}

    def shown(self, entity, state):
        """[state] of [entity], with what was asked for in place of what is reported."""
        asked = {name: a.value for (of, name), a in self._asked.items() if of == entity}
        if not asked:
            return state
        return SimpleNamespace(state=state.state, attributes={**state.attributes, **asked})

    def reported(self, entity):
        """Home Assistant has a new state of [entity]: drops a set point it now has."""
        for key in [key for key in self._asked if key[0] == entity]:
            self._settle(key)

    def ask(self, key, value, send):
        """Shows [value] for [key] at once, and awaits [send] once no newer one came for SEND_AFTER."""
        earlier = self._asked.get(key)
        before = earlier.before if earlier else self._now(key)
        previous = earlier.value if earlier else before
        change = abs(value - previous) if previous is not None else 0
        steps = [step for step in (earlier and earlier.step, change) if step]
        self._asked[key] = _Asked(value, before, min(steps, default=None), bool(earlier and earlier.moved))
        self._waiting[key] = send
        self._changed(key[0])
        if key not in self._sending:
            # Kept here, as the event loop only keeps a weak reference.
            self._sending[key] = asyncio.create_task(self._send(key))

    async def _send(self, key):
        try:
            while (send := self._waiting.get(key)) is not None:
                await asyncio.sleep(SEND_AFTER)
                if self._waiting[key] is send:
                    del self._waiting[key]
                    await send()
        except Exception as failure:  # noqa: BLE001 - whatever an integration raises; the old value is back.
            _LOGGER.warning("Couldn't set %s of %s from a wall panel: %s", key[1], key[0], failure)
            self._waiting.pop(key, None)
            self._drop(key)
            return
        finally:
            del self._sending[key]
        self._settle(key)
        if (sent := self._asked.get(key)) is not None:
            asyncio.get_running_loop().call_later(UNCONFIRMED_AFTER, self._give_up, key, sent)

    def _give_up(self, key, sent):
        if self._asked.get(key) is sent:
            self._drop(key)

    def _settle(self, key):
        asked, now = self._asked[key] if key in self._asked else None, self._now(key)
        if asked is None:
            return
        if now != asked.before:
            asked.moved = True
        # While a call is on its way, a matching report may be from before it.
        if key in self._sending or not asked.is_reported_as(now):
            return
        # Back where it started (+ then −): the value between may still be on its way.
        if asked.step and asked.value == asked.before and not asked.moved:
            return
        self._drop(key)

    def _drop(self, key):
        if self._asked.pop(key, None) is not None:
            self._changed(key[0])

    def _now(self, key):
        state = self._state_of(key[0])
        return None if state is None else _number(state.attributes.get(key[1]))
