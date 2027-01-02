"""Wall panels in the app: an administrator sees each one, chooses what it shows and how large, and
watches its screen, which the panel's camera in Home Assistant shows too (`camera.py`). The records are in `wall_panels.py`, what a panel shows is in `wall_pages.py`.

The picture is the panel's own: while somebody watches, it posts what is on its glass
(`wall_frames.py`), so the app shows exactly what hangs on the wall, whoever touches it there.
"""
import asyncio
import base64

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.components.http import HomeAssistantView
from homeassistant.core import callback
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers.dispatcher import async_dispatcher_connect
from homeassistant.helpers.event import async_call_later

from . import wall, wall_api, wall_frames, wall_pages, wall_panel_rules
from .const import DOMAIN
from .wall_panel_device import async_user
from .wall_panels import SIGNAL_NEW_PANEL, SIGNAL_PANEL, panels_of

# A panel is told to send its screen for this long (s), again and again while somebody watches: one
# that Home Assistant can't tell to stop stops by itself.
WATCH_FOR = 60
WATCH_AGAIN = 40
# The camera is asked for one picture at a time: somebody looks until it wasn't for this long (s).
LOOKED_FOR = 15
# How long (s) a camera's picture waits for a panel that only now begins to send its screen.
FIRST_PICTURE = 8
CAMERA = "camera"


class Watched:
    """A panel somebody watches: its screen as it is now, and who gets it."""

    def __init__(self, hass, panel):
        self.hass = hass
        self.panel = panel
        self.glass = wall_frames.Glass()
        # One frame at a time: each changes the one before.
        self.lock = asyncio.Lock()
        self.watchers = []
        # Every open subscription, also one still waiting for its first picture.
        self.open = set()
        self.cancel = None
        # Set with each frame that arrives.
        self.arrived = asyncio.Event()
        # The whole screen as a PNG, and the number of the frame it is from.
        self.png = (0, None)
        self.cancel_look = None

    @callback
    def keep_on(self, _now=None):
        panels_of(self.hass).watch(self.panel, WATCH_FOR)
        self.cancel = async_call_later(self.hass, WATCH_AGAIN, self.keep_on)

    @callback
    def end(self):
        if self.cancel is not None:
            self.cancel()
            self.cancel = None
        panels_of(self.hass).watch(self.panel, 0)

    async def picture(self, span):
        """What a watcher gets for the changed rows [span], or for a finger alone with None."""
        glass = self.glass
        out = {"width": glass.width, "height": glass.height, "top": 0, "rows": 0, "png": None}
        out["finger"] = list(glass.finger) if glass.finger else None
        if span is not None:
            first, count = span
            png = await self.hass.async_add_executor_job(
                wall_frames.png, glass.rows(first, count), glass.width, count
            )
            out.update(top=first, rows=count, png=base64.b64encode(png).decode())
        return out

    async def take(self, body):
        """Takes a frame from the panel and hands it on. Raises BadFrame or OtherBase."""
        async with self.lock:
            spans = await self.hass.async_add_executor_job(self.glass.take, body)
            picture = await self.picture(wall_frames.span_of(spans))
            for send in list(self.watchers):
                send(picture)
        self.arrived.set()

    async def join(self, send):
        """Adds a watcher, who gets the whole screen first if it is known."""
        async with self.lock:
            if self.glass.number:
                send(await self.picture((0, self.glass.height)))
            self.watchers.append(send)

    async def whole(self):
        """The whole screen as a PNG, once it is here. None when it doesn't come."""
        try:
            async with asyncio.timeout(FIRST_PICTURE):
                while True:
                    async with self.lock:
                        # A panel that starts over clears the screen, so it is asked under the lock.
                        if self.glass.is_whole:
                            return await self._png()
                        self.arrived.clear()
                    await self.arrived.wait()
        except TimeoutError:
            return None

    async def _png(self):
        glass = self.glass
        if self.png[0] != glass.number:
            png = await self.hass.async_add_executor_job(
                wall_frames.png, glass.rows(0, glass.height), glass.width, glass.height
            )
            self.png = (glass.number, png)
        return self.png[1]

    @callback
    def looked(self):
        """The camera's picture was asked for: the panel sends its screen for a while."""
        if self.cancel_look is not None:
            self.cancel_look()

        @callback
        def over(_now):
            self.cancel_look = None
            _leave(self.hass, self, CAMERA)

        self.cancel_look = async_call_later(self.hass, LOOKED_FOR, over)


def _join(hass, panel, key):
    """Has [panel] send its screen for [key], who watches it until [_leave]."""
    all_watched = _watched(hass)
    watched = all_watched.get(panel.id)
    # Deleted and registered again: another record.
    if watched is None or watched.panel is not panel:
        if watched is not None:
            watched.end()
        watched = all_watched[panel.id] = Watched(hass, panel)
    watched.open.add(key)
    if watched.cancel is None:
        watched.keep_on()
    return watched


@callback
def _leave(hass, watched, key):
    """[key] watches no more. Nobody does: the panel stops."""
    watched.open.discard(key)
    all_watched = _watched(hass)
    if not watched.open and all_watched.get(watched.panel.id) is watched:
        del all_watched[watched.panel.id]
        watched.end()


async def async_screen(hass, panel):
    """What is on [panel]'s glass now, as a PNG, or None when it doesn't say."""
    if not panels_of(hass).is_connected(panel):
        return None
    watched = _join(hass, panel, CAMERA)
    watched.looked()
    return await watched.whole()


