"""What `get_preview_data` hands an agent, so it can draw a dashboard with this home's own values.

Plain data and functions, nothing from Home Assistant, so the rules are tested without it;
`preview_data.py` reads the states, history and forecasts. The app-side reader is the desktop app's
`preview --from` (`docs/dashboard-preview.md`), whose own rules these follow: what a dashboard reads,
and which cards need history or a forecast.
"""
import re
import secrets
import time

# A data link's path, then its key.
PREVIEW_DATA_URL = "/api/terrazzo/preview-data"

# Seconds a link works, and how many are held at once: a link's snapshot is a copy in memory.
LINK_LASTS = 600
LINKS_KEPT = 20

# Home Assistant's history-graph window, and the longest one read, as in the app.
DEFAULT_HISTORY_HOURS = 24
MAX_HISTORY_HOURS = 24 * 7
FORECAST_TYPES = frozenset({"daily", "hourly", "twice_daily"})

# Never handed out: a picture's address carries an access token. `has_picture` says there is one.
WITHHELD_ATTRIBUTES = frozenset({"access_token", "entity_picture", "entity_picture_local"})
# A longer attribute is a blob or a data card's list, not something a card shows.
LONGEST_ATTRIBUTE = 8000

# An answer given in the tool's own result is read by a model: points kept for each graph line.
INLINE_HISTORY_POINTS = 48

_ENTITY = re.compile(r"[a-z][a-z0-9_]*\.[a-z0-9_]+")
_ENTITY_IN_TEMPLATE = re.compile(r"(?:\bstates\.)?\b([a-z][a-z0-9_]*\.[a-z0-9_]+)\b")
_DEVICE = re.compile(r"[0-9a-f]{32}")
# Their dotted value is an action's name, never an entity.
_ACTION_KEYS = frozenset({"service", "action", "perform_action"})
# Designs follow the sun (a door darkens at dusk) without the dashboard naming it.
_ALWAYS = frozenset({"sun.sun"})


def references(config):
    """What [config] may read, as (entity ids, device ids, area ids). Templates in a card's text
    are searched too, so an id may be no entity at all: the reader skips those."""
    entities, devices, areas = set(_ALWAYS), set(), set()

    def walk(value, key):
        if isinstance(value, dict):
            for name, item in value.items():
                walk(item, name)
        elif isinstance(value, list):
            for item in value:
                walk(item, key)
        elif isinstance(value, str) and key not in _ACTION_KEYS:
            if key == "area":
                areas.add(value)
            elif _DEVICE.fullmatch(value):
                devices.add(value)
            elif _ENTITY.fullmatch(value):
                entities.add(value)
            elif "{{" in value or "{%" in value:
                entities.update(_ENTITY_IN_TEMPLATE.findall(value))

    walk(config, None)
    return entities, devices, areas


def _cards(value):
    """Every dict in [value] with a `type`: the cards, and views and sections, which match nothing."""
    if isinstance(value, dict):
        if isinstance(value.get("type"), str):
            yield value
        for item in value.values():
            yield from _cards(item)
    elif isinstance(value, list):
        for item in value:
            yield from _cards(item)


def design_entities(config):
    """The entities [config]'s design cards wrap: such a card also reads the rest of their device."""
    return {
        entity_id
        for card in _cards(config)
        if card["type"] == "custom:remote-compose-card"
        for entity_id in references(card)[0] - _ALWAYS
    }


def history_windows(config):
    """Each entity a history graph in [config] plots, with the most hours any of them shows."""
    windows = {}
    for card in _cards(config):
        if card["type"] != "history-graph":
            continue
        hours = card.get("hours_to_show")
        if not isinstance(hours, int) or isinstance(hours, bool):
            hours = DEFAULT_HISTORY_HOURS
        hours = min(max(hours, 1), MAX_HISTORY_HOURS)
        rows = card.get("entities")
        for row in rows if isinstance(rows, list) else []:
            entity_id = row.get("entity") if isinstance(row, dict) else row
            if isinstance(entity_id, str):
                windows[entity_id] = max(windows.get(entity_id, 0), hours)
    return windows


