"""The wall panels Home Assistant knows: each one's settings, what it shows, and what it is told to
do. The rules are in `wall_panel_rules.py`.

A panel registers itself with `POST /panels/{id}`, as the user whose token it has, and says there what
is on its screen whenever that changes. What it is told comes with the answers of the `/values` poll
it holds anyway, which ends at once when there is something ([WallPanels.wake]).
"""
import contextlib
import time

from homeassistant.components.http import HomeAssistantView
from homeassistant.core import callback
from homeassistant.helpers.dispatcher import async_dispatcher_send
from homeassistant.helpers.event import async_call_later
from homeassistant.helpers.storage import Store

from . import wall_api, wall_panel_rules
from .const import DOMAIN

# Sent with a panel's id when it is new, and after anything about it changed: its settings, what it
# shows, whether it is connected, or that it was deleted.
SIGNAL_NEW_PANEL = f"{DOMAIN}_new_wall_panel"
SIGNAL_PANEL = f"{DOMAIN}_wall_panel"


class WallPanels:
    """The records, saved to `.storage/terrazzo.wall_panels` as they change."""

    def __init__(self, hass, store, panels):
        self.hass = hass
        self._store = store
        self.panels = panels
        # Panel id → what ends the poll it holds.
        self._wakes = {}
        # Panel id → cancels the timer that looks whether it is gone.
        self._timers = {}

    @classmethod
    async def async_load(cls, hass):
        store = Store(hass, 1, f"{DOMAIN}.wall_panels")
        return cls(hass, store, wall_panel_rules.Panels(await store.async_load(), int(time.time() * 1000)))

    def all(self):
        return list(self.panels.by_id.values())

    def get(self, panel_id):
        return self.panels.by_id.get(panel_id)

    def is_connected(self, panel):
        return panel.is_connected(time.monotonic())

    @callback
    def report(self, panel_id, user_id, body):
        """Takes a panel's report. Raises Refused."""
        panel, is_new, is_changed = self.panels.report(panel_id, user_id, body, time.monotonic())
        if is_changed:
            self._save()
        self._look_later(panel)
        async_dispatcher_send(self.hass, SIGNAL_NEW_PANEL if is_new else SIGNAL_PANEL, panel.id)
        return panel

    @callback
    def set(self, panel, changes):
        """Changes some of [panel]'s settings: None for one is as the panel has it. Raises Refused."""
        if self.panels.set(panel, changes):
            self._save()
            self.wake(panel)
            async_dispatcher_send(self.hass, SIGNAL_PANEL, panel.id)

    @callback
    def command(self, panel, command):
        """Has [panel] do [command], such as one of wall_panel_rules.show."""
        self.panels.command(panel, command, time.monotonic())
        self.wake(panel)

    @callback
    def watch(self, panel, seconds):
        """Tells [panel] that somebody watches its screen for so long. 0: no more."""
        self.panels.watch(panel, seconds, time.monotonic())
        self.wake(panel)

    @callback
    def remove(self, panel_id):
        """Forgets a panel. It registers again if it still runs."""
        if self.panels.by_id.pop(panel_id, None) is None:
            return
        self._wakes.pop(panel_id, None)
        if (cancel := self._timers.pop(panel_id, None)) is not None:
            cancel()
        self._save()
        async_dispatcher_send(self.hass, SIGNAL_PANEL, panel_id)

    @callback
    def wake(self, panel):
        """Ends the poll [panel] holds, if it has news."""
        if (wake := self._wakes.get(panel.id)) is not None:
            wake.set()

    @callback
    def began(self, panel):
        was_connected = self.is_connected(panel)
        panel.polls += 1
        if not was_connected:
            async_dispatcher_send(self.hass, SIGNAL_PANEL, panel.id)

    @callback
    def ended(self, panel):
        panel.polls -= 1
        panel.seen_at = time.monotonic()
        self._look_later(panel)

    @callback
    def _look_later(self, panel):
        """Says so when [panel] has asked for nothing for so long that it is gone."""
        if panel.id in self._timers or panel.id not in self.panels.by_id:
            return

        @callback
        def look(_now):
            self._timers.pop(panel.id, None)
            if not self.is_connected(panel):
                async_dispatcher_send(self.hass, SIGNAL_PANEL, panel.id)
            elif panel.polls == 0:
                self._look_later(panel)

        self._timers[panel.id] = async_call_later(self.hass, wall_panel_rules.GONE_AFTER + 1, look)

    @callback
    def _save(self):
        self._store.async_delay_save(self.panels.to_data, 1)


def panels_of(hass):
    return hass.data[DOMAIN]["wall_panels"]


class _Poll:
    """What a `/values` request says of the panel that makes it. Without `panel=`, nothing."""

    def __init__(self, hass, request):
        query = request.query
        self.is_asked = "panel" in query
        self.panels = panels_of(hass) if self.is_asked else None
        self.panel = self.panels.panels.of(query["panel"], request["hass_user"].id) if self.is_asked else None
        self.since = query.get("panel_since", "")

    def wakes(self, wake):
        """[wake] ends this request."""
        if self.panel is not None:
            self.panels._wakes[self.panel.id] = wake

    def plays(self, dashboard, hub):
        """It asks for [dashboard] from the hub with the key [hub]."""
        if self.panel is not None:
            self.panel.hubs[dashboard] = hub

    def packed(self):
        """Its view has other screens now: the page it is on may have another number."""
        if self.panel is not None:
            async_dispatcher_send(self.panels.hass, SIGNAL_PANEL, self.panel.id)

    def has_news(self):
        if self.panel is None:
            return False
        # Deleted meanwhile: it is told.
        if self.panels.get(self.panel.id) is not self.panel:
            return True
        return self.panels.panels.has_news(self.panel, self.since, time.monotonic())

    def answer(self):
        """The answer's `panel`. None for one that isn't known, which then has to register."""
        if not self.is_asked:
            return {}
        if self.panel is None or self.panels.get(self.panel.id) is not self.panel:
            return {"panel": None}
        if not self.has_news():
            return {}
        return {"panel": self.panels.panels.answer(self.panel, self.since, time.monotonic())}


@contextlib.contextmanager
def polling(hass, request):
    """The [_Poll] of a `/values` request. Its panel is connected for as long as this lasts."""
    poll = _Poll(hass, request)
    if poll.panel is None:
        yield poll
        return
    poll.panels.began(poll.panel)
    try:
        yield poll
    finally:
        poll.panels.ended(poll.panel)


class WallPanelView(HomeAssistantView):
    """`POST /panels/{panel_id}`: a panel says who it is and what it shows, which registers it the
    first time. The answer is what it is told after the cursor `since` in the body."""

    url = wall_api.API + "/panels/{panel_id}"
    name = "api:terrazzo:wall:panel"

    def __init__(self, hass):
        self.hass = hass

    async def post(self, request, panel_id):
        try:
            body = await request.json()
        except ValueError:
            return self.json_message("Not JSON", 400)
        panels = panels_of(self.hass)
        try:
            panel = panels.report(panel_id, request["hass_user"].id, body)
        except wall_panel_rules.Refused as failure:
            return self.json_message(failure.message, failure.status)
        since = body.get("since")
        since = since if isinstance(since, str) else ""
        response = self.json({"panel": panels.panels.answer(panel, since, time.monotonic())})
        response.headers["Cache-Control"] = "no-store"
        return response


@callback
def async_register(hass):
    hass.http.register_view(WallPanelView(hass))