def _watched(hass):
    """Panel id → [Watched], of those somebody watches."""
    return hass.data[DOMAIN].setdefault("wall_watched", {})


def _panel(hass, connection, msg):
    """The panel that [msg] is about. None once the error is sent."""
    panel = panels_of(hass).get(msg["panel_id"])
    if panel is None:
        connection.send_error(msg["id"], websocket_api.ERR_NOT_FOUND, "No such wall panel")
    return panel


def _described(hass, panel):
    return {
        "id": panel.id,
        "name": panel.name,
        "online": panels_of(hass).is_connected(panel),
        **{key: panel.about.get(key) for key in ("model", "version", "width", "height")},
        "settings": panel.settings,
        "now": {**panel.place, **wall.page_of(hass, panel)},
    }


@websocket_api.websocket_command({vol.Required("type"): "terrazzo/wall_panels/subscribe"})
@websocket_api.require_admin
@callback
def ws_subscribe(hass, connection, msg):
    """Every wall panel, now and whenever anything about one changes."""
    last = None

    @callback
    def send(_panel_id=None):
        nonlocal last
        panels = [_described(hass, panel) for panel in panels_of(hass).all()]
        panels.sort(key=lambda panel: (panel["name"].casefold(), panel["id"]))
        if panels != last:
            last = panels
            connection.send_event(msg["id"], {"panels": panels})

    stops = [async_dispatcher_connect(hass, signal, send) for signal in (SIGNAL_PANEL, SIGNAL_NEW_PANEL)]

    @callback
    def stop():
        for one in stops:
            one()

    connection.subscriptions[msg["id"]] = stop
    connection.send_result(msg["id"])
    send()


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/wall_panels/content", vol.Required("panel_id"): str}
)
@websocket_api.require_admin
@websocket_api.async_response
async def ws_content(hass, connection, msg):
    """The dashboards, views and cards a panel can show: what its user may see."""
    if (panel := _panel(hass, connection, msg)) is None:
        return
    try:
        user = await async_user(hass, panel)
    except HomeAssistantError as failure:
        connection.send_error(msg["id"], websocket_api.ERR_NOT_FOUND, str(failure))
        return
    configs = await wall.raw_configs(hass, user)
    hidden = panel.settings.get("hidden") or []
    connection.send_result(
        msg["id"],
        {
            "dashboards": [
                {
                    **wall_pages.catalogue(listed["url_path"], listed["title"], configs[listed["url_path"]], hidden),
                    "default": listed["default"],
                }
                for listed in await wall._wall_dashboards(hass, user)
                if listed["url_path"] in configs
            ]
        },
    )


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/wall_panels/update",
        vol.Required("panel_id"): str,
        vol.Required("settings"): dict,
    }
)
@websocket_api.require_admin
@callback
def ws_update(hass, connection, msg):
    """Changes some of a panel's settings. None for one gives it back to the panel."""
    if (panel := _panel(hass, connection, msg)) is None:
        return
    try:
        panels_of(hass).set(panel, msg["settings"])
    except wall_panel_rules.Refused as failure:
        connection.send_error(msg["id"], websocket_api.ERR_INVALID_FORMAT, failure.message)
        return
    connection.send_result(msg["id"], {})


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/wall_panels/watch", vol.Required("panel_id"): str}
)
@websocket_api.require_admin
@websocket_api.async_response
async def ws_watch(hass, connection, msg):
    """What is on a panel's screen: all of it, then the rows that changed, each time they do."""
    if (panel := _panel(hass, connection, msg)) is None:
        return
    key = (id(connection), msg["id"])
    watched = _join(hass, panel, key)
    is_over = False

    @callback
    def send(picture):
        if not is_over:
            connection.send_event(msg["id"], picture)

    @callback
    def stop():
        nonlocal is_over
        is_over = True
        if send in watched.watchers:
            watched.watchers.remove(send)
        _leave(hass, watched, key)

    connection.subscriptions[msg["id"]] = stop
    connection.send_result(msg["id"])
    await watched.join(send)
    if is_over:
        stop()


class WallFrameView(HomeAssistantView):
    """`POST /panels/{panel_id}/frame`: what is on a panel's glass, as `wall_frames.py` reads it. The
    answer's `watch` is for how many more seconds somebody wants it; 0 is no more. 409 asks for a
    whole frame."""

    url = wall_api.API + "/panels/{panel_id}/frame"
    name = "api:terrazzo:wall:panel:frame"

    def __init__(self, hass):
        self.hass = hass

    async def post(self, request, panel_id):
        panel = panels_of(self.hass).panels.of(panel_id, request["hass_user"].id)
        if panel is None:
            return self.json_message("No such wall panel", 404)
        watched = _watched(self.hass).get(panel_id)
        if watched is None or watched.panel is not panel:
            return self.json({"watch": 0})
        if (request.content_length or 0) > wall_frames.MAX_BODY:
            return self.json_message("The frame is too large", 413)
        body = await request.read()
        if len(body) > wall_frames.MAX_BODY:
            return self.json_message("The frame is too large", 413)
        try:
            await watched.take(body)
        except wall_frames.OtherBase:
            return self.json_message("That frame isn't here: send a whole one", 409)
        except wall_frames.BadFrame as failure:
            return self.json_message(f"Not a frame: {failure}", 400)
        return self.json({"watch": WATCH_FOR if watched.cancel is not None else 0})


@callback
def async_register(hass):
    for command in (ws_subscribe, ws_content, ws_update, ws_watch):
        websocket_api.async_register_command(hass, command)
    hass.http.register_view(WallFrameView(hass))