def forecast_requests(config):
    """The weather entities [config]'s cards show a forecast of, by forecast type."""
    requests = {}
    for card in _cards(config):
        if card["type"] != "weather-forecast" or card.get("show_forecast") is False:
            continue
        kind = card.get("forecast_type") or "daily"
        entity_id = card.get("entity")
        if isinstance(entity_id, str) and entity_id.startswith("weather.") and kind in FORECAST_TYPES:
            requests.setdefault(kind, set()).add(entity_id)
    return requests


def shown_attributes(attributes):
    """[attributes] without what must not leave Home Assistant or no card shows."""
    return {
        key: value
        for key, value in attributes.items()
        if key not in WITHHELD_ATTRIBUTES and len(str(value)) <= LONGEST_ATTRIBUTE
    }


def thinned(points, most):
    """At most [most] of [points], evenly spread, the first and last kept."""
    if len(points) <= most:
        return points
    step = (len(points) - 1) / (most - 1)
    return [points[round(index * step)] for index in range(most)]


def inline(data):
    """[data] small enough for a tool's own result: the same, with each graph line thinned."""
    history = {
        entity_id: thinned(points, INLINE_HISTORY_POINTS)
        for entity_id, points in data["history"].items()
    }
    return {**data, "history": history}


def content_type(body):
    """What a link's [body] is served as: a PNG (a draft's picture) or a snapshot's JSON."""
    return "image/png" if body.startswith(b"\x89PNG\r\n\x1a\n") else "application/json"


class Links:
    """Snapshots handed out by link. The key is the only way to one, so it is long and random; a
    link is read-only, gives the same copy each time, and is gone after [LINK_LASTS] seconds."""

    def __init__(self, clock=time.monotonic):
        self._clock = clock
        self._held = {}

    def add(self, body):
        return self.add_all([body])[0]

    def add_all(self, bodies):
        """A key for each of [bodies], kept and dropped together: they count as one of LINKS_KEPT,
        so however many pictures one draft has, the last never pushes out the first."""
        self._drop_old()
        batch = {secrets.token_urlsafe(32): body for body in bodies}
        if batch:
            self._held[next(iter(batch))] = (self._clock() + LINK_LASTS, batch)
        while len(self._held) > LINKS_KEPT:
            self._held.pop(next(iter(self._held)))
        return list(batch)

    def get(self, key):
        self._drop_old()
        return next((batch[key] for _, batch in self._held.values() if key in batch), None)

    def _drop_old(self):
        now = self._clock()
        self._held = {key: held for key, held in self._held.items() if held[0] > now}


def result(data, link, missing, as_inline):
    """`get_preview_data`'s answer: a [link] to [data], or [data] itself."""
    answer = {
        "of": data["of"],
        "read_at": data["now"],
        "entities": len(data["entities"]),
        "history_of": sorted(data["history"]),
    }
    if missing:
        answer["not_found"] = missing
    draw = (
        "draw it with `Terrazzo preview --from preview-data.json --out <folder>`, look at the "
        "pictures yourself (each card's launcher and watch widgets are there too, and it prints "
        "what is wrong with them: fix that, or say so), then show them to the person in your chat with them. They hold this "
        "home's real values: nowhere else, never a repository."
    )
    if as_inline or link is None:
        if link is None and not as_inline:
            answer["note"] = "Home Assistant doesn't know its own address, so there is no link."
        answer["data"] = inline(data)
        answer["next"] = f"Save this whole answer as preview-data.json, {draw}"
        return answer
    answer["link"] = link
    answer["link_lasts_seconds"] = LINK_LASTS
    answer["next"] = (
        f"Save it: curl -fsS '{link}' -o preview-data.json, then {draw} If your machine can't reach "
        "the link, call this again with inline true. Don't pass the link on: it opens without a "
        "sign-in until it expires."
    )
    return answer
