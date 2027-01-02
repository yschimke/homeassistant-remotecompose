"""The wall display API's rules, as plain data in and out: no Home Assistant imports, so they are
tested without it (`home-assistant/test/wall_api_test.py`). `wall.py` does the I/O.

A wall display (an ESPHome panel, an e-paper frame, a kiosk tablet) asks four things, and each
answer is shaped so the device parses as little as possible:

- which dashboards there are ([dashboard_list]);
- one dashboard as a primitive grid: views, sections, cards with grid boxes and ids ([layout]);
- each card's design (`.rc`, content-addressed by sha256) and named values, then only the values
  that changed, by cursor ([ValueStore]);
- what a tap does: the device sends back the `ha` host action the document fired, and the server
  picks which of the card's own actions runs ([resolve_tap], [service_call]).

Design: `docs/architecture/wall-display-api.md`.
"""
import hashlib
import itertools
import json
import math
import re
import textwrap
from datetime import datetime
from typing import NamedTuple
from urllib.parse import urlsplit

API = "/api/terrazzo/wall/v1"
# Lovelace's sections grid: 12 columns, a row is 56 px plus an 8 px gap.
GRID_COLUMNS = 12
ROW_HEIGHT = 56
ROW_GAP = 8
# How long a long poll waits for a change by default, and at most.
DEFAULT_WAIT = 25
MAX_WAIT = 55
# The url_path Lovelace's default dashboard is reached at.
DEFAULT_DASHBOARD = "lovelace"
# Card ids: `v<view>.c<card>` (a masonry or panel view) or `v<view>.s<section>.c<card>`.
CARD_ID = re.compile(r"^v(\d{1,4})(?:\.s(\d{1,4}))?\.c(\d{1,4})$")
SHA256 = re.compile(r"^[0-9a-f]{64}$")
# A player profile's name, as the design server knows them (`kobento-mcu`, `widgets-v6`).
PROFILE_NAME = re.compile(r"^[a-z0-9][a-z0-9-]{0,39}$")
RGB = re.compile(r"^[0-9a-f]{6}$")
# The names a Home Assistant style design gives the colour behind a card, and the dashboard's, which
# a gauge's empty arc is drawn in (`HaTheme` in rc-components).
CARD_BACKGROUND = "WearM3.surfaceContainerHigh"
DASHBOARD_BACKGROUND = "WearM3.background"

# Cards whose size HA's sections view gives as a default (`getGridOptions`), in grid units.
# Anything else is full width; its height is estimated and marked `auto`.
DEFAULT_SIZES = {
    "tile": (6, 1),
    "button": (3, 2),
    "entity": (6, 2),
    "sensor": (6, 2),
    "gauge": (6, 4),
    "light": (6, 4),
    "thermostat": (6, 6),
    "humidifier": (6, 6),
    "clock": (6, 2),
    "heading": (12, 1),
    # A published Wear OS face (design server WatchFaces): square.
    "watchface": (6, 6),
}


class WallError(Exception):
    """A request the API answers with [status] and [message]."""

    def __init__(self, status, message):
        super().__init__(message)
        self.status = status
        self.message = message


def _text(value):
    return value if isinstance(value, str) and value else None


def has_cards(config):
    """Whether [config], a dashboard's loaded Lovelace config, has saved views a wall can lay out.
    A strategy dashboard (Overview until someone takes control of it) has none: [_views] refuses it."""
    return isinstance(config, dict) and not ("strategy" in config and not config.get("views"))


def dashboard_list(visible, default_url_path=""):
    """[visible] (url_path, None for Overview → Lovelace's dashboard config) as the device lists
    them, leaving out the ones without saved cards before they get here. [default_url_path] is the
    integration's chosen wall dashboard (`terrazzo: dashboard:`); when it isn't listed, the first
    dashboard is the default, so a device always has one to open."""
    chosen = default_url_path or DEFAULT_DASHBOARD
    out = []
    for url_path, config in visible.items():
        path = url_path or DEFAULT_DASHBOARD
        config = config if isinstance(config, dict) else {}
        out.append(
            {
                "url_path": path,
                "title": _text(config.get("title")) or ("Overview" if url_path is None else path),
                "icon": _text(config.get("icon")),
                "mode": _text(config.get("mode")) or "storage",
                "default": path == chosen,
                "layout": f"{API}/dashboards/{path}",
            }
        )
    out.sort(key=lambda d: (not d["default"], d["url_path"] != DEFAULT_DASHBOARD, d["title"]))
    if out and not out[0]["default"]:
        out[0]["default"] = True
    return out


def config_etag(config):
    """A short, stable tag for a dashboard's config: the device refetches the layout when it moves."""
    raw = json.dumps(config, sort_keys=True, separators=(",", ":"), default=str)
    return hashlib.sha256(raw.encode()).hexdigest()[:16]


def card_id(view, card, section=None):
    return f"v{view}.c{card}" if section is None else f"v{view}.s{section}.c{card}"


# Terrazzo's own Lovelace card wraps the card it draws in `card:`; preserve its design/binding
# metadata when unwrapping so wall displays and the Terrazzo Panel keep the chosen design.
WRAPPER_CARD = "custom:remote-compose-card"
WRAPPER_META_KEYS = (
    "design_id",
    "design",
    "template_url",
    "card_style",
    "library",
    "device_id",
    "bindings",
    "actions",
    "height",
)


def wrapper_meta(card):
    """The Remote Compose wrapper metadata present on [card], as a plain dict."""
    if not isinstance(card, dict):
        return {}
    return {key: card[key] for key in WRAPPER_META_KEYS if card.get(key) is not None}


def strip_wrapper_meta(card, own=()):
    """[card] without Remote Compose wrapper keys, for `/api/cards/resolve` card bodies. The cards in
    it keep a `design_id` that is one of [own], the account's designs the server is told of, or a
    device design."""
    def inner(child):
        out = strip_wrapper_meta(child, own)
        design = placed_design(child)
        if design and (design in own or design.startswith(PACK_PREFIX)):
            out["design_id"] = design
        return out

    if not isinstance(card, dict):
        return card
    out = {k: v for k, v in card.items() if k not in WRAPPER_META_KEYS}
    if card.get("type") == SIZED_CARD:
        out["height"] = card["height"]  # Its place on the screen, not a wrapper's.
    if isinstance(out.get("cards"), list):
        out["cards"] = [inner(c) for c in out["cards"]]
    if isinstance(out.get("card"), dict):
        out["card"] = inner(out["card"])
    return out


# A design of the household's own account (design_account.py), which only a request that says what
# the account has gets drawn.
OWN_PREFIX = "user:"
# A device design of the library's, which every design server has: one on a screen of several cards is
# put in its place as an own one is.
PACK_PREFIX = "pack:"
# How such a card's design is drawn: (its heights ([own_shape]), the tallest it may be, the most of
# the screen it may take in dp², or None). Set by [with_own_shapes] and never sent.
OWN_SHAPE = "_own_shape"


def own_design(card):
    """The own design [card] is set to, or None."""
    return _design_named(card, OWN_PREFIX)


def _design_named(card, prefixes):
    design = _text(card.get("design_id")) if isinstance(card, dict) else None
    return design.strip() if design and design.strip().startswith(prefixes) else None


def placed_design(card):
    """The finished design [card] is set to, which is drawn as it was published: an own one, or a
    device design. Or None."""
    return _design_named(card, (OWN_PREFIX, PACK_PREFIX))


def own_designs(card):
    """The own designs [card] and the cards in it are set to, or those of a view's or its sections'."""
    return {design for design in placed_designs(card) if design.startswith(OWN_PREFIX)}


def placed_designs(card):
    """As [own_designs], with the device designs."""
    if isinstance(card, list):
        return set().union(*map(placed_designs, card))
    if not isinstance(card, dict):
        return set()
    design = placed_design(card)
    return placed_designs([card.get(key) for key in ("card", "cards", "sections")]) | ({design} if design else set())


def own_shape(heights):
    """What the design server says of how tall a design is (`{width: height}`, in dp) as ascending
    (width, height)s, or None when it says nothing of use."""
    if not isinstance(heights, dict):
        return None
    return tuple(sorted((int(w), h) for w, h in heights.items() if w.isdecimal() and isinstance(h, int) and h > 0)) or None


def taller(known, shape):
    """The tallest a design has been at each width, of two [own_shape]s: cards that share it have other
    texts and states, and the screens mustn't come and go with them."""
    if [width for width, _ in known] != [width for width, _ in shape]:
        return shape
    return tuple((width, max(a, b)) for (width, a), (_, b) in zip(known, shape))


def _own_height(points, width):
    """How tall a design is [width] dp wide, between the widths it was measured at ([own_shape]): not
    in proportion to its width, since its texts, paddings and heights may be of a fixed size."""
    below = [p for p in points if p[0] <= width]
    above = [p for p in points if p[0] >= width]
    if not below or not above:
        return (above or below)[0 if above else -1][1]
    (narrow, low), (wide, high) = below[-1], above[0]
    return low if narrow == wide else low + (high - low) * (width - narrow) / (wide - narrow)


def with_own_shapes(value, shapes, height, max_area=None):
    """A dashboard's config (or a part, [value]) with each card set to an own design in [shapes] (id →
    [own_shape]) marked with how it is drawn ([OWN_SHAPE]) on a screen [height] tall."""
    if not shapes:
        return value
    if isinstance(value, list):
        return [with_own_shapes(item, shapes, height, max_area) for item in value]
    if not isinstance(value, dict):
        return value
    out = {key: with_own_shapes(item, shapes, height, max_area) for key, item in value.items()}
    if (points := shapes.get(placed_design(value))) and height:
        shape = (points, height, max_area)
        # On the card itself, which [unwrap] keeps.
        if value.get("type") == WRAPPER_CARD and isinstance(out.get("card"), dict):
            out["card"] = {**out["card"], OWN_SHAPE: shape}
        else:
            out[OWN_SHAPE] = shape
    return out


def own_columns(card, width):
    """(columns, height): the grid [card]'s own design is put in the first cell of to fit the screen, in
    [width] dp, and how tall it is there. One that is too tall however narrow keeps the whole width.
    None when its size isn't known."""
    shape = card.get(OWN_SHAPE)
    if not shape or not width:
        return None
    points, tallest, max_area = shape
    for columns in range(1, 9):
        share = (width - ROW_GAP * (columns - 1)) / columns
        height = _own_height(points, share)
        if height <= tallest and (max_area is None or share * height <= max_area * PICTURE_SLACK):
            return columns, math.ceil(height)
    return 1, math.ceil(_own_height(points, width))


def unwrap(card):
    """[card], or the card a Remote Compose card wraps, preserving wrapper metadata
    (`design_id`, `template_url`, `bindings`, `actions`, `device_id`, `card_style`, `library`,
    `design`, `height`, and `grid_options`). A wrapper's `visibility` is kept beside the card's
    own ([PLACED_VISIBILITY])."""
    meta = {}
    grid_options = None
    placed = []
    while isinstance(card, dict) and card.get("type") == WRAPPER_CARD and isinstance(card.get("card"), dict):
        for key in WRAPPER_META_KEYS:
            if key not in meta and card.get(key) is not None:
                meta[key] = card[key]
        if grid_options is None and isinstance(card.get("grid_options"), dict):
            grid_options = card["grid_options"]
        placed.extend(_visibilities(card))
        card = card["card"]
    if not isinstance(card, dict) or (not meta and grid_options is None and not placed):
        return card
    merged = dict(card)
    if placed:
        merged[PLACED_VISIBILITY] = placed + merged.get(PLACED_VISIBILITY, [])
    if grid_options is not None and "grid_options" not in merged:
        merged["grid_options"] = grid_options
    for key, value in meta.items():
        merged.setdefault(key, value)
    return merged


CONDITIONAL_CARD = "conditional"
# The `visibility` lists of what a card stands in (its section, a Remote Compose wrapper), kept on
# the card [find_card] gives and dropped from the one [shown_card] draws.
PLACED_VISIBILITY = "_placed_visibility"


def _visibilities(config):
    """Every `visibility` list that decides whether [config] (a card or section) shows."""
    out = list(config.get(PLACED_VISIBILITY) or [])
    if config.get("visibility") is not None:
        out.append(config["visibility"])
    return out


def visible(config, state_of, user_id=None):
    """Whether [config]'s `visibility` shows it, as Home Assistant and the app decide: an entity
    that isn't there reads `unavailable`, and a condition that can't be checked here (the screen's
    size, a time) hides nothing."""
    return all(
        conditions_met(conditions, state_of, user_id, "unavailable") is not False
        for conditions in _visibilities(config)
    )
_CONDITION_KEYS = {"condition", "entity", "entity_id", "state", "state_not", "above", "below"}


def _condition_entities(conditions):
    """Every entity id the [conditions] list reads, nested and/or/not included."""
    out = []
    for condition in conditions if isinstance(conditions, list) else []:
        if not isinstance(condition, dict):
            continue
        entity = _text(condition.get("entity")) or _text(condition.get("entity_id"))
        if entity is not None and entity not in out:
            out.append(entity)
        # A numeric threshold may be another entity's state (`above: input_number.limit`).
        for key in ("above", "below"):
            raw = condition.get(key)
            if isinstance(raw, str) and _finite(raw) is None and raw not in out:
                out.append(raw)
        # What a state is compared with may be another entity's (`state: input_select.mode`).
        for key in ("state", "state_not"):
            raw = condition.get(key)
            for value in raw if isinstance(raw, list) else [raw]:
                if _is_entity_id(value) and value not in out:
                    out.append(value)
        for nested in _condition_entities(condition.get("conditions")):
            if nested not in out:
                out.append(nested)
    return out


def _is_entity_id(value):
    return isinstance(value, str) and re.fullmatch(r"[a-z0-9_]+\.[a-z_][a-z0-9_]*", value) is not None


def watched_entities(card):
    """The entity ids whose change can change what [card] shows: [entity_ids], its `visibility`'s,
    and for a `conditional` its conditions' too, with its inner card's."""
    out = _drawn_entities(card)
    for conditions in _visibilities(card) if isinstance(card, dict) else []:
        for entity in _condition_entities(conditions):
            if entity not in out:
                out.append(entity)
    # What a details screen reads of an entity: its graphs' readings, and its last changes.
    for entity in [source["entity"] for source in reading_sources(card).values()] + changes_of(card):
        if entity not in out:
            out.append(entity)
    return out


def _drawn_entities(card):
    if isinstance(card, dict) and isinstance(card.get("cards"), list):
        out = []
        for child in card["cards"]:
            for entity in watched_entities(unwrap(child)):
                if entity not in out:
                    out.append(entity)
        return out
    if not isinstance(card, dict) or card.get("type") != CONDITIONAL_CARD:
        shown = entity_ids(card)
        return shown + [c for c in camera_pictures(card).values() if c not in shown]
    out = _condition_entities(card.get("conditions"))
    for entity in watched_entities(card.get("card")):
        if entity not in out:
            out.append(entity)
    return out


def conditions_met(conditions, state_of, user_id=None, missing=None):
    """A port of the app's `lovelaceConditions`: True, False, or None when a condition can't be
    checked here. [state_of] maps an entity id to its state string, or None when missing or
    unreadable; such an entity's state is [missing], or with None no condition on it holds.
    `user` conditions are about [user_id]."""
    if not isinstance(conditions, list):
        return None
    results = []
    for condition in conditions:
        if not isinstance(condition, dict):
            return None
        results.append(_condition_met(condition, state_of, user_id, missing))
    if False in results:
        return False
    return None if None in results else True


def _condition_met(condition, state_of, user_id, missing):
    kind = _text(condition.get("condition"))
    if kind is None:
        kind = "numeric_state" if "above" in condition or "below" in condition else "state"
    if kind in ("and", "or", "not"):
        if any(key not in ("condition", "conditions") for key in condition):
            return None
        children = condition.get("conditions")
        if not isinstance(children, list):
            return None
        if kind != "or":
            result = conditions_met(children, state_of, user_id, missing)
            return result if kind == "and" or result is None else not result
        results = []
        for child in children:
            if not isinstance(child, dict):
                return None
            results.append(_condition_met(child, state_of, user_id, missing))
        if True in results:
            return True
        return None if None in results else False
    if kind == "user":
        users = condition.get("users")
        if user_id is None or not isinstance(users, list) or set(condition) - {"condition", "users"}:
            return None
        return user_id in users
    if any(key not in _CONDITION_KEYS for key in condition):
        return None
    entity = _text(condition.get("entity")) or _text(condition.get("entity_id"))
    if entity is None:
        return None
    state = state_of(entity)
    if state is None:
        state = missing
    if state is None:
        return False

    def same(expected):
        return state == str(expected) or (_is_entity_id(expected) and state == state_of(expected))

    def matches(expected):
        if isinstance(expected, list):
            if not all(isinstance(item, (str, int, float)) for item in expected):
                return None
            return any(same(item) for item in expected)
        if isinstance(expected, (str, int, float)) and not isinstance(expected, bool):
            return same(expected)
        return None

    if kind == "state":
        if "state" not in condition and "state_not" not in condition:
            return None
        equal = unequal = True
        if "state" in condition:
            equal = matches(condition["state"])
            if equal is None:
                return None
        if "state_not" in condition:
            unequal = matches(condition["state_not"])
            if unequal is None:
                return None
            unequal = not unequal
        return equal and unequal
    if kind == "numeric_state":
        if "above" not in condition and "below" not in condition:
            return None
        value = _finite(state)
        if value is None:
            return False

        def threshold(key):
            raw = condition.get(key)
            number = _finite(raw) if isinstance(raw, (int, float, str)) else None
            if number is None and isinstance(raw, str):
                number = _finite(state_of(raw))
            return number

        above = below = None
        if "above" in condition:
            above = threshold("above")
            if above is None:
                return False
        if "below" in condition:
            below = threshold("below")
            if below is None:
                return False
        return (above is None or value > above) and (below is None or value < below)
    return None


def _finite(text):
    try:
        number = float(text)
    except (TypeError, ValueError):
        return None
    return number if number == number and number not in (float("inf"), float("-inf")) else None


# The slot of a button that shows no entity, so it has the plain button's design and a tap finds it.
# No action ever gets this name ([resolve_tap]).
NO_ENTITY = "sensor.terrazzo_no_entity"


def _slotted(card):
    """[card] with [NO_ENTITY] for its entity, when it is a button without one."""
    if card.get("type") != "button" or _text(card.get("entity")) is not None:
        return card
    return {**card, "entity": NO_ENTITY, "name": card.get("name") or ""}


def _camera_image(config):
    """The entity whose picture picture-entity card [config] draws for its own, or None."""
    if not isinstance(config, dict) or config.get("type") != "picture-entity":
        return None
    camera = _text(config.get("camera_image")) or ""
    return camera if "." in camera and camera != config.get("entity") else None


def camera_pictures(card):
    """entity id → the entity whose picture is drawn for it, for [card]'s picture-entity cards with
    another entity's (`camera_image`)."""
    return {e: camera for e, config in slot_entries(card) or [] if (camera := _camera_image(config))}


def own_pictures(card):
    """[card] with every picture-entity card drawing its own entity's picture, which has a design:
    the other's is sent as its own ([camera_pictures])."""
    if not isinstance(card, dict):
        return card
    out = {k: v for k, v in card.items() if k != "camera_image" or not _camera_image(card)}
    if isinstance(card.get("cards"), list):
        out["cards"] = [own_pictures(c) for c in card["cards"]]
    if isinstance(card.get("card"), dict):
        out["card"] = own_pictures(card["card"])
    return out


# A graph's hours when it names none, and the readings it is sent: what a design's line has.
GRAPH_HOURS = 24
GRAPH_READINGS = 48


def _is_hours(value):
    """Whether [value] is a graph's `hours_to_show`."""
    return isinstance(value, (int, float)) and not isinstance(value, bool) and 0 < value < 24 * 366


def history_windows(card):
    """What the graphs in [card] draw: entity → hours back from now. An entity in two graphs of one
    screen gets the longer."""
    out = {}
    if isinstance(card, list):
        found = [history_windows(item) for item in card]
    elif not isinstance(card, dict):
        return out
    elif card.get("type") == "history-graph":
        hours = card.get("hours_to_show")
        found = [dict.fromkeys(entity_ids(card), hours if _is_hours(hours) else GRAPH_HOURS)]
    elif card.get("type") == SIZED_CARD and card["cards"][0].get("type") == "sensor":
        # A sensor's graph has room only in a place of its own ([_as_drawn]).
        chart = card["cards"][0]
        found = [dict.fromkeys(entity_ids(chart), chart.get("hours_to_show", GRAPH_HOURS))]
    else:
        found = [history_windows(item) for item in card.values() if isinstance(item, (dict, list))]
    for windows in found:
        for entity, hours in windows.items():
            out[entity] = max(hours, out.get(entity, 0))
    return out


def readings(points, start, end, count=GRAPH_READINGS):
    """The numbers in force at [count] times evenly spaced from [start] to [end], as text. [points]
    are an entity's recorded changes (time, state), oldest first. Before its first number, and with
    a state that is none, there is no reading."""
    out, at, held = [], 0, None
    for step in range(count):
        now = start + (end - start) * step / (count - 1)
        while at < len(points) and points[at][0] <= now:
            held = points[at][1]
            at += 1
        try:
            if held is not None and math.isfinite(float(held)):
                out.append(held)
        except ValueError:
            continue
    return out


def hidden_cards(cards, state_of, user_id=None):
    """The ids of [cards] (id → config) that their conditions hide now."""
    out = set()
    for cid, card in cards.items():
        try:
            if shown_card(card, state_of, user_id) is None:
                out.add(cid)
        except WallError:
            continue  # It says why it can't be drawn.
    return out


def shown_card(card, state_of, user_id=None):
    """The card a wall display draws for [card]: itself, or through `conditional` wrappers the
    inner card whose conditions hold; None when they don't, or its `visibility` hides it. A grid or stack
    shows its shown children, and is hidden with none. Raises WallError(422) for a condition only
    Home Assistant can evaluate; a child with one is left out."""
    while isinstance(card, dict) and card.get("type") == CONDITIONAL_CARD:
        if not visible(card, state_of, user_id):
            return None
        met = conditions_met(card.get("conditions"), state_of, user_id)
        if met is None:
            raise WallError(422, "This conditional card uses a condition a wall display can't evaluate.")
        inner = card.get("card")
        if not met or not isinstance(inner, dict):
            return None
        card = unwrap(inner)
    if isinstance(card, dict):
        if not visible(card, state_of, user_id):
            return None
        if PLACED_VISIBILITY in card:
            card = {key: value for key, value in card.items() if key != PLACED_VISIBILITY}
    if isinstance(card, dict) and isinstance(card.get("cards"), list):
        children = []
        for child in card["cards"]:
            try:
                shown = shown_card(unwrap(child), state_of, user_id) if isinstance(child, dict) else None
            except WallError:
                shown = None
            if shown is not None:
                # Already checked, and no design is made of a stack whose cards may hide.
                children.append({key: value for key, value in shown.items() if key != "visibility"})
        if not children:
            return None
        if children != card["cards"]:
            card = {**card, "cards": children}
    return _slotted(card) if isinstance(card, dict) else card


def find_card(config, cid):
    """The card config [cid] names in a dashboard's [config]: a card, or a screen's vertical stack
    ([screen_card]). Raises WallError(404)."""
    screen = screen_card(config, cid)
    if screen is not None:
        return screen
    match = CARD_ID.match(cid or "")
    if not match:
        raise WallError(404, f"Not a card id: {cid}")
    view_index, section_index, card_index = (
        int(match.group(1)),
        None if match.group(2) is None else int(match.group(2)),
        int(match.group(3)),
    )
    try:
        view = _views(config)[view_index]
        holder = view if section_index is None else view["sections"][section_index]
        card = holder["cards"][card_index]
    except (IndexError, KeyError, TypeError):
        raise WallError(404, f"No card {cid}") from None
    if not isinstance(card, dict):
        raise WallError(404, f"No card {cid}")
    card = unwrap(card)
    # The card hides with the section it is in.
    placed = _visibilities(holder) if section_index is not None else []
    if placed:
        card = {**card, PLACED_VISIBILITY: placed + card.get(PLACED_VISIBILITY, [])}
    return card


def _views(config):
    if not isinstance(config, dict):
        return []
    if not has_cards(config):
        raise WallError(
            422,
            "This dashboard is generated by a strategy; take control of it in Home Assistant "
            "(Edit dashboard → ⋮ → Take control) to show it on a wall display.",
        )
    views = config.get("views")
    return views if isinstance(views, list) else []


# ---------------------------------------------------------------------------------------------
# Slots: which entities a card binds, in order. A port of `CardDesignSlots.slotEntries`, the same
# rule embed/ha-card.js follows, so a template's `<domain>.s<N>` names the same entity everywhere.
# ---------------------------------------------------------------------------------------------


def slot_entries(card):
    """The entities [card] binds, in slot order: (entity_id, the config it came from, or None).
    None when the card binds none."""
    if not isinstance(card, dict):
        return None
    entity = _text(card.get("entity"))
    if entity is not None:
        return [(entity, card)]
    if isinstance(card.get("cards"), list):
        out = []
        for child in card["cards"]:
            if isinstance(child, dict) and _text(child.get("type")) is not None:
                out.extend(slot_entries(child) or [])
        return out
    if isinstance(card.get("elements"), list):
        return [
            (el["entity"], el)
            for el in card["elements"]
            if isinstance(el, dict) and _text(el.get("entity")) is not None
        ]
    if not isinstance(card.get("entities"), list):
        return None
    out = []
    for row in card["entities"]:
        if isinstance(row, dict):
            if _text(row.get("entity")) is not None:
                out.append((row["entity"], row))
        elif _text(row) is not None:
            out.append((row, None))
    return out


def entity_ids(card):
    """The distinct entity ids [card] shows: what its values depend on, including `bindings:`."""
    seen = []
    for entity, _ in slot_entries(card) or []:
        if entity not in seen and entity != NO_ENTITY:
            seen.append(entity)
    bindings = card.get("bindings") if isinstance(card, dict) else None
    if isinstance(bindings, dict):
        for spec in bindings.values():
            entity = _text(spec) if isinstance(spec, str) else (_text(spec.get("entity")) if isinstance(spec, dict) else None)
            if entity and "." in entity and entity not in seen:
                seen.append(entity)
    return seen


# Shared values: what every design may read besides its own slots, `HA:<entity_id>.<value>`
# (`HA:sun.sun.elevation`). A port of `HaSharedValues`: its domain and the entities it reads, which
# every resolve sends beside the card's own so those values are the home's, not their daytime stubs.
SHARED_PREFIX = "HA:"
SHARED_ENTITIES = ("sun.sun",)


def reads_shared(values):
    """Whether a card's resolved [values] carry a shared value: its design reads one, so a change
    to a shared entity changes the card."""
    return any(isinstance(name, str) and name.startswith(SHARED_PREFIX) for name in values)


# The public card design server, for a home without the Card Designs add-on. It isn't the home's: no
# Home Assistant token goes to it, and what a card's resolve sends is trimmed (hosted_card,
# hosted_states).
HOSTED_DESIGNS = "https://ha.coo.ee"

ADDON_STOPPED = "The Terrazzo Card Designs add-on isn't running: start it."
ADDON_UNKNOWN = "Home Assistant can't tell whether the Terrazzo Card Designs add-on is installed."
HOSTED_OFF = (
    "No card design server: install the Terrazzo Card Designs add-on, or turn on "
    "ha.coo.ee's card designs for wall panels in Terrazzo's options."
)


def is_hosted(url):
    """Whether [url], a design server's, is the public one."""
    return (urlsplit(url).hostname or "").rstrip(".") == urlsplit(HOSTED_DESIGNS).hostname


def addon_url(info, port):
    """The Card Designs add-on's address from its Supervisor [info], or None without an add-on. One
    that is installed but can't answer raises: whoever installed it chose to keep their cards at
    home, so it never falls back to HOSTED_DESIGNS."""
    if info is None:
        return None
    if info.get("state") != "started" or not info.get("hostname"):
        raise WallError(503, ADDON_STOPPED)
    return f"http://{info['hostname']}:{port}"


# Config a design doesn't draw, which HOSTED_DESIGNS doesn't get: who sees a card.
_UNDRAWN_KEYS = {"visibility", PLACED_VISIBILITY}


# What stands in for an address (a picture's, a page's): a design depends on whether there is one,
# never on what it is, and it can hold a token or the home's own host name.
WITHHELD = "withheld"
_ADDRESS = re.compile(r"\s*(?:[a-z][a-z0-9+.-]*:)?/\S*\s*", re.IGNORECASE)
# An address inside other text, such as a markdown card's picture: its query, where tokens are.
_ADDRESS_QUERY = re.compile(r"((?:[a-z][a-z0-9+.-]*:/|/)[^\s?()<>\"']*\?)[^\s()<>\"']+", re.IGNORECASE)
_SECRET_NAME = re.compile(r"token|password|secret|api_?key", re.IGNORECASE)


def _hosted_value(value):
    """[value], from a card or an attribute, without addresses or anything named as a secret."""
    if isinstance(value, str):
        return WITHHELD if _ADDRESS.fullmatch(value) else _ADDRESS_QUERY.sub(rf"\1{WITHHELD}", value)
    if isinstance(value, (list, tuple)):
        return [_hosted_value(item) for item in value]
    if isinstance(value, dict):
        return {k: _hosted_value(v) for k, v in value.items() if not _SECRET_NAME.search(str(k))}
    return value


def hosted_card(card):
    """[card] as HOSTED_DESIGNS gets it: each action only as its kind, since a design depends on
    whether a card has one and the tap runs here (resolve_tap), so no service, target, code or
    address; without its visibility conditions; and its pictures' addresses WITHHELD."""
    if isinstance(card, list):
        return [hosted_card(item) for item in card]
    if not isinstance(card, dict):
        return _hosted_value(card)
    out = {}
    for key, value in card.items():
        if key in _UNDRAWN_KEYS or _SECRET_NAME.search(str(key)):
            continue
        if isinstance(key, str) and key.endswith("_action"):
            out[key] = {"action": value.get("action", "none")} if isinstance(value, dict) else {}
        else:
            out[key] = hosted_card(value)
    return out


# Attributes no card needs a server to have: credentials, places, and what names a person or device.
_PRIVATE_ATTRIBUTES = {
    "address", "altitude", "bssid", "course", "device_trackers", "entity_picture_local",
    "gps", "gps_accuracy", "host_name", "hostname", "ip", "ip_address", "latitude", "location",
    "longitude", "mac", "mac_address", "serial", "serial_number", "ssid", "user_id",
    "vertical_accuracy",
}
# Someone's whereabouts are their entity's state, a zone's name; these are all else a card draws.
_PLACED_DOMAINS = {"person", "device_tracker", "zone", "geo_location"}
_PLACED_ATTRIBUTES = {
    "device_class", "entity_picture", "friendly_name", "icon", "source_type", "supported_features",
    "unit_of_measurement",
}
SUN = "sun.sun"


def _hosted_attributes(entity, attributes):
    if entity == SUN:
        return _coarse_sun(attributes)
    placed = domain_of(entity) in _PLACED_DOMAINS
    out = {}
    for name, value in attributes.items():
        lower = str(name).lower()
        if lower in _PRIVATE_ATTRIBUTES or _SECRET_NAME.search(lower):
            continue
        if placed and lower not in _PLACED_ATTRIBUTES:
            continue
        out[name] = WITHHELD if lower == "entity_picture" and value else _hosted_value(value)
    return out


def _coarse_sun(attributes):
    """The sun's position and times say where a home is, to about a kilometre: whole degrees and ten
    minutes say only the region, as its time zone does."""
    out = {}
    for name in ("elevation", "azimuth"):
        value = _finite(attributes.get(name))
        if value is not None:
            out[name] = round(value)
    if isinstance(attributes.get("rising"), bool):
        out["rising"] = attributes["rising"]
    for name, value in attributes.items():
        if not str(name).startswith("next_"):
            continue
        try:
            at = datetime.fromisoformat(str(value))
        except ValueError:
            continue
        out[name] = at.replace(
            minute=at.minute // 10 * 10, second=0, microsecond=0
        ).isoformat()
    return out


def hosted_states(states):
    """[states] (entity id → `{"state", "attributes"}`) as HOSTED_DESIGNS gets them."""
    return {
        entity: {"state": s["state"], "attributes": _hosted_attributes(entity, s["attributes"])}
        for entity, s in states.items()
    }


# ---------------------------------------------------------------------------------------------
# Printers: a Bambu Lab card names its printer, AMS or spool by device, and draws that printer's
# entities by the prefix of their ids. A port of `resolveBambuPrinter` and `resolveBambuDevices`.
# ---------------------------------------------------------------------------------------------

_PRINTER_CARD = re.compile(r"custom:ha-bambulab-(print_status|print_control|skipobject|ams|spool)-card")
# On such a card, for as long as it is here: its printer's `prefix` and `name`, the `entities` it
# draws, by what they are called after the prefix, and the AMS tray or spool it is about (`named`).
PRINTER = "terrazzo_printer"
PRINTER_PLATFORM = "bambu_lab"
_PRINTER_DEVICES = ("printer", "ams", "spool")
_TRAY = re.compile(r"sensor\.(.+)_ams_(\d+)_tray_(\d+)")
_EXTERNAL_SPOOL = "_externalspool_external_spool"
_PRINTER_SIGNS = re.compile(
    r"sensor\.(.+)_(?:print_progress|print_status|current_stage)|button\.(.+)_(?:pause|resume|stop)_printing"
)
_PRINT_STATE = (
    "sensor.print_progress", "sensor.print_status", "sensor.current_stage", "sensor.total_layer_count",
    "sensor.printer_name", "binary_sensor.online",
)
_PRINT_JOB = (
    "sensor.current_layer", "sensor.remaining_time", "sensor.nozzle_temperature",
    "sensor.nozzle_target_temperature", "sensor.target_nozzle_temperature", "sensor.bed_temperature",
    "sensor.bed_target_temperature", "sensor.target_bed_temperature",
)
_PRINT_BUTTONS = ("button.pause_printing", "button.resume_printing", "button.stop_printing")
# The attributes a design reads of them. A tray's others are its tag's and its spool's own numbers.
_PRINTER_ATTRIBUTES = {"unit_of_measurement", "color", "active", "remain", "remain_enabled"}
# The entities a design reads the device's name from, and what follows it there.
_NAMED_AFTER = {
    "sensor.print_progress": "Print progress",
    "sensor.print_status": "Print status",
    "sensor.current_stage": "Current stage",
}
_FACTORY_NAME = re.compile(r"3DP-\d{3}-\d{3}")
_MODEL_AND_SERIAL = re.compile(r"([A-Za-z0-9]+)_(?:sn\d+|[0-9A-Z]{8,})")
_SERIAL = re.compile(r"[ _-]*(?<![0-9A-Za-z])\d[0-9A-Z]{9,}(?![0-9A-Za-z])")
# What a design calls the entities of the card's printer, whichever it is.
_DESIGN_PRINTER = re.compile(r"(button)\.rcslot_(pause_printing|resume_printing|stop_printing)")


class Registered(NamedTuple):
    """What the registries say of an entity: its device, that device's name, its integration, and
    whether the user may read it."""

    device: str | None
    platform: str
    name: str | None = None
    allowed: bool = True


def printer_kind(card):
    """What of a printer [card] draws: `print_status`, `print_control` or `trays`; None for another
    card. Two of a kind can't share a document: a design calls every printer the same."""
    match = _PRINTER_CARD.fullmatch(_text(card.get("type")) or "") if isinstance(card, dict) else None
    kind = match and match.group(1)
    return {"skipobject": "print_control", "ams": "trays", "spool": "trays"}.get(kind, kind)


def _children(card):
    """The cards in [card]: a stack's or a grid's, and a conditional's."""
    cards = card.get("cards") if isinstance(card, dict) else None
    inner = card.get("card") if isinstance(card, dict) else None
    return [c for c in [*(cards if isinstance(cards, list) else []), inner] if isinstance(c, dict)]


def printer_cards(card):
    """The printer cards in [card], itself included."""
    out = [card] if printer_kind(card) else []
    return out + [found for child in _children(card) for found in printer_cards(child)]


def _each_printer_card(card, change):
    """[card] with [change] of each printer card in it."""
    if printer_kind(card):
        return change(card)
    if not isinstance(card, dict) or not printer_cards(card):
        return card
    out = dict(card)
    if isinstance(card.get("cards"), list):
        out["cards"] = [_each_printer_card(child, change) for child in card["cards"]]
    if isinstance(card.get("card"), dict):
        out["card"] = _each_printer_card(card["card"], change)
    return out


def _printers(ids, registered):
    """The prefix of each printer with an entity in [ids]: whatever has a print's progress, status or
    stage, a print button or an AMS tray, and isn't another integration's."""
    out = set()
    for entity in ids:
        if entity in registered and registered[entity].platform != PRINTER_PLATFORM:
            continue
        if match := _PRINTER_SIGNS.fullmatch(entity):
            out.add(match.group(1) or match.group(2))
        elif match := _TRAY.fullmatch(entity):
            out.add(match.group(1))
    return out


def _find_printer(card, ids, registered):
    """(The prefix of [card]'s printer, the entities of the device it names), or None when it can't be
    told: never one of several printers, nor another than the one it names."""
    printers = _printers(ids, registered)

    def owner(entity):
        name = entity.partition(".")[2]
        return max((p for p in printers if name.startswith(f"{p}_")), key=len, default=None)

    configured = [value for key in _PRINTER_DEVICES if (value := (_text(card.get(key)) or "").strip())]
    if prefix := _text(card.get("entity_prefix")):
        return prefix, {e for e in configured if e in ids and e.partition(".")[2].startswith(f"{prefix}_")}
    for value in configured:
        if value in ids and (prefix := owner(value)):
            return prefix, {value}
        owned = {entity for entity, entry in registered.items() if entry.device == value}
        found = {owner(entity) for entity in owned & set(ids)} - {None}
        if len(found) == 1:
            return found.pop(), owned & set(ids)
        if any(not registered[entity].allowed for entity in owned):
            return None
    found = {owner(entity) for entity in entity_ids(card)} - {None}
    if len(found) != 1:
        found = printers
    return (next(iter(found)), set()) if len(found) == 1 else None


def with_printers(card, states, registered):
    """[card] with what each printer card in it draws ([PRINTER]), from the [states] the user may read
    and what the registries say of their entities ([Registered], by entity id)."""

    def add(card):
        found = _find_printer(card, states.keys(), registered)
        if found is None:
            return card
        prefix, owned = found
        kind, named, names = printer_kind(card), None, _PRINT_STATE
        if kind == "print_status":
            names += _PRINT_JOB
        elif kind == "print_control":
            names += _PRINT_BUTTONS
        else:
            spools = sorted(e for e in owned if _TRAY.fullmatch(e) or e.endswith(_EXTERNAL_SPOOL))
            active = [e for e in spools if e in states and states[e].attributes.get("active") is True]
            named = next(iter(active or spools), None)
            tray = _TRAY.fullmatch(named or "")
            ams = tray.group(2) if tray else "1"
            names = [f"sensor.ams_{ams}_tray_{n}" for n in range(1, 5)]
            if named and card["type"] == "custom:ha-bambulab-spool-card":
                names = ["sensor" + named.removeprefix(f"sensor.{prefix}").replace("_", ".", 1)]
        entities = {name: name.replace(".", f".{prefix}_", 1) for name in names}
        printer = {"prefix": prefix, "named": named, "entities": entities}
        if kind != "trays":
            printer["name"] = _device_name(entities, states, registered)
        return {**card, PRINTER: printer}

    return _each_printer_card(card, add)


def _device_name(entities, states, registered):
    """What a printer's device is called, without its serial number."""
    name = None
    for key, last in _NAMED_AFTER.items():
        entry, state = registered.get(entities[key]), states.get(entities[key])
        said = _text(state.attributes.get("friendly_name")) if state else None
        if name := entry and entry.name or said and said.lower().endswith(f" {last.lower()}") and said[: -len(last) - 1]:
            break
    if model := _MODEL_AND_SERIAL.fullmatch(name or ""):
        return model.group(1).upper()
    return _SERIAL.sub("", name or "").strip(" _-") or "Bambu Lab printer"


def printer_entities(card):
    """The entities the printer cards in [card] draw, once [with_printers] found them, there or not."""
    return list(dict.fromkeys(e for c in printer_cards(card) for e in c.get(PRINTER, {}).get("entities", {}).values()))


def sent_printers(card, states):
    """[card] and its printers' states as a design server gets them: (card, entity id → `{"state",
    "attributes"}`). Only what a design reads, under a name of ours: an entity id, a device's name and
    its id hold the printer's serial number. Raises WallError(422) for two cards in it that one
    document can't tell apart."""
    sent, prefixes, drawn = {}, {}, {}

    def rename(card):
        printer = card.get(PRINTER)
        if printer is None:
            return card
        prefix, named, entities = printer["prefix"], printer["named"], printer["entities"]
        kind = printer_kind(card)
        shown = (prefix, sorted(entities), (card["type"], card.get("slot")) if kind == "trays" else None)
        if drawn.setdefault(kind, shown) != shown:
            raise WallError(422, "This stack has cards of two printers or spools. Give each a card of its own.")
        ours = prefixes.setdefault(prefix, f"printer{len(prefixes) + 1}")
        for name, entity in entities.items():
            if (state := states.get(entity)) is None:
                continue
            if name == "sensor.printer_name" and _FACTORY_NAME.fullmatch(state.state.strip()):
                continue  # Its digits are the serial number's last.
            attributes = {k: v for k, v in state.attributes.items() if k in _PRINTER_ATTRIBUTES}
            if name in _NAMED_AFTER and "name" in printer:
                attributes["friendly_name"] = f"{printer['name']} {_NAMED_AFTER[name]}"
            ident = name.replace(".", f".{ours}_", 1)
            sent[ident] = {"state": state.state, "attributes": {**sent.get(ident, {}).get("attributes", {}), **attributes}}
        gone = (PRINTER, "entity", "entities", *_PRINTER_DEVICES)
        out = {**{k: v for k, v in card.items() if k not in gone}, "entity_prefix": ours}
        if named:
            key = "spool" if card["type"] == "custom:ha-bambulab-spool-card" else "ams"
            out[key] = f"sensor.{ours}{named.removeprefix(f'sensor.{prefix}')}"
        return out

    return _each_printer_card(card, rename), sent


def _printer_action(card, value, states):
    """What a tap on one of a printer's buttons does, or None for a tap on anything else: a press of
    that button of the printer [card] shows, when there is one such card and the button is available."""
    match = _DESIGN_PRINTER.fullmatch(value) if isinstance(value, str) else None
    if not match:
        return None
    pads = [c for c in printer_cards(card) if printer_kind(c) == "print_control" and PRINTER in c]
    found = {c[PRINTER]["entities"][f"{match.group(1)}.{match.group(2)}"] for c in pads}
    entity = found.pop() if len(found) == 1 else None
    state = (states or {}).get(entity)
    if state is None or state.state == "unavailable":
        return NONE
    tap = pads[0].get("tap_action")
    confirmation = parse_confirmation(tap) if isinstance(tap, dict) else None
    press = {"kind": "CallService", "domain": "button", "service": "press", "entity_id": entity, "data": {}}
    return press if confirmation is None else {**press, "confirmation": confirmation}


def alike(cards):
    """The ids of [cards] (id → config) that draw the same of a printer as one before them, or twice in
    themselves: each needs a screen of its own."""
    seen, out = set(), set()
    for cid, card in cards.items():
        kinds = [printer_kind(c) for c in printer_cards(card)]
        if len(set(kinds)) < len(kinds) or seen & set(kinds):
            out.add(cid)
        else:
            seen |= set(kinds)
    return out


def domain_of(entity_id):
    return entity_id.split(".", 1)[0] if "." in entity_id else ""


def slot_id(domain, index):
    return f"{domain}.s{index}"


# ---------------------------------------------------------------------------------------------
# Layout: a dashboard as a primitive grid.
# ---------------------------------------------------------------------------------------------


def player(density, font_scale, width=None, height=None, profile=None, scale=None):
    """The small player a `/values` request is for, `(density, font_scale, width, height, profile,
    scale)`, or None for a full one.

    A device that can't evaluate a design's density and font-size expressions (an ESP32 panel)
    passes `density=` (and `font_scale=`, default 1): the design server then makes each design for
    that display, with its sizes as numbers, under its own sha. `width=` and `height=` (dp, both or
    neither) also make each design's canvas the whole screen, for a device showing one card at a
    time. `profile=` names what the player can play (a name the design server knows, such as
    `kobento-mcu`, its default); a name that isn't one is ignored. `scale=` is how many of its pixels
    a dp is to a device that enlarges the whole drawing itself: photos in a design are then sent no
    larger than they are drawn. A value that isn't a positive number in range is ignored, so a typo
    gets the full design, not an error."""

    def number(value, high):
        try:
            v = float(value)
        except (TypeError, ValueError):
            return None
        return v if 0 < v <= high else None

    d, f = number(density, 16), number(font_scale, 16)
    w, h = number(width, 4096), number(height, 4096)
    if d is None and f is None:
        return None
    size = (int(w), int(h)) if w is not None and h is not None else (None, None)
    name = profile if isinstance(profile, str) and PROFILE_NAME.match(profile) else None
    return (d or 1.0, f or 1.0) + size + (name, number(scale, 16))


def color(value):
    """The `#rrggbb` colour a query's `rrggbb` names, or None for anything else."""
    text = value.lower() if isinstance(value, str) else ""
    return f"#{text}" if RGB.fullmatch(text) else None


def card_colors(background, dark):
    """The colours a design takes for cards on [background]: a gauge's empty arc is the style's
    divider, which shows on black and on white, where the dashboard's own colour may not."""
    return {CARD_BACKGROUND: background, DASHBOARD_BACKGROUND: "#333333" if dark else "#e0e0e0"}


def _int(value, default):
    return value if isinstance(value, int) and not isinstance(value, bool) and value > 0 else default


def card_size(card):
    """(columns, rows, auto) for [card] on the 12-column grid. `auto` means rows is an estimate
    and the document's own height decides."""
    card_type = _text(card.get("type")) or ""
    if card_type == CONDITIONAL_CARD and isinstance(card.get("card"), dict):
        # The size of the card it shows, unless it has its own.
        inner = unwrap(card["card"])
        own = card.get("grid_options") if isinstance(card.get("grid_options"), dict) else {}
        return card_size({**inner, "grid_options": {**(inner.get("grid_options") or {}), **own}})
    default_w, default_h = DEFAULT_SIZES.get(card_type, (GRID_COLUMNS, None))
    options = card.get("grid_options") if isinstance(card.get("grid_options"), dict) else {}
    columns = options.get("columns")
    w = GRID_COLUMNS if columns == "full" else _int(columns, default_w)
    w = max(1, min(GRID_COLUMNS, w))
    rows = options.get("rows")
    if isinstance(rows, int) and not isinstance(rows, bool) and rows > 0:
        return w, rows, False
    if default_h is not None:
        return w, default_h, False
    # An estimate. A grid or stack from its children's; else a title row and a row per entity, or
    # two rows.
    estimate = _container_rows(card)
    if estimate is not None:
        return w, estimate, True
    count = len(slot_entries(card) or [])
    return w, max(2, count + (1 if _text(card.get("title")) else 0)), True


# How tall a small player draws a card, in dp, whatever its width. The grid gives most of them more,
# which would leave the bottom of each screen empty. These and the numbers below are measured from the
# pixels of terrazzo-wall-desktop at 1 px a dp, each kind of card above two tiles, in Roboto and in the
# plain font that older firmware has: the taller of the two, in the card's tallest state.
DRAWN_HEIGHTS = {
    "tile": 52,
    "button": 88,
    "entity": 48,
    "sensor": 56,
    "gauge": 174,
    # With its buttons, which it has while it's on: a screen's cards stay where they are.
    "light": 279,
    "humidifier": 279,
    "thermostat": 279,
    # Playing, with its title and its progress.
    "media-control": 143,
    # Without a forecast, which Home Assistant's states don't have.
    "weather-forecast": 138,
    "heading": 42,
    "custom:ha-bambulab-print_status-card": 63,
    "custom:ha-bambulab-ams-card": 117,
    "custom:ha-bambulab-spool-card": 71,
}
# How much taller each is with text of twice the size: only its lines of text grow, so a dial hardly
# does. Measured in the same way, at a font scale of 4/3.
TEXT_GROWTH = {
    "tile": 36,
    "button": 18,
    "entity": 0,
    "sensor": 32,
    "gauge": 18,
    "light": 15,
    "humidifier": 15,
    "thermostat": 15,
    "media-control": 44,
    "weather-forecast": 60,
    "heading": 12,
    "custom:ha-bambulab-print_status-card": 38,
    "custom:ha-bambulab-ams-card": 55,
    "custom:ha-bambulab-spool-card": 60,
}
# An entities or glance card, or a text: what is around its rows, and what a title adds.
CARD_PADDING = 20
CARD_TITLE = 26
TITLE_GROWTH = 18
ENTITY_ROW = 48
# Around the rows of an entities card: a select's row is a little taller than the others.
ENTITIES_PADDING = 24
GLANCE_ROW = 74
GLANCE_GROWTH = 32
# About how wide a cell of a glance is with its name: fewer of them go in a narrow card's row.
GLANCE_CELL = 90
# A history graph: what is around its rows and above them, and a row's line of words and its graph.
GRAPH_FRAME = 35
GRAPH_ROW = 67
GRAPH_GROWTH = 32
# A text's lines, which are Roboto's (the plain font's are 14), and its letters, which are the plain
# font's: Roboto's are about 7 wide.
TEXT_LINE = 17.6
TEXT_LETTER = 8


# The narrowest a grid makes a card, in dp: too narrow for its `columns` of them, it has fewer to a row. As the
# design server does (`gridMinCellWidthDp`, and `HaGridLayout.plan`, whose narrow rows are made for
# [GRID_NARROW]).
GRID_CELLS = {"button": 80, "entity": 120, "tile": 140, "picture": 140, "picture-entity": 140, "picture-glance": 140}
GRID_CELL = 240
GRID_NARROW = 288


def cards_across(card, width=None):
    """How many cards [card] draws side by side in [width] dp: a horizontal stack all of them, a vertical one each on
    its own, a grid its `columns` where they fit. None for a card that isn't one of these."""
    children = [unwrap(c) for c in card.get("cards") if isinstance(c, dict)] if isinstance(card.get("cards"), list) else []
    kind = card.get("type")
    if not children or kind not in ("horizontal-stack", "vertical-stack", "grid"):
        return None
    if kind != "grid":
        return len(children) if kind == "horizontal-stack" else 1
    columns = max(1, _int(card.get("columns"), 3))
    if not width:
        return columns
    # A picture, a square button and a design of one's own stay as wide as a column, however few they are.
    if not any(_keeps_column(card, child) for child in children):
        columns = min(columns, len(children))
    least = max(1 if placed_design(child) else GRID_CELLS.get(_text(child.get("type")), GRID_CELL) for child in children)
    needed = columns * (least + ROW_GAP) - ROW_GAP
    if columns == 1 or width >= needed:
        return columns
    return max(1, min(columns - 1, (min(GRID_NARROW, needed - 1) + ROW_GAP) // (least + ROW_GAP)))


def _keeps_column(grid, child):
    """Whether [child] is as wide as a column of [grid] in a row with fewer cards too."""
    kind = _text(child.get("type")) or ""
    return bool(placed_design(child)) or kind.startswith("picture") or (kind == "button" and grid.get("square") is not False)


def drawn_height(card, width=None, font_scale=1):
    """About how tall [card] is drawn on a small player, in dp, in a column [width] dp wide, with text
    [font_scale] times its size. Where it isn't known, as tall as its rows on the grid."""
    if own := own_columns(card, width):
        return own[1]
    larger = max(0, font_scale - 1)
    kind = card.get("type")
    if kind == SIZED_CARD:
        return card["height"]
    if kind == CONDITIONAL_CARD and isinstance(card.get("card"), dict):
        return drawn_height(unwrap(card["card"]), width, font_scale)
    title = CARD_TITLE + TITLE_GROWTH * larger if _text(card.get("title")) else 0
    if kind in DRAWN_HEIGHTS:
        return math.ceil(DRAWN_HEIGHTS[kind] + TEXT_GROWTH[kind] * larger)
    if kind == "picture-entity" and width:
        return math.ceil(width / PICTURE_ASPECT)
    if kind == "entities":
        return math.ceil(ENTITIES_PADDING + title) + ENTITY_ROW * len(slot_entries(card) or [])
    if kind == "glance":
        columns = _int(card.get("columns"), 5)
        if width:
            columns = max(1, min(columns, int((width - CARD_PADDING) // (GLANCE_CELL * (1 + larger)))))
        rows = -(-len(slot_entries(card) or []) // columns)
        return math.ceil(CARD_PADDING + title + (GLANCE_ROW + GLANCE_GROWTH * larger) * rows)
    if kind == "history-graph":
        return math.ceil(GRAPH_FRAME + title + (GRAPH_ROW + GRAPH_GROWTH * larger) * max(1, len(slot_entries(card) or [])))
    if kind == "markdown" and width and _text(card.get("content")):
        letters = max(1, int((width - CARD_PADDING) // (TEXT_LETTER * (1 + larger))))
        lines = sum(max(1, len(textwrap.wrap(line, letters))) for line in _plain_text(card["content"]).splitlines())
        return CARD_PADDING + math.ceil(title + TEXT_LINE * (1 + larger) * lines)
    children = card.get("cards")
    children = [unwrap(c) for c in children if isinstance(c, dict)] if isinstance(children, list) else []
    if across := cards_across(card, width):
        share = width and (width - ROW_GAP * (across - 1)) // across
        heights = [drawn_height(c, share, font_scale) for c in children]
        rows = [max(heights[i : i + across]) for i in range(0, len(heights), across)]
        return math.ceil(title) + sum(rows) + ROW_GAP * (len(rows) - 1)
    return grid_height(card_size(card)[1])


def grid_height(rows):
    """How tall [rows] rows of the grid are, in dp."""
    return rows * (ROW_HEIGHT + ROW_GAP) - ROW_GAP


def _container_rows(card):
    """The rows a grid or stack's children take, or None for another card."""
    children = [c for c in card.get("cards") or [] if isinstance(c, dict)] if isinstance(card.get("cards"), list) else None
    if not children:
        return None
    heights = [card_size(unwrap(c))[1] for c in children]
    title = 1 if _text(card.get("title")) else 0
    kind = card.get("type")
    if kind == "horizontal-stack":
        return title + max(heights)
    if kind == "grid":
        columns = _int(card.get("columns"), 3)
        rows = [max(heights[i : i + columns]) for i in range(0, len(heights), columns)]
        return title + sum(rows)
    if kind == "vertical-stack":
        return title + sum(heights)
    return None


def pack(sizes, columns=GRID_COLUMNS):
    """Shelf-pack (w, h) boxes left to right, wrapping when a box doesn't fit: their (x, y)."""
    out = []
    x = y = shelf = 0
    for w, h in sizes:
        if x + w > columns:
            x, y, shelf = 0, y + shelf, 0
        out.append((x, y))
        x += w
        shelf = max(shelf, h)
    return out


def _cards_json(url_path, view_index, section_index, cards):
    """[cards] (a view's or section's, as configured) packed on the grid; each id names the card's
    index in [cards] as configured, so a skipped entry never moves another card's id."""
    indexed = [
        (i, unwrap(c)) for i, c in enumerate(cards if isinstance(cards, list) else []) if isinstance(c, dict)
    ]
    sizes = [card_size(c) for _, c in indexed]
    out = []
    for (index, card), (w, h, auto), (x, y) in zip(indexed, sizes, pack([(w, h) for w, h, _ in sizes])):
        cid = card_id(view_index, index, section_index)
        entry = {
            "id": cid,
            "type": _text(card.get("type")) or "",
            "x": x,
            "y": y,
            "w": w,
            "h": h,
            "auto_height": auto,
            "entities": entity_ids(card),
            "card": f"{API}/cards/{url_path}/{cid}",
        }
        entry.update(wrapper_meta(card))
        out.append(entry)
    return out


def layout(config, url_path):
    """[config] (a dashboard's Lovelace config) as a primitive grid for a wall display."""
    path = url_path or DEFAULT_DASHBOARD
    views = []
    for vi, view in enumerate(_views(config)):
        if not isinstance(view, dict):
            continue
        view_type = _text(view.get("type")) or ("sections" if "sections" in view else "masonry")
        sections = []
        if isinstance(view.get("sections"), list):
            for si, section in enumerate(view["sections"]):
                if not isinstance(section, dict):
                    continue
                span = _int(section.get("column_span"), 1)
                sections.append(
                    {
                        "title": _section_title(section),
                        "column_span": span,
                        "cards": _cards_json(path, vi, si, section.get("cards")),
                    }
                )
        if isinstance(view.get("cards"), list) and view["cards"]:
            # A masonry or panel view: one section, cards full width in order (panel: the first).
            cards = view["cards"][:1] if view_type == "panel" else view["cards"]
            section = {"title": None, "column_span": 1, "cards": _cards_json(path, vi, None, cards)}
            for card in section["cards"]:
                if view_type != "sections":
                    card["x"], card["w"] = 0, GRID_COLUMNS
            y = 0
            for card in section["cards"]:
                if view_type != "sections":
                    card["y"] = y
                    y += card["h"]
            sections.insert(0, section)
        views.append(
            {
                "index": vi,
                "path": _text(view.get("path")) or str(vi),
                "title": _text(view.get("title")) or f"View {vi + 1}",
                "icon": _text(view.get("icon")),
                "type": view_type,
                # Without a tab in Home Assistant: a tap goes there, paging doesn't.
                "subview": view.get("subview") is True or view.get("visible") is False,
                "max_columns": _int(view.get("max_columns"), 4),
                **({"side_by_side": True} if view.get(BESIDE) is True else {}),
                "sections": sections,
            }
        )
    return {
        "dashboard": path,
        "title": _text(config.get("title")) if isinstance(config, dict) else None,
        "etag": config_etag(config),
        "grid": {"columns": GRID_COLUMNS, "row_height": ROW_HEIGHT, "gap": ROW_GAP},
        "views": views,
        "values": f"{API}/values/{path}",
        "actions": f"{API}/actions/{path}",
    }


def titled_sections(config):
    """[config] with each section's own title as the heading card that Home Assistant draws for it,
    and the card in a view's header as a first section across the view. Every request for a dashboard has to go through this, since it moves the ids of the cards after
    it. A section that starts with a heading keeps that one alone."""
    views = config.get("views") if isinstance(config, dict) else None
    if not isinstance(views, list):
        return config

    def titled(section):
        if not isinstance(section, dict) or not _text(section.get("title")):
            return section
        cards = section.get("cards") if isinstance(section.get("cards"), list) else []
        if cards and isinstance(cards[0], dict) and cards[0].get("type") == "heading":
            return section
        return {**section, "cards": [{"type": "heading", "heading": section["title"]}, *cards]}

    def headed(view):
        header = view.get("header")
        card = header.get("card") if isinstance(header, dict) else None
        if not isinstance(card, dict):
            return []
        return [{"column_span": _int(view.get("max_columns"), 4), "cards": [card]}]

    return {
        **config,
        "views": [
            {**view, "sections": headed(view) + [titled(section) for section in view["sections"]]}
            if isinstance(view, dict) and isinstance(view.get("sections"), list)
            else view
            for view in views
        ],
    }


def left_out(layout_json, view, skip):
    """The cards of view [view] that no screen has, because there is no design for them: those in
    [skip], each with its id and type."""
    return [
        {"id": card["id"], "type": card["type"]}
        for found in layout_json["views"]
        if found["index"] == view
        for section in found["sections"]
        for card in section["cards"]
        if card["id"] in skip
    ]


def _section_title(section):
    """A section's heading: its own title, or a leading heading card's."""
    if _text(section.get("title")):
        return section["title"]
    cards = section.get("cards") if isinstance(section.get("cards"), list) else []
    first = cards[0] if cards and isinstance(cards[0], dict) else {}
    return _text(first.get("heading")) if first.get("type") == "heading" else None


# ---------------------------------------------------------------------------------------------
# Screens: a panel that shows a view a screen at a time. Each screen is a run of the view's cards,
# in order, drawn as one document: a vertical stack of its shelves (the cards side by side on one
# row of a section, a horizontal stack when there are several).
# ---------------------------------------------------------------------------------------------

# Whether a screen stacks several cards (else each card with entities is a screen of its own), for
# a player too slow to draw a stack of them in time. A screen is filled by its rows;
# SCREEN_ENTITIES only bounds a screen of small cards.
STACK_SCREENS = True
SCREEN_ENTITIES = 12

# `v<view>.p<first>-<last>`, then `x<index>` for each card between them it leaves out, then
# `c<columns>` when its view's sections stand side by side in that many columns. Then it says where
# its cards are: from each `b<index>` on in column `k<column>`, or from `w<index>` on across all. An
# `h` after the column puts them as far down as if they had a heading.
# Or `r<rows>s<part>`: its last card is a list too long for a screen, and this is that part of it,
# with so many rows a column. With a `t<index>` after it, the cards from there on are below the list.
SCREEN_ID = re.compile(
    r"^v(\d{1,4})\.p(\d{1,4})-(\d{1,4})((?:x\d{1,4})*)(?:c(\d{1,2})((?:b\d{1,4}k\d{1,2}h?|w\d{1,4})*))?"
    r"(?:r(\d{1,3})s(\d{1,3})(?:t(\d{1,4}))?)?$"
)
_PLACE = re.compile(r"b(\d+)k(\d+)(h?)|w(\d+)")

# Home Assistant's sections view: a section column is at least this wide, with this gap between
# columns (`--column-min-width`, `--column-gap`), and a view holds at most its `max_columns`.
SECTION_MIN_WIDTH = 320
SECTION_GAP = 32


def section_columns(view, width):
    """How many section columns view [view] (from the layout) has on a screen [width] dp wide, as
    Home Assistant's sections view lays them out: 1 for another view, or no width."""
    if view.get("type") != "sections" or not width:
        return 1
    fit = (int(width) + SECTION_GAP) // (SECTION_MIN_WIDTH + SECTION_GAP)
    return max(1, min(_int(view.get("max_columns"), 4), fit))


def _flow_sections(view, columns):
    """[view]'s sections (from the layout) with each spanning k > 1 of [columns] holding its
    full-width cards k to a row: a wide section's picture beside its tiles, where Home Assistant
    would stack them across a screen meant for more columns. Headings still go across, and cards
    already narrower than the section keep their size. Changes the cards' places in place."""
    for section in view["sections"]:
        k = min(columns, section.get("column_span", 1))
        if k < 2 or not section["cards"]:
            continue
        sizes = [
            (card["w"] if card["w"] < GRID_COLUMNS or card["type"] == "heading" else GRID_COLUMNS // k, card["h"])
            for card in section["cards"]
        ]
        for card, (w, _), (x, y) in zip(section["cards"], sizes, pack(sizes)):
            card["x"], card["y"], card["w"] = x, y, w


def _section_shelves(cards, members, skip):
    """The shelves (card indexes on one row) of a section's cards [members] (indexes into
    [cards]) but those in [skip]: [(height in dp, [index, ...])]."""
    out = []
    for shelf in _shelves([cards[i] for i in members]):
        shelf = [members[k] for k in shelf if cards[members[k]]["id"] not in skip]
        if shelf:
            out.append((max(cards[i]["drawn"] for i in shelf), shelf))
    return out


def _shelves(cards):
    """[cards] (a view's, in order, from the layout) grouped into shelves: runs of indexes in one
    section on one row."""
    out = []
    last = None
    for i, card in enumerate(cards):
        key = (card["id"].rsplit(".c", 1)[0], card["y"])
        if out and key == last:
            out[-1].append(i)
        else:
            out.append([i])
        last = key
    return out


def screen_rows(height):
    """How many grid rows fit a screen [height] dp tall."""
    return max(1, (int(height) + ROW_GAP) // (ROW_HEIGHT + ROW_GAP))


# How far down a step goes, as a share of the screen: the rest of the screen shows again at its
# top, so moving through a view reads as one page. Steps land between rows of cards.
SCROLL_STEP = 0.8
# A step shorter than this share of the screen isn't worth it: the next screen starts clean.
SCROLL_MIN = 0.5


def _windows(cards, run, rows):
    """[run]'s shelves (each a list of card indexes, a run with no card set apart between) as
    screens: each as many shelves as fit [rows] (and SCREEN_ENTITIES), the next
    starting about SCROLL_STEP of a screen further down, at a shelf, so the last of one screen is
    the top of the next. A heading starts a screen with its cards rather than ending one. A shelf's
    rows are its tallest card's."""

    def h(shelf):
        return max(cards[i]["h"] for i in shelf)

    def n(shelf):
        return sum(len(cards[i]["entities"]) for i in shelf)

    def heading(shelf):
        return all(cards[i]["type"] == "heading" for i in shelf)

    def fill(start):
        """(end, tops): the screen from shelf [start] is run[start:end]; tops[k] is how far down
        run[start + k] sits."""
        used, entities, end, tops = 0, 0, start, []
        while end < len(run):
            if end > start and (used + h(run[end]) > rows or entities + n(run[end]) > SCREEN_ENTITIES):
                break
            tops.append(used)
            used += h(run[end])
            entities += n(run[end])
            end += 1
        # A heading doesn't end a screen with more to come: it starts the next.
        while end - start > 1 and end < len(run) and heading(run[end - 1]):
            end -= 1
            tops.pop()
        return end, tops

    pages, start = [], 0
    while start < len(run):
        end, tops = fill(start)
        pages.append(run[start:end])
        if end >= len(run):
            break
        # The shelf nearest a step down that still lets the next screen show something new. When
        # the rows fall so that a step would be under half a screen (a tall card), a clean page.
        nxt = end
        for k in range(start + 1, end):
            if SCROLL_MIN * rows <= tops[k - start] <= SCROLL_STEP * rows:
                nxt = k
        while nxt < end and fill(nxt)[0] <= end:
            nxt += 1
        if nxt - 1 > start and heading(run[nxt - 1]) and fill(nxt - 1)[0] > end:
            nxt -= 1  # its heading with it
        start = nxt
    # A run's last screen doesn't end on a heading: what it heads is set apart, or there's none.
    if pages:
        while len(pages[-1]) > 1 and heading(pages[-1][-1]):
            pages[-1] = pages[-1][:-1]
    return [[i for shelf in page for i in shelf] for page in pages]


def _long_lists(view, cards, height, columns, config, font_scale):
    """The entities cards of [cards] too long for a screen [height] dp tall: index → (the index of
    the heading right above it or itself, the ids of the screens it takes). Each screen has as many
    of its rows as fit, in [columns] side by side."""
    out = {}
    for i, card in enumerate(cards):
        found = find_card(config, card["id"]) if config is not None and card["type"] == "entities" else None
        if found is None or drawn_height(found, None, font_scale) <= height:
            continue
        above = cards[i - 1] if i else None
        is_headed = above is not None and above["type"] == "heading" and _section_of(above) == _section_of(card)
        first = i - 1 if is_headed else i
        room = height - drawn_height({**found, "entities": []}, None, font_scale)
        if is_headed:
            room -= drawn_height({"type": "heading"}, None, font_scale) + ROW_GAP
        rows = max(1, int(room // ENTITY_ROW))
        parts = -(-len(found["entities"]) // (rows * columns))
        if parts == 1:  # Columns as even as they get, which leaves the most room below.
            rows = -(-len(found["entities"]) // columns)
        out[i] = first, [f"v{view['index']}.p{first}-{i}c{columns}r{rows}s{part}" for part in range(parts)]
    return out


def _below_list(cards, first, at, config, font_scale, height, columns, alone, skip):
    """What is left of its section after the list [at] (under the heading [first], or itself), if all
    of it fits below that on a screen [height] dp tall: the indexes of [cards]. Else none."""
    section = cards[at]["section"]
    after = [i for i in range(at + 1, len(cards)) if cards[i]["section"] == section]
    if any(cards[i]["id"] in alone or cards[i]["type"] == "entities" for i in after):
        return []
    shelves = _section_shelves(cards, after, skip)
    members = [i for _, shelf in shelves for i in shelf]
    if not members or cards[members[-1]]["type"] == "heading":
        return []
    found = find_card(config, cards[at]["id"])
    rows = -(-len(found["entities"]) // columns)
    tall = drawn_height({**found, "entities": found["entities"][:rows]}, None, font_scale)
    tall += sum(cards[i]["drawn"] + ROW_GAP for i in range(first, at))
    tall += sum(h + ROW_GAP for h, _ in shelves)
    count = sum(len(cards[i]["entities"]) for i in [at, *members])
    return members if tall <= height and count <= SCREEN_ENTITIES * columns else []


def _section_of(card):
    return card["id"].rsplit(".c", 1)[0]


def _list_part(config, picked, columns, rows, part, below=()):
    """The stack that draws part [part] of the list that ends [picked] (cards from the layout), under
    the headings before it: [columns] side by side with [rows] rows each, and the cards [below]."""
    *above, card = [find_card(config, card["id"]) for card in picked]
    entries = card.get("entities")
    if card.get("type") != "entities" or not isinstance(entries, list) or not 0 < rows or columns < 1:
        raise WallError(404, "Not a list")
    first = part * rows * columns
    if first >= len(entries):
        raise WallError(404, f"The list has no part {part}")
    cells = []
    for at in range(first, first + rows * columns, rows):
        shown = entries[at : at + rows]
        # The title once, at the top; its place is kept beside it, so rows line up.
        named = {} if at == first or not _text(card.get("title")) else {"title": " "}
        cells.append({**card, **named, "entities": shown} if shown else dict(COLUMN_SPACER))
    row = cells[0] if columns == 1 else {"type": "horizontal-stack", "cards": cells}
    under = _stack(config, below) if below else {"type": "vertical-stack", "cards": []}
    under = under["cards"] if under["type"] == "vertical-stack" else [under]
    return {"type": "vertical-stack", "cards": [*above, row, *under]}


def screens(layout_json, height, apart=frozenset(), skip=frozenset(), width=None, config=None, font_scale=1, texts=None,
            rich=frozenset(), facts=None, style=None, alike=frozenset()):
    """[layout_json] with each view's `screens`: its cards packed, in order, into screens of
    [height] dp that overlap ([_windows]): each step down is about SCROLL_STEP of a screen, to the
    nearest row of cards. A shelf taller than the screen has one to itself; a heading never ends
    a screen with more to come. Card ids in [apart] don't draw inside a stack: each is a screen of
    its own, and the screens around it stop and start at it. Those in [skip] have no design at
    all and are left out (a screen's id names what it leaves out). A screen of headings alone has
    nothing to show, and is left out too.

    A screen [width] dp wide, with [config], is instead filled by how tall its cards are drawn, and
    no screen overlaps another ([_column_screens]). It holds a sections view's sections side by
    side, in as many columns as Home Assistant would give it ([section_columns]): a section is laid out for a column, as its
    cards were made for, not stretched across the screen. Each is filled with whole sections. The
    cards set [apart] don't change the columns of the others. [config], the dashboard's, is what the cards'
    heights come from, and [font_scale] makes them taller: without it, they are the grid's. [texts]
    has the cards with a template by id, their texts rendered: a template's own length says nothing
    of its text's. And those with a card in them that may hide ([may_hide_some]), as they show now.

    A view with a card in [rich] (ids) has its screens filled instead ([_rich_screens]), with what is known
    of its entities ([facts], [entity_facts] by entity id). So has a view of sections on a screen with room
    for one section but for two cards side by side, with each card as tall as it comes. [style] is the card
    style, which may frame its text ([RICH_FRAME]). Those in [alike] ([alike]) can't share a screen with a card
    that draws the same of a printer: filled screens keep them from each other, the others set them apart."""
    one_each = apart | alike
    rows = screen_rows(height)
    frame = RICH_FRAME if style == "lcd" else 1
    for view in layout_json["views"]:
        columns = section_columns(view, width)
        if width and config is not None and STACK_SCREENS:
            in_view = rich.intersection(view_card_ids({"views": [view]}))
            if in_view or (columns == 1 and view["type"] == "sections" and width >= 2 * RICH_COLUMN + ROW_GAP):
                text = min(font_scale, RICH_FONT_SCALE) if in_view else font_scale
                _rich_screens(view, int(height), int(width), apart, skip, config, text, texts or {}, rich, facts or {}, frame)
                continue
        if (columns > 1 or (width and config is not None)) and STACK_SCREENS:
            _place_heights(view, columns, width, config, font_scale, texts or {})
            _column_screens(view, int(height), columns, one_each, skip, config, font_scale)
            continue
        cards = [card for section in view["sections"] for card in section["cards"]]
        long = _long_lists(view, cards, height, 1, config, font_scale)
        if not STACK_SCREENS:
            # A card a screen; a heading or text with no entities has nothing to show alone.
            view["screens"] = [
                {"id": f"v{view['index']}.p{i}-{i}", "cards": [card["id"]]}
                for i, card in enumerate(cards)
                if card["entities"] and card["id"] not in skip
            ]
            continue
        pages, run = [], []
        for shelf in _shelves(cards):
            shelf = [i for i in shelf if cards[i]["id"] not in skip]
            if not shelf:
                continue
            if len(shelf) == 1 and shelf[0] in long and cards[shelf[0]]["id"] not in one_each:
                first, ids = long[shelf[0]]
                if run and first != shelf[0]:
                    run.pop()
                pages += _windows(cards, run, rows)
                run = []
                pages += [[(sid, first, shelf[0])] for sid in ids]
                continue
            if any(cards[i]["id"] in one_each for i in shelf):
                pages += _windows(cards, run, rows)
                run = []
                # Each card left on the shelf alone: side by side they'd skip the one between.
                pages += [[i] for i in shelf]
                continue
            run.append(shelf)
        pages += _windows(cards, run, rows)
        pages = [
            p for p in pages if any(isinstance(i, tuple) or cards[i]["type"] != "heading" for i in p)
        ]
        view["screens"] = [
            _list_screen(cards, *page[0])
            if isinstance(page[0], tuple)
            else {
                "id": f"v{view['index']}.p{page[0]}-{page[-1]}"
                + "".join(f"x{i}" for i in range(page[0], page[-1]) if i not in page),
                "cards": [cards[i]["id"] for i in page],
            }
            for page in pages
        ]
    return layout_json


def _with_below(cards, screen, first, at, below):
    """[screen], a list's (cards [first] to [at]), with the cards [below] under it."""
    head, places = screen["id"].split("c", 1)
    head = head.replace(f"-{at}", f"-{below[-1]}")
    head += "".join(f"x{i}" for i in range(at + 1, below[-1]) if i not in below)
    return {"id": f"{head}c{places}t{below[0]}", "cards": [*screen["cards"], *(cards[i]["id"] for i in below)]}


def _list_screen(cards, sid, first, last):
    return {"id": sid, "cards": [cards[i]["id"] for i in range(first, last + 1)]}


def _left_headings(view, gone):
    """The ids of [view]'s headings with nothing left to head: every card up to the next heading
    is in [gone]."""
    out = set()
    for section in view["sections"]:
        heading, headed = None, []
        for card in [*section["cards"], None]:
            if card is not None and card["type"] != "heading":
                headed.append(card["id"])
                continue
            if heading is not None and headed and gone.issuperset(headed):
                out.add(heading)
            heading, headed = card and card["id"], []
    return out


def _place_heights(view, columns, width, config, font_scale, texts):
    """Lays [view]'s wide sections out for [columns], and notes how tall each card is drawn there
    (`drawn`), with its [texts] where it has a template."""
    _flow_sections(view, columns)
    column = (width - ROW_GAP * (columns - 1)) / columns
    for section in view["sections"]:
        across = width if section.get("column_span", 1) > 1 else column
        for card in section["cards"]:
            if config is None:
                card["drawn"] = grid_height(card["h"])
                continue
            share = int((across + ROW_GAP) * card["w"] / GRID_COLUMNS - ROW_GAP)
            card["drawn"] = drawn_height(texts.get(card["id"]) or find_card(config, card["id"]), share, font_scale)


# A section too tall for what is left below a header is cut to start there, when that is at least
# this share of the screen.
HEADER_ROOM = 0.6


def _parts(cards, shelves, height, most):
    """A section's [shelves] as they are where they fit [height] dp and show no more than [most]
    entities, else cut into parts that do ([(height, [index, ...])]). A heading goes with the shelf after it, or not at all where the two
    don't fit together."""

    def total(some):
        return sum(h for h, _ in some) + ROW_GAP * (len(some) - 1)

    def count(some):
        return sum(len(cards[i]["entities"]) for _, shelf in some for i in shelf)

    parts, part, headings = [], [], []
    for shelf in shelves:
        if all(cards[i]["type"] == "heading" for i in shelf[1]):
            headings.append(shelf)
            continue
        longer = part + headings + [shelf]
        if part and (total(longer) > height or count(longer) > most):
            parts.append(part)
            part = []
        part = part + (headings if total(part + headings + [shelf]) <= height else []) + [shelf]
        headings = []
    if part:
        parts.append(part)
    return [(total(part), [i for _, shelf in part for i in shelf]) for part in parts]


def _column_screens(view, height, columns, apart, skip, config=None, font_scale=1):
    """[view]'s screens with its sections in [columns] side by side: each section, in order, whole
    in the first column with room for it, or at the top of the next screen. A view that is
    `side_by_side` starts each in the column after the last one's. One taller than a
    screen is cut ([_parts]), and its parts run on from column to column. One spanning columns
    goes across the screen, below what is there. A card in [apart] has a screen of its own after
    those of its section, and so has a list too long for one ([_long_lists])."""
    alone = {
        card["id"] for section in view["sections"] for card in section["cards"] if card["id"] in apart
    } - set(skip)
    placed = [card for section in view["sections"] for card in section["cards"]]
    long = {
        i: found
        for i, found in _long_lists(view, placed, height, columns, config, font_scale).items()
        if placed[i]["id"] not in alone and placed[i]["id"] not in skip
    }
    cards = [
        dict(card, section=si) for si, section in enumerate(view["sections"]) for card in section["cards"]
    ]
    below = {
        i: _below_list(cards, first, i, config, font_scale, height, columns, alone, skip)
        for i, (first, ids) in long.items()
        if len(ids) == 1
    }
    gone = alone | set(skip) | {placed[k]["id"] for i, (first, _) in long.items() for k in range(first, i + 1)}
    gone |= {placed[k]["id"] for members in below.values() for k in members}
    gone |= _left_headings(view, gone)
    # Each a list of (column or None, [index, ...]).
    pages, page = [], []
    # How far down the page each column is filled, and how many entities it shows.
    filled, entities, most = [0] * columns, 0, SCREEN_ENTITIES * columns
    for si, section in enumerate(view["sections"]):
        shelves = _section_shelves(cards, [i for i, card in enumerate(cards) if card["section"] == si], gone)
        is_wide = section.get("column_span", 1) > 1
        first = si % columns if view.get("side_by_side") else 0
        parts = _parts(cards, shelves, height, most)
        room = height - max(filled) - ROW_GAP
        if page and not is_wide and room > height * HEADER_ROOM and min(filled) == max(filled):
            # Only a header above, or the like: a section starts below it, not on the next screen.
            if parts and parts[0][0] > room:
                here = _parts(cards, shelves, room, most)[:columns]
                done = {i for _, members in here for i in members}
                rest = [shelf for shelf in shelves if not done.issuperset(shelf[1])]
                if all(tall <= room for tall, _ in here):
                    parts = here + _parts(cards, rest, height, most)
        for tall, members in parts:
            count = sum(len(cards[i]["entities"]) for i in members)

            def fits(top):
                return not top or top + ROW_GAP + tall <= height

            free = [k for k in range(first, columns) if fits(filled[k])]
            has_room = fits(max(filled)) if is_wide else bool(free)
            if page and (not has_room or entities + count > most):
                pages.append(page)
                page, filled, entities, free = [], [0] * columns, 0, [0]
            if is_wide:
                top = max(filled)
                filled = [top + (ROW_GAP if top else 0) + tall] * columns
                page.append((None, members, tall))
            else:
                first = free[0]
                filled[first] += (ROW_GAP if filled[first] else 0) + tall
                page.append((first, members, tall))
            entities += count
    if page:
        pages.append(page)
    pages = [p for p in pages if any(cards[i]["type"] != "heading" for _, part, _ in p for i in part)]
    # Each page's section and its screen, with those of a section's own after its pages.
    out = [
        (
            cards[page[0][1][0]]["section"],
            {
                "id": _column_id(view["index"], columns, [p[:2] for p in page], _lowered(page, cards, columns, height)),
                "cards": [cards[i]["id"] for _, part, _ in page for i in part],
            },
        )
        for page in pages
    ]
    for i in reversed(range(len(cards))):
        if i in long:
            own = [_list_screen(cards, sid, long[i][0], i) for sid in long[i][1]]
            if below.get(i):
                own = [_with_below(cards, own[0], long[i][0], i, below[i])]
        elif cards[i]["id"] in alone:
            own = [{"id": _column_id(view["index"], columns, [(0, [i])]), "cards": [cards[i]["id"]]}]
        else:
            continue
        section = cards[i]["section"]
        before = [k for k, (si, _) in enumerate(out) if si <= section]
        at = before[-1] + 1 if before else 0
        out[at:at] = [(section, screen) for screen in own]
    view["screens"] = [screen for _, screen in out]


def _lowered(page, cards, columns, height):
    """The first cards of [page]'s parts ((column or None, [index, ...], height)) that run on from
    the column before, where that began with the section's heading: they start as far down as the
    cards under it, where the screen has room."""
    out, top, filled = set(), [], [0] * columns
    for column, members, tall in page:
        across = range(columns) if column is None else [column]
        start = max(filled[k] for k in across)
        top.append(start)
        for k in across:
            filled[k] = start + (ROW_GAP if start else 0) + tall
    for n, (column, members, _) in enumerate(page[1:], 1):
        before, first = page[n - 1], members[0]
        if (
            None not in (column, before[0])
            and column != before[0]
            and top[n] == top[n - 1]
            and cards[first]["section"] == cards[before[1][0]]["section"]
            and cards[first]["type"] != "heading"
            and cards[before[1][0]]["type"] == "heading"
            and all(later[0] is not None for later in page[n:])
            and filled[column] + ROW_GAP + cards[before[1][0]]["drawn"] <= height
        ):
            out.add(first)
    return out


def _column_id(view, columns, page, lowered=()):
    """The id of the screen with [page]'s parts, in order: (column or None, [index, ...]). Those that
    start with a card in [lowered] are as far down as below a heading."""
    members = [i for _, part in page for i in part]
    out = f"v{view}.p{members[0]}-{members[-1]}"
    out += "".join(f"x{i}" for i in range(members[0], members[-1]) if i not in members) + f"c{columns}"
    if len(members) == 1:
        return out  # A card on its own takes the screen.
    last = object()
    for column, part in page:
        if column is None:
            out += f"w{part[0]}"
        elif column != last:
            out += f"b{part[0]}k{column}" + ("h" if part[0] in lowered else "")
        last = column
    return out


def screen_range(cid):
    """(view, first, last) of screen id [cid], or None."""
    if rich := RICH_ID.match(cid or ""):
        at = _rich_indexes(rich)
        return int(rich.group(1)), min(at), max(at)
    match = SCREEN_ID.match(cid or "")
    return tuple(int(g) for g in match.groups()[:3]) if match else None


def screen_left_out(cid):
    """The indexes screen id [cid] leaves out of its run."""
    if rich := RICH_ID.match(cid or ""):
        at = set(_rich_indexes(rich))
        return set(range(min(at), max(at) + 1)) - at
    match = SCREEN_ID.match(cid or "")
    return {int(i) for i in match.group(4).split("x")[1:]} if match else set()


def screen_size(cid):
    """How many cards screen [cid] holds; 0 for a card id."""
    found = screen_range(cid)
    if not found:
        return 0
    return len([i for i in range(found[1], found[2] + 1) if i not in screen_left_out(cid)])


def screen_cards(layout_json, view, first, last, left_out=frozenset()):
    """[(index, card id)] of view [view]'s cards [first]..[last], in order, but [left_out]."""
    found = [v for v in layout_json["views"] if v["index"] == view]
    cards = [card["id"] for section in found[0]["sections"] for card in section["cards"]] if found else []
    return [(i, c) for i, c in list(enumerate(cards))[first : last + 1] if i not in left_out]


# What stands in a column with nothing on a screen, so the others keep their width: a heading
# with no text draws nothing.
COLUMN_SPACER = {"type": "heading", "heading": ""}
# What takes a heading's height: a no-break space.
HEADING_SPACER = {"type": "heading", "heading": "\u00a0"}


def _stack(config, picked):
    """[picked] (cards from the layout, in order) as their shelves: one card as it is, else a
    vertical stack of shelves, a shelf of several a horizontal stack."""
    rows = []
    for shelf in _shelves(picked):
        configs = [find_card(config, picked[i]["id"]) for i in shelf]
        rows.append(configs[0] if len(configs) == 1 else {"type": "horizontal-stack", "cards": configs})
    return rows[0] if len(rows) == 1 else {"type": "vertical-stack", "cards": rows}


def screen_card(config, cid):
    """The vertical stack screen [cid] (`v<view>.p<first>-<last>`, less any `x<index>`, then any
    `c<columns>` and places) draws, or None when [cid] isn't a screen id. Raises WallError(404) for
    one that names no cards. Columns side by side are a horizontal stack of each one's cards."""
    if rich := RICH_ID.match(cid or ""):
        return _rich_card(config, cid, rich)
    match = SCREEN_ID.match(cid or "")
    if not match:
        return None
    view, first, last = screen_range(cid)
    left_out = screen_left_out(cid)
    columns = int(match.group(5) or 1)
    found = [v for v in layout(config, None)["views"] if v["index"] == view]
    cards = [card for section in found[0]["sections"] for card in section["cards"]] if found else []
    if (
        not cards
        or first > last
        or last >= len(cards)
        or any(not first < i < last for i in left_out)
    ):
        raise WallError(404, f"No screen {cid}")
    if columns > 1:
        _flow_sections(found[0], columns)  # the same places the screens were packed with
    picked = [card for i, card in enumerate(cards[first : last + 1], first) if i not in left_out]
    if match.group(7):
        at = int(match.group(9) or last + 1)
        listed = [card for i, card in enumerate(cards[first:at], first) if i not in left_out]
        if not listed:
            raise WallError(404, f"No screen {cid}")
        return _list_part(config, listed, columns, int(match.group(7)), int(match.group(8)), picked[len(listed):])
    if len(picked) == 1:
        return find_card(config, picked[0]["id"])  # A card on its own: no stack to fit in.
    placed = _PLACE.findall(match.group(6) or "")
    places = [(int(start or wide), column and int(column)) for start, column, _, wide in placed]
    lowered = {int(start) for start, _, is_low, _ in placed if is_low}
    if not places:
        stack = _stack(config, picked)
        return stack if stack["type"] == "vertical-stack" else {"type": "vertical-stack", "cards": [stack]}
    if any(column != "" and column >= columns for _, column in places):
        raise WallError(404, f"No screen {cid}")
    # The screen from the top: what goes across it, and columns side by side.
    bands, low = [], set()
    for i, card in [(i, c) for i, c in enumerate(cards[first : last + 1], first) if i not in left_out]:
        column = next((k for start, k in reversed(places) if start <= i), places[0][1])
        if not bands or (column == "") != isinstance(bands[-1], list):
            bands.append([] if column == "" else {})
        (bands[-1] if column == "" else bands[-1].setdefault(column, [])).append(card)
        if i in lowered:
            low.add((len(bands) - 1, column))
    rows = []
    for at, band in enumerate(bands):
        if isinstance(band, list):
            stack = _stack(config, band)
            rows.extend(stack["cards"] if stack["type"] == "vertical-stack" else [stack])
            continue
        # Every column, so each keeps its share of the width, empty ones too.
        cells = [_stack(config, band[k]) if k in band else dict(COLUMN_SPACER) for k in range(columns)]
        for k in range(columns):
            if (at, k) in low:
                below = cells[k]["cards"] if cells[k]["type"] == "vertical-stack" else [cells[k]]
                cells[k] = {"type": "vertical-stack", "cards": [dict(HEADING_SPACER), *below]}
        rows.append({"type": "horizontal-stack", "cards": cells})
    return rows[0] if len(rows) == 1 and rows[0]["type"] == "vertical-stack" else {"type": "vertical-stack", "cards": rows}


# ---------------------------------------------------------------------------------------------
# The rich layout: a screen filled with fewer, larger cards, each drawn for the place it has as it
# is in a launcher widget of that size, so that a card style's dials, meters and graphs show. A
# panel asks for it (`layout=rich`), and a dashboard, view, section or card says otherwise
# (`terrazzo_layout:`), the nearest one first.
# ---------------------------------------------------------------------------------------------

LAYOUT_KEY = "terrazzo_layout"
COMPACT, RICH = "compact", "rich"
# A card with the size it is drawn at, in dp, and the one card in it: the design server's own type
# (SizedCardConverter).
SIZED_CARD = "custom:terrazzo-sized-card"
# The narrowest column: a dial with its buttons beside it is this wide.
RICH_COLUMN = 260
# Text any larger leaves no room for a dial or a meter beside it.
RICH_FONT_SCALE = 1.15
# The cards that fill their place, and how high each is at least and at most, in dp.
_RICH_SIZES = {
    # Any lower and a dial has no room for its − and +.
    "thermostat": (156, 400),
    "humidifier": (156, 400),
    "light": (156, 400),
    "gauge": (120, 260),
    "sensor": (120, 260),
    "weather-forecast": (88, 200),
    "button": (88, 160),
    "tile": (68, 160),
    # Filled and cropped to its place, so it can be lower than its own shape.
    "picture-entity": (110, 300),
}
# A history graph in a place of its own: what is around its rows, its title, and a row with the lowest
# line it draws. Each line then grows with the place.
_RICH_GRAPH = (44, 30)
_RICH_GRAPH_ROW = 62
# How much taller than [drawn_height] a card may be in a style that frames its text (LCD): the columns here
# are filled to the bottom, where the last card would be cut off.
RICH_FRAME = 1.4
# What a tile of an entity of this domain is drawn as instead.
_RICH_DIALS = {"climate": "thermostat", "humidifier": "humidifier"}
# The type each letter of a cell in a screen's id says: a card as it is, or what it is drawn as.
_RICH_TYPES = {"c": None, "n": None, "h": None, "l": None, "t": "thermostat", "u": "humidifier", "g": "gauge", "s": "sensor"}
# `v<view>.f<width>c<columns>-` (`g` for a screen of the compact layout, whose text is as large as the panel
# asks), then `w<index>` for each card across the top, then for each other card its
# index (`j<index>` after it for one in a grid or stack), `k<column>`, a letter ([_RICH_TYPES]; `n` is as
# tall as it comes, `h` a heading, `l` a part of a list) and a number: how high it is, or for a list its
# first row times 100 and how many rows. All that the screen is made from, so that a tap finds the same one.
RICH_ID = re.compile(
    r"^v(\d{1,4})\.[fg](\d{1,5})c(\d{1,2})-((?:w\d{1,4})*(?:i\d{1,4}(?:j\d{1,4})?k\d{1,2}[cnhltugs]\d{1,6})+)$"
)
_RICH_CELL = re.compile(r"i(\d+)(?:j(\d+))?k(\d+)([cnhltugs])(\d+)")
_RICH_BAND = re.compile(r"w(\d+)")


def chosen_layout(value):
    """The layout [value] names, or None."""
    return value if value in (COMPACT, RICH) else None


def _layout_set(config, above):
    """The layout for what is in [config] (a dashboard, view, section or card), below [above]."""
    return (chosen_layout(config.get(LAYOUT_KEY)) if isinstance(config, dict) else None) or above


def rich_cards(config, panel=None):
    """The ids of the cards in a dashboard's [config] with the rich layout, on a panel set to [panel]."""
    out = set()

    def add(cards, above, view, section=None):
        for i, card in enumerate(cards if isinstance(cards, list) else []):
            layout, inner = _layout_set(card, above), card
            while isinstance(inner, dict) and isinstance(inner.get("card"), dict):
                inner = inner["card"]
                layout = _layout_set(inner, layout)
            if layout == RICH and isinstance(card, dict):
                out.add(card_id(view, i, section))

    above = _layout_set(config, chosen_layout(panel) or COMPACT)
    for vi, view in enumerate(_views(config)):
        if not isinstance(view, dict):
            continue
        in_view = _layout_set(view, above)
        add(view.get("cards"), in_view, vi)
        for si, section in enumerate(view["sections"] if isinstance(view.get("sections"), list) else []):
            if isinstance(section, dict):
                add(section.get("cards"), _layout_set(section, in_view), vi, si)
    return out


def rich_look(look):
    """[look] with the text a screen of the rich layout has."""
    player = look[3]
    if player is None or player[1] <= RICH_FONT_SCALE:
        return look
    return (*look[:3], (player[0], RICH_FONT_SCALE, *player[2:]), *look[4:])


def is_rich(cid):
    """Whether [cid] is a screen of the rich layout."""
    return RICH_ID.match(cid or "") is not None and ".f" in cid


def entity_facts(attributes, unit=None):
    """What an entity's [attributes], and its registered [unit], say of how its tile is drawn: `percent`,
    `measured`, or None where there is nothing to go by yet."""
    unit = attributes.get("unit_of_measurement") or unit
    if unit == "%":
        return "percent"
    if attributes.get("state_class") == "measurement" and unit:
        return "measured"
    return "other" if attributes.get("friendly_name") or unit else None


def charted_entities(config, rich):
    """The entities whose [entity_facts] decide how the [rich] cards of [config] are drawn."""
    out = set()
    for cid in rich:
        found = find_card(config, cid)
        for card in _rich_parts(found) or [found]:
            entity = _text(card.get("entity"))
            if card.get("type") == "tile" and entity and domain_of(entity) == "sensor":
                out.add(entity)
    return out


def _rich_indexes(match):
    """The indexes of the cards that the rich screen id [match]ed by [RICH_ID] names."""
    return [int(i) for i in _RICH_BAND.findall(match.group(4))] + [int(i) for i, *_ in _RICH_CELL.findall(match.group(4))]


def _rich_letter(card, facts):
    """How [card] is drawn in the rich layout ([_RICH_TYPES])."""
    kind = card.get("type")
    if placed_design(card) or (kind not in _RICH_SIZES and kind != "history-graph"):
        return "n"
    if kind == "tile":
        entity = _text(card.get("entity")) or ""
        if dial := _RICH_DIALS.get(domain_of(entity)):
            return next(letter for letter, drawn in _RICH_TYPES.items() if drawn == dial)
        # One that says something else than its state keeps saying it.
        if domain_of(entity) == "sensor" and "state_content" not in card:
            return {"percent": "g", "measured": "s"}.get(facts.get(entity), "c")
    return "c"


def _rich_sizes(card, letter):
    """How high [card], drawn as [letter] says, is at least and at most in a place of its own, in dp."""
    if card.get("type") == "history-graph":
        rows = max(1, len(slot_entries(card) or []))
        around = _RICH_GRAPH[0] + (_RICH_GRAPH[1] if _text(card.get("title")) else 0)
        return around + _RICH_GRAPH_ROW * rows, 400
    return _RICH_SIZES[_RICH_TYPES[letter] or card.get("type")]


def _rich_parts(card):
    """The cards of [card], a plain grid or stack, when each of them can fill a place of its own: then they
    are packed like any others, not squeezed into the width of one. Else None."""
    children = card.get("cards")
    if card.get("type") not in ("grid", "horizontal-stack", "vertical-stack") or _text(card.get("title")):
        return None
    if placed_design(card) or not isinstance(children, list) or not children:
        return None
    children = [unwrap(child) for child in children]
    if any(not isinstance(child, dict) or _rich_letter(child, {}) == "n" for child in children):
        return None
    if any(key in child for child in children for key in ("visibility", PLACED_VISIBILITY)):
        return None  # One that hides leaves its room to the others there.
    return children


def _as_drawn(card, letter):
    """[card] as the card that [letter] says: with its entity, name and actions."""
    kind = _RICH_TYPES[letter]
    if kind is None:
        return card
    out = {k: v for k, v in card.items() if k in ("entity", PLACED_VISIBILITY, "visibility") or k.endswith("_action")}
    if _text(card.get("name")):
        out["name"] = card["name"]
    if kind == "sensor":
        hours = card.get("hours_to_show")
        out["hours_to_show"] = hours if _is_hours(hours) else GRAPH_HOURS
    return {"type": kind, **out}


class _Cell(NamedTuple):
    """A card, or a part of one, that a screen of the rich layout has a place for."""
    at: int  # Its index in the view.
    part: int | None  # Its index in the grid or stack it is in.
    letter: str
    number: int  # What its id says after the letter where its height doesn't.
    group: int  # Which heading it is under.
    low: dict  # Columns on the screen → how high it is there at least, and at most.
    high: dict
    is_text: bool
    is_narrow: bool = False  # It has no more to show across the whole screen.
    kinds: tuple = ()  # What it draws of a printer: no two cards of a screen draw the same ([alike]).


# What makes one way of filling a view's screens better than another ([_rich_screens]). A screen costs 1, and each of
# these is how much of a screen it is worth to avoid it.
_COST_EMPTY = 1.2  # A screen with nothing on it: by the square of the share left empty.
_COST_UNNAMED = 0.9  # Cards without the heading they are under, where they start.
_COST_UNNAMED_REST = 0.3  # The same, when the screen before had it.
_COST_CUT = 0.12  # Cards of one heading that go on over to the next screen.
_COST_WRAPPED = 0.08  # Or over to the next column, beside the cards of another.
_COST_MIXED = 0.06  # Each heading more than there are columns.
_COST_UNEVEN = 0.1  # One column filled and another empty: by the share between them.
_COST_RAGGED = 0.15  # Cards of one heading that could stand in rows, in columns of other heights.
_COST_WIDE = 0.1  # A card stretched across the screen that has no more to show there.


def _rich_cells(cards, width, height, most, skip, apart, config, font_scale, texts, rich, facts, frame):
    """What the cards of a view come to in the rich layout: a [_Cell] for each, or for each part of one; the
    cards that have a screen of their own, as (how many cells are before it, its index, its [_halves]); and each
    heading's index, by group."""
    cells, alone, headings, group = [], [], {}, 0
    section = None
    shares = {n: (width - ROW_GAP * (n - 1)) // n for n in range(1, most + 1)}
    tallest = height - drawn_height({"type": "heading"}, None, font_scale) - ROW_GAP

    def add(at, part, card, is_rich):
        letter = _rich_letter(card, facts) if is_rich else "n"
        if letter != "n":
            least, highest = _rich_sizes(card, letter)
            least = math.ceil(least * (font_scale if letter == "c" and card["type"] != "history-graph" else 1))
            low, high = dict.fromkeys(shares, min(least, height)), dict.fromkeys(shares, highest)
        else:
            low = high = {n: drawn_height(card, share, font_scale) for n, share in shares.items()}
            if not placed_design(card):
                low = high = {n: tall if tall > height else math.ceil(min(height, tall * frame)) for n, tall in low.items()}
        own = own_columns(card, width)
        # A dial's own design across the whole screen has its dial no larger, or none.
        fills = _DIALS if own and own[0] == 1 else _RICH_SIZES.keys() - {"picture-entity"}
        is_narrow = bool(own and own[0] > 1) or card.get("type") in fills
        kinds = tuple(printer_kind(c) for c in printer_cards(card))
        cell = _Cell(at, part, letter, 0, group, low, high, card.get("type") == "markdown", is_narrow, kinds)
        if min(low.values()) > height:
            alone.append((len(cells), at, _halves(find_card(config, cards[at]["id"]), width, height, font_scale)))
        else:
            cells.append(cell)

    for i, card in enumerate(cards):
        if card["section"] != section:
            section, group = card["section"], group + 1
        if card["id"] in skip:
            continue
        if card["type"] == "heading":
            group += 1
            headings[group] = i
            continue
        if card["id"] in apart:
            alone.append((len(cells), i, _halves(find_card(config, card["id"]), width, height, font_scale)))
            continue
        found = texts.get(card["id"]) or find_card(config, card["id"])
        conditional = card["type"] == CONDITIONAL_CARD
        while found.get("type") == CONDITIONAL_CARD and isinstance(found.get("card"), dict):
            found = unwrap(found["card"])
        is_rich = card["id"] in rich and not conditional
        parts = _rich_parts(find_card(config, card["id"])) if is_rich else None
        if parts:
            for part, child in enumerate(parts):
                add(i, part, child, True)
            continue
        entries = found.get("entities")
        is_list = found.get("type") == "entities" and isinstance(entries, list)
        if is_list and not conditional and not placed_design(found):
            around = drawn_height({**found, "entities": []}, None, font_scale)
            row = ENTITY_ROW * frame
            rows = min(max(1, int((tallest - around) // row)), 99)  # Two digits in the id.
            if len(entries) > rows:
                # As even as they get, so that parts beside each other are as long.
                pieces = -(-len(entries) // rows)
                first = 0
                for piece in range(pieces):
                    count = (len(entries) - first) // (pieces - piece)
                    count += (len(entries) - first) % (pieces - piece) > 0
                    tall = dict.fromkeys(shares, math.ceil(around + row * count))
                    cells.append(_Cell(i, None, "l", first * 100 + count, group, tall, tall, False))
                    first += count
                continue
        add(i, None, found, is_rich)
    return cells, alone, headings


def _halves(card, width, height, font_scale):
    """How many of the cards of [card], a plain stack taller than the screen, go in the first of two columns to
    make it the lowest. 0 for any other card, and when it gets no lower."""
    children = card.get("cards")
    if card.get("type") != "vertical-stack" or _text(card.get("title")) or not isinstance(children, list):
        return 0
    if placed_design(card) or width < 2 * RICH_COLUMN + ROW_GAP:
        return 0

    def tall(cards, share):
        return drawn_height({"type": "vertical-stack", "cards": cards}, share, font_scale)

    lowest, half = tall(children, width), (width - ROW_GAP) // 2
    best = 0
    for first in range(1, len(children)) if lowest > height else ():
        now = max(tall(children[:first], half), tall(children[first:], half))
        if now < lowest:
            lowest, best = now, first
    return best


def _even_heights(column, across, room):
    """How high each of [column]'s cells is, [room] dp together: as equal as they can be."""
    tall = [cell.low[across] for cell in column]
    spare = room - sum(tall)
    while spare > 0:
        growing = [k for k, cell in enumerate(column) if tall[k] < cell.high[across]]
        if not growing:
            break
        lowest = min(tall[k] for k in growing)
        level = [k for k in growing if tall[k] == lowest]
        # Up to the next one's height, or the first that has its most.
        to = min([tall[k] for k in growing if tall[k] > lowest] + [column[k].high[across] for k in level])
        each = min(to - lowest, spare // len(level))
        if not each:
            tall[level[0]] += spare
            break
        for k in level:
            tall[k] += each
        spare -= each * len(level)
    return tall


def _splits(cells, across):
    """Ways to cut [cells] in order into [across] columns with something in each: where each ends. All of them for two
    columns. For more, where the headings are if there is one for each, and the one that is the most even."""
    count = len(cells)
    if across == 1:
        return [(count,)]
    if across == 2:
        return [(first, count) for first in range(1, count)]
    starts = [k for k in range(1, count) if cells[k].group != cells[k - 1].group]
    out = [(*starts, count)] if len(starts) == across - 1 else []
    heights = [cell.low[across] + ROW_GAP for cell in cells]

    def cut(most):
        """The fewest columns no higher than [most], with at least a cell for each that is left."""
        ends, used = [], 0
        for k, tall in enumerate(heights):
            if k and (used + tall > most or count - k < across - len(ends)) and len(ends) < across - 1:
                ends.append(k)
                used = 0
            used += tall
        return (*ends, count), used

    low, high = max(heights), sum(heights)
    while low < high:
        middle = (low + high) // 2
        ends, last = cut(middle)
        if last <= middle:
            high = middle
        else:
            low = middle + 1
    ends, _ = cut(low)
    if len(ends) == across and ends not in out:
        out.append(ends)
    return out


def _rich_page(cells, before, after, across, width, height, heading, headings):
    """The best screen of [cells] in [across] columns on [width] × [height] dp: (cost, band, columns), a band
    being the indexes of what goes across the top and a column a list of (cell or None for a heading, index,
    height). [heading] is how high a heading is, [before] and [after] the cells around these. None where they
    don't fit."""
    share = (width - ROW_GAP * (across - 1)) // across
    groups = list(dict.fromkeys(cell.group for cell in cells))
    best = None
    kinds = [kind for cell in cells for kind in cell.kinds]
    if len(cells) > 1 and len(set(kinds)) < len(kinds):
        return None

    def unnamed(group):
        if group not in headings:
            return 0
        return _COST_UNNAMED_REST if before is not None and before.group == group else _COST_UNNAMED

    cut = _COST_CUT if after is not None and after.group == cells[-1].group else 0
    fixed = 1 + cut + _COST_MIXED * max(0, len(groups) - across)
    top = headings.get(groups[0]) if len(groups) == 1 else None
    bands = [([], 0, 0)]
    if top is not None:
        bands.append(([top], heading + ROW_GAP, 0))
    if across > 1 and cells[0].is_text and cells[0].letter == "n" and len(cells) > across:
        # A text goes across, above what it is about.
        tall = cells[0].low[1] + ROW_GAP
        bands.append(([cells[0].at], tall, 1))
        if groups[0] in headings:
            bands.append(([headings[groups[0]], cells[0].at], tall + heading + ROW_GAP, 1))
    for band, used, taken in bands:
        rest, room = cells[taken:], height - used
        if len(rest) < across or room <= 0:
            continue
        ways = [[rest[start:end] for start, end in zip((0, *ends), ends)] for ends in _splits(rest, across)]
        if across > 1 and len(groups) == 1:
            # Row by row, as on a dashboard: the first of two ways that are as good.
            ways.insert(0, [rest[k::across] for k in range(across)])
        # What is under the heading at the top needs none of its own.
        over = groups[0] if headings.get(groups[0]) in band else None
        for way in ways:
            cost, area, columns, last, depths, rows = fixed, used * width, [], over, [], []
            if taken and over is None:
                cost += unnamed(groups[0])
            for column in way:
                least = sum(cell.low[across] for cell in column) + ROW_GAP * (len(column) - 1)
                if least > room:
                    break
                starts, seen = [], last
                for k, cell in enumerate(column):
                    if cell.group != seen:
                        starts.append(k)
                        seen = cell.group
                if columns and column[0].group == last and len(groups) > 1:
                    cost += _COST_WRAPPED
                last = seen
                named = [k for k in starts if column[k].group in headings]
                while least + len(named) * (heading + ROW_GAP) > room:
                    # The one that is missed the least goes, as one the screen before had.
                    gone = min(named, key=lambda k: unnamed(column[k].group))
                    cost += unnamed(column[gone].group)
                    named.remove(gone)
                around = len(named) * (heading + ROW_GAP) + ROW_GAP * (len(column) - 1)
                tall = _even_heights(column, across, room - around)
                depths.append(around + sum(tall))
                area += depths[-1] * share
                rows.append([bool(named), *(tall if all(cell.letter not in "nl" for cell in column) else ())])
                if across == 1:
                    # Stretched, it fills no more than it would in a column.
                    narrow = [tall[k] for k, cell in enumerate(column) if cell.is_narrow and width >= 2 * RICH_COLUMN]
                    cost += _COST_WIDE * len(narrow)
                    area -= sum(narrow) * width // 2
                placed = []
                for k, cell in enumerate(column):
                    if k in named:
                        placed.append((None, headings[cell.group], 0))
                    placed.append((cell, cell.at, tall[k]))
                columns.append(placed)
                if best is not None and cost >= best[0]:
                    break
            if len(columns) < across:
                continue
            if len(groups) == 1 and any(a != b for row in itertools.zip_longest(*rows) for a, b in zip(row, row[1:])):
                cost += _COST_RAGGED
            cost += _COST_UNEVEN * (max(depths) - min(depths)) / height
            cost += _COST_EMPTY * max(0, 1 - area / (width * height)) ** 2
            if best is None or cost < best[0] - 1e-9:
                best = cost, band, columns
    return best


def _rich_screens(view, height, width, apart, skip, config, font_scale, texts, rich, facts, frame=1):
    """[view]'s screens in the rich layout: its cards, in order, in columns of at least [RICH_COLUMN] dp,
    growing to fill them ([_rich_sizes]). Of all the ways to cut the view into screens, the one that is best
    as a whole: few screens, little of them empty, and cards together and under their headings (`_COST_…`).
    A card not in [rich], or that isn't made to fill a place, is as tall as it comes. One in [apart] has a
    screen of its own, and so has one taller than a column: after the screen with the card before it, so that it
    leaves no card behind on a screen with room for more. A long list is cut into parts that fit one."""
    cards = [dict(card, section=si) for si, s in enumerate(view["sections"]) for card in s["cards"]]
    most = max(1, (width + ROW_GAP) // (RICH_COLUMN + ROW_GAP))
    heading = drawn_height({"type": "heading"}, None, font_scale)
    run, alone, headings = _rich_cells(cards, width, height, most, skip, apart, config, font_scale, texts, rich, facts, frame)
    is_view_rich = not rich.isdisjoint(card["id"] for card in cards)
    prefix = f"v{view['index']}.{'f' if is_view_rich else 'g'}{width}"
    # The cheapest way to show the first so many cells, and the screen it ends with.
    ways = [(0, None, None)] + [None] * len(run)
    lows = [0, *itertools.accumulate(min(cell.low.values()) for cell in run)]
    shares = [(width - ROW_GAP * (n - 1)) // n for n in range(1, most + 1)]
    areas = [0, *itertools.accumulate(max(cell.high[n] * share for n, share in enumerate(shares, 1)) for cell in run)]
    for end in range(1, len(run) + 1):
        after = run[end] if end < len(run) else None
        # No more fit than what is in the columns at their lowest.
        first = next(k for k in range(end) if lows[end] - lows[k] <= most * height or k == end - 1)
        for start in range(first, end):
            # The least it can cost: with each of its cards as large as it gets, under a heading each.
            filled = (areas[end] - areas[start]) / (width * height) + (end - start + most) * (heading + ROW_GAP) / height
            if ways[end] and ways[start][0] + 1 + _COST_EMPTY * max(0, 1 - filled) ** 2 >= ways[end][0]:
                continue
            cells = run[start:end]
            before = run[start - 1] if start else None
            if len(cells) == 1 and cells[0].low[1] > height:
                # It only fits beside another. Alone it has a screen like one that is taller than any column.
                cost = ways[start][0] + 1 + _COST_UNNAMED
                if ways[end] is None or cost < ways[end][0]:
                    ways[end] = cost, start, (1, [], [[(cells[0], cells[0].at, height)]])
                continue
            for across in range(1, min(most, len(cells)) + 1):
                page = _rich_page(cells, before, after, across, width, height, heading, headings)
                if page and (ways[end] is None or ways[start][0] + page[0] < ways[end][0]):
                    ways[end] = ways[start][0] + page[0], start, (across, *page[1:])
    pages, end = [], len(run)
    while end:
        last = end
        _, end, page = ways[end]
        pages.append((last, page))
    view["screens"] = []

    def add_alone(shown):
        """The cards with a screen of their own that come after the first [shown] cells."""
        while alone and alone[0][0] <= shown:
            _, i, half = alone.pop(0)
            view["screens"].append({"id": f"{prefix}c1-i{i}k0n{half}", "cards": [cards[i]["id"]]})

    add_alone(0)
    for last, (across, band, columns) in reversed(pages):
        out, shown = "".join(f"w{i}" for i in band), list(band)
        for k, column in enumerate(columns):
            for cell, at, tall in column:
                # A natural height is only what it is about: it isn't kept, or the id would change with it.
                letter = "h" if cell is None else cell.letter
                number = 0 if letter in "hn" else cell.number if letter == "l" else tall
                part = "" if cell is None or cell.part is None else f"j{cell.part}"
                out += f"i{at}{part}k{k}{letter}{number}"
                shown.append(at)
        ids = [cards[i]["id"] for i in dict.fromkeys(shown)]
        view["screens"].append({"id": f"{prefix}c{across}-{out}", "cards": ids})
        add_alone(last)


def in_its_place(config, cid, index):
    """Screen [cid] with nothing but its card [index] of the view, in the place it has there; None for a screen that
    isn't filled. Whether a card can be drawn beside others depends on how wide it is."""
    match = RICH_ID.match(cid or "")
    return _rich_card(config, cid, match, index) if match else None


def _rich_card(config, cid, match, only=None):
    """The card that screen [cid] of the rich layout draws (its [RICH_ID] match), or of its cards [only] the one with
    that index."""
    view, width, columns = (int(match.group(n)) for n in (1, 2, 3))
    found = [v for v in layout(config, None)["views"] if v["index"] == view]
    cards = [card for section in found[0]["sections"] for card in section["cards"]] if found else []
    band = [int(i) for i in _RICH_BAND.findall(match.group(4))]
    cells = [
        (int(i), int(part) if part else None, int(k), letter, int(number))
        for i, part, k, letter, number in _RICH_CELL.findall(match.group(4))
    ]
    if columns < 1 or any(i >= len(cards) for i in _rich_indexes(match)):
        raise WallError(404, f"No screen {cid}")
    if only is not None:
        band, cells = [i for i in band if i == only], [cell for cell in cells if cell[0] == only]
        if not cells:
            return {"type": "vertical-stack", "cards": [find_card(config, cards[i]["id"]) for i in band]}
    share = (width - ROW_GAP * (columns - 1)) // columns
    stacks = [[] for _ in range(columns)]
    for i, part, k, letter, number in cells:
        if k >= columns or (letter not in "hn" and not number) or (letter == "n" and number and len(cells) > 1):
            raise WallError(404, f"No screen {cid}")
        card = find_card(config, cards[i]["id"])
        if part is not None:
            parts = _rich_parts(card) or []
            if part >= len(parts):
                raise WallError(404, f"No screen {cid}")
            placed = _visibilities(card)  # What hides the whole grid or stack.
            card = {**parts[part], PLACED_VISIBILITY: placed} if placed else parts[part]
        if letter == "l":
            first, count = divmod(number, 100)
            entries = card.get("entities")
            if card.get("type") != "entities" or not isinstance(entries, list) or not entries[first : first + count]:
                raise WallError(404, f"No screen {cid}")
            # The title once; its place is kept in the other parts, so that rows line up.
            named = {} if not first or not _text(card.get("title")) else {"title": " "}
            card = {**card, **named, "entities": entries[first : first + count]}
        elif letter == "n" and number:
            children = card.get("cards")
            if card.get("type") != "vertical-stack" or not isinstance(children, list) or number >= len(children):
                raise WallError(404, f"No screen {cid}")
            halves = [{"type": "vertical-stack", "cards": half} for half in (children[:number], children[number:])]
            card = {**card, "type": "horizontal-stack", "cards": halves}
        elif letter not in "hn":
            card = {"type": SIZED_CARD, "width": share, "height": number, "cards": [_as_drawn(card, letter)]}
        stacks[k].append(card)
    if len(cells) == 1 and cells[0][3] == "n" and columns == 1 and not band and only is None:
        return stacks[0][0]  # A card on its own: no stack to fit in.
    if not all(stacks):
        if only is None:
            raise WallError(404, f"No screen {cid}")
        stacks = [stack or [dict(COLUMN_SPACER)] for stack in stacks]
    above = [find_card(config, cards[i]["id"]) for i in band]
    if columns == 1:
        return {"type": "vertical-stack", "cards": above + stacks[0]}
    row = {"type": "horizontal-stack", "cards": [{"type": "vertical-stack", "cards": stack} for stack in stacks]}
    return {"type": "vertical-stack", "cards": [*above, row]} if above else row


def without_bare_graphs(card, history):
    """[card] with a sensor that has no readings in [history] as its tile: with no graph to draw, a sensor
    card shows a gauge, over a range that isn't the sensor's."""
    if not isinstance(card, dict) or not isinstance(card.get("cards"), list):
        return card
    if card.get("type") == SIZED_CARD and card["cards"][0].get("type") == "sensor":
        sensor = card["cards"][0]
        if len((history or {}).get(sensor.get("entity")) or []) >= 2:
            return card
        return {**card, "cards": [{**{k: v for k, v in sensor.items() if k != "hours_to_show"}, "type": "tile"}]}
    return {**card, "cards": [without_bare_graphs(child, history) for child in card["cards"]]}


def without_sizes(card):
    """[card] with the cards in it that have a size ([SIZED_CARD]) as they come, for a design server that
    doesn't know of sizes."""
    if not isinstance(card, dict) or not isinstance(card.get("cards"), list):
        return card
    if card.get("type") == SIZED_CARD:
        return without_sizes(card["cards"][0])
    return {**card, "cards": [without_sizes(child) for child in card["cards"]]}


def has_sizes(card):
    """Whether a card in [card] has a size ([SIZED_CARD])."""
    return without_sizes(card) != card


# What a small player's design can draw of a card: only what its template carries. A heading's
# icon and badges, and a markdown card's inline emphasis and links, keep a card off its template
# (the converter draws them by hand); a panel drops them so the card, and a screen holding it, has a
# design. A heading's icon isn't drawn by the converter at all.
_PANEL_KEYS = {
    "heading": {"type", "heading", "title", "heading_style"},
    "markdown": {"type", "title", "content"},
    # The panel fetches the picture at the size it's drawn, cropped to it (/pictures fit=cover):
    # the card's own aspect ratio and camera view don't change what it shows. Its actions are
    # read from the card itself (/actions), never from what the design was made from.
    "picture-entity": {"type", "entity", "name", "icon", "show_name", "show_state"},
    # A button with its own action (a navigate, a service) has the plain button's design: its
    # action, like every card's, is read from the card itself (/actions).
    "button": {"type", "entity", "name", "icon", "show_name"},
}
# What Home Assistant draws a switch for all of an entities card's rows for, when it has two.
_TOGGLED = {"automation", "fan", "group", "humidifier", "input_boolean", "light", "switch", "valve"}
_INLINE_MARKUP = (
    (re.compile(r"\[([^\]]*)\]\([^)]*\)"), r"\1"),
    (re.compile(r"\*\*(.+?)\*\*"), r"\1"),
    (re.compile(r"__(.+?)__"), r"\1"),
    (re.compile(r"(?<![*\w])\*(?!\s)([^*\n]+?)(?<!\s)\*(?!\*)"), r"\1"),
    (re.compile(r"(?<![_\w])_(?!\s)([^_\n]+?)(?<!\s)_(?![_\w])"), r"\1"),
    (re.compile(r"`([^`\n]+)`"), r"\1"),
)


_TEXT_PICTURE = re.compile(r"!\[([^\]]*)\]\([^)]*\)")


def _picture_words(content):
    """[content] with its pictures' words in their place, as where they can't load, but for those
    the line says already: a badge beside the name it is of."""
    def line(text):
        around = _TEXT_PICTURE.sub("", text)
        return _TEXT_PICTURE.sub(lambda m: "" if m[1] and m[1] in around else m[1], text)

    return "\n".join(map(line, content.split("\n")))


# A picture's shape when its card names none (HA's, and the converter's): width over height.
PICTURE_ASPECT = 16 / 9
# How far past its share of the screen a picture may go before it's drawn narrower.
PICTURE_SLACK = 1.15


def picture_max(value):
    """The share of the screen (0-1] one picture may take, from a `picture_max=` percentage, or
    None for no limit."""
    try:
        v = float(value)
    except (TypeError, ValueError):
        return None
    return v / 100 if 0 < v <= 100 else None


def cap_pictures(card, width, max_area):
    """[card] with each picture that would take more than [max_area] (dp²) of the screen (None for no
    limit), drawn [width] dp wide (a stack's children share it, a grid's columns split it), drawn
    narrower: put in a grid of as many columns as it takes, as its first. So is a card with an own
    design that doesn't fit the screen ([own_columns]). Its slots are unchanged."""
    if not isinstance(card, dict) or width <= 0 or card.get("type") == SIZED_CARD:
        return card
    kind = card.get("type")
    if own := own_columns(card, width):
        return card if own[0] == 1 else {"type": "grid", "columns": own[0], "square": False, "cards": [card]}
    if kind == "picture-entity":
        if max_area is None:
            return card
        columns = 1
        while columns < 8 and (width / columns) ** 2 / PICTURE_ASPECT > max_area * PICTURE_SLACK:
            columns += 1
        return card if columns == 1 else {"type": "grid", "columns": columns, "square": False, "cards": [card]}
    out = dict(card)
    if isinstance(card.get("card"), dict):
        out["card"] = cap_pictures(card["card"], width, max_area)
    if isinstance(card.get("cards"), list):
        across = cards_across(card, width) or 1
        share = (width - ROW_GAP * (across - 1)) / across
        out["cards"] = [cap_pictures(c, share, max_area) for c in card["cards"]]
    return out


# The cards that are a dial with − and + under it, and how wide one has to be for them beside it.
_DIALS = {"humidifier", "light", "thermostat"}
WIDE_DIAL = 340


def low_dials(card, width, height, font_scale=1):
    """[card] in [width] dp on a screen [height] dp tall, its dials with their buttons beside them
    (`controls: beside`, our design server's own key) where the screen is too low for them below."""
    if not isinstance(card, dict):
        return card
    kind = card.get("type")
    if placed_design(card) or kind == SIZED_CARD:
        return card  # Drawn as it was published, or for its place.
    if kind in _DIALS:
        return {**card, "controls": "beside"} if height < drawn_height(card, width, font_scale) and width >= WIDE_DIAL else card
    out = dict(card)
    if isinstance(card.get("cards"), list):
        across = cards_across(card, width) or 1
        share = (width - ROW_GAP * (across - 1)) / across
        out["cards"] = [low_dials(c, share, height, font_scale) for c in card["cards"]]
    if isinstance(card.get("card"), dict):
        out["card"] = low_dials(card["card"], width, height, font_scale)
    return out


# What a tile needs besides its name and state: its edges, its icon, what is between them, and a state
# with what is around it, as wide as most are.
_TILE_AROUND = 90
_TILE_STATE = 9


def readable_names(card, width, font_scale=1):
    """[card] in [width] dp with the state of its tiles under their names (`state_position: below`, our design
    server's own key) where a name has too little room beside it. If one needs it, every tile no wider has it, so
    that a screen's tiles look alike."""
    tiles = []

    def find(value, across):
        if not isinstance(value, dict) or value.get("type") == SIZED_CARD or placed_design(value):
            return
        kind = value.get("type")
        if kind == "tile":
            letters = len(_text(value.get("name")) or "") + _TILE_STATE
            tiles.append((across, letters * TEXT_LETTER * font_scale + _TILE_AROUND > across))
        find(value.get("card"), across)
        if isinstance(value.get("cards"), list):
            count = cards_across(value, across) or 1
            for child in value["cards"]:
                find(child, (across - ROW_GAP * (count - 1)) / count)

    find(card, width)
    widest = max((across for across, is_cut in tiles if is_cut), default=0)

    def place(value, across):
        if not isinstance(value, dict) or value.get("type") == SIZED_CARD or placed_design(value):
            return value
        kind = value.get("type")
        if kind == "tile":
            return {**value, "state_position": "below"} if across <= widest else value
        out = dict(value)
        if isinstance(value.get("card"), dict):
            out["card"] = place(value["card"], across)
        if isinstance(value.get("cards"), list):
            count = cards_across(value, across) or 1
            out["cards"] = [place(child, (across - ROW_GAP * (count - 1)) / count) for child in value["cards"]]
        return out

    return place(card, width) if widest else card


def panel_card(card, player=None, max_share=None):
    """[card] as a small player draws it ([_PANEL_KEYS], markdown without inline markup), its
    children too, and with [player]'s screen (`(density, font_scale, width, height)`) its pictures
    each take at most [max_share] of it ([cap_pictures]), and a dial's buttons are where it has room
    for them ([low_dials]). Its slots are unchanged."""
    if player is not None and player[2] is not None:
        out = low_dials(panel_card(card), player[2], player[3], player[1])
        out = readable_names(out, player[2], player[1])
        return cap_pictures(out, player[2], None if max_share is None else max_share * player[2] * player[3])
    if not isinstance(card, dict):
        return card
    kind = card.get("type")
    # What a tap does is read from the card itself (/actions), never from its design, and a design
    # is only found for a card without it.
    out = {k: v for k, v in card.items() if not k.endswith("_action")}
    if kind == "entities" and card.get("show_header_toggle") is False:
        toggled = [e for e in entity_ids(card) if e.partition(".")[0] in _TOGGLED]
        if len(toggled) < 2:
            del out["show_header_toggle"]  # There'd be no switch in its header anyway.
    if kind in _PANEL_KEYS:
        out = {k: v for k, v in card.items() if k in _PANEL_KEYS[kind]}
        if camera := _camera_image(card):
            out["camera_image"] = camera  # Kept to find its picture by ([own_pictures]).
        if kind == "markdown" and isinstance(out.get("content"), str):
            out["content"] = _plain_text(out["content"])
    if placed_design(card):
        out.update({k: card[k] for k in ("design_id", OWN_SHAPE) if k in card})
    if isinstance(card.get("cards"), list):
        out["cards"] = [panel_card(c) for c in card["cards"]]
    if isinstance(card.get("card"), dict):
        out["card"] = panel_card(card["card"])
    return out


def _plain_text(content):
    """A text as a small player draws it: no inline markup, and its pictures as their words."""
    content = _picture_words(content)
    for pattern, replacement in _INLINE_MARKUP:
        content = pattern.sub(replacement, content)
    return content


def may_hide_some(card):
    """Whether a card in the grid or stack [card] may hide while the others show."""
    children = card.get("cards") if isinstance(card, dict) else None
    children = [unwrap(c) for c in children if isinstance(c, dict)] if isinstance(children, list) else []
    return any(
        c.get("type") == CONDITIONAL_CARD or "visibility" in c or PLACED_VISIBILITY in c or may_hide_some(c)
        for c in children
    )


def has_template(card):
    """Whether [render_texts] would render anything of [card]."""
    found = []
    render_texts(card, lambda content, _: found.append(content) or content)
    return bool(found)


def render_texts(card, render):
    """[card] with each markdown card's content that is a template, its children's too, as
    [render](content, that card) gives it."""
    if not isinstance(card, dict):
        return card
    out = dict(card)
    content = card.get("content")
    if card.get("type") == "markdown" and isinstance(content, str) and _TEMPLATE.search(content):
        out["content"] = render(content, card)
    if isinstance(card.get("cards"), list):
        out["cards"] = [render_texts(c, render) for c in card["cards"]]
    if isinstance(card.get("card"), dict):
        out["card"] = render_texts(card["card"], render)
    return out


_TEMPLATE = re.compile(r"\{[{%#]")
# A word of a text, but not the number that starts a list's line: that one is markup.
_WORD = re.compile(r"(^[ \t]*\d+[.)][ \t])|([^\W_]+)", re.MULTILINE)
_MASKED = re.compile(r"zq(\d+)q")


def mask_texts(card, words):
    """[card] with every word of its markdown cards' contents replaced by a mark, and added to the
    list [words]: a design is made from a text's paragraphs, not its words ([unmask])."""
    def mark(match):
        if match.group(1):
            return match.group(1)
        words.append(match.group(2))
        return f"zq{len(words) - 1}q"

    if not isinstance(card, dict):
        return card
    out = dict(card)
    if card.get("type") == "markdown" and isinstance(card.get("content"), str):
        out["content"] = _WORD.sub(mark, card["content"])
    if isinstance(card.get("cards"), list):
        out["cards"] = [mask_texts(c, words) for c in card["cards"]]
    if isinstance(card.get("card"), dict):
        out["card"] = mask_texts(card["card"], words)
    return out


def unmask(values, words):
    """A resolve's [values] with the [words] [mask_texts] took out."""
    def word(match):
        at = int(match.group(1))
        return words[at] if at < len(words) else match.group(0)

    return {k: _MASKED.sub(word, v) if isinstance(v, str) else v for k, v in values.items()}


def view_card_ids(layout_json, view=None):
    """Every card id in a [layout] (or just view [view]'s)."""
    return [
        card["id"]
        for v in layout_json["views"]
        if view is None or v["index"] == view
        for section in v["sections"]
        for card in section["cards"]
    ]


# ---------------------------------------------------------------------------------------------
# Actions: a template only picks which of the card's own actions runs (as embed/ha-card.js's
# resolveTap and the app's CardTemplatePlayback.resolveTap): one of its config, or one of the
# controls a card of its type has (a thermostat's + and -).
# ---------------------------------------------------------------------------------------------

HA_ACTION_TYPE = "ee.schimke.ha.rc.components.HaAction."
TOGGLE_DEFAULT = {"light", "switch", "input_boolean", "fan", "cover", "media_player", "lock"}
SLOT_ENTITY = re.compile(r"^[a-z0-9_]+\.s(\d+)$")
NONE = {"kind": "None"}


def decode_template_action(value):
    """An `ha` host action's JSON payload (kotlinx polymorphic `HaAction`), or None."""
    if not isinstance(value, str):
        return None
    try:
        action = json.loads(value)
    except ValueError:
        return None
    if not isinstance(action, dict) or not isinstance(action.get("type"), str):
        return None
    if not action["type"].startswith(HA_ACTION_TYPE):
        return None
    return {**action, "kind": action["type"][len(HA_ACTION_TYPE):]}


def parse_confirmation(cfg):
    """An action's `confirmation:` as `{"text"?, "exemptions"?}`, or None when it has none: what the
    person is asked before it runs, and the users who aren't."""
    confirmation = cfg.get("confirmation")
    if confirmation is True:
        return {}
    if not isinstance(confirmation, dict):
        return None
    out = {}
    if text := _text(confirmation.get("text")):
        out["text"] = text
    exemptions = confirmation.get("exemptions")
    exempt = [e["user"] for e in exemptions if isinstance(e, dict) and _text(e.get("user"))] if isinstance(exemptions, list) else []
    if exempt:
        out["exemptions"] = exempt
    return out


def confirmation_for(action, user_id):
    """The question [user_id] must answer before [action] runs, as `{"text"}`; None to run it."""
    confirmation = action.get("confirmation")
    if confirmation is None or user_id in confirmation.get("exemptions", ()):
        return None
    return {"text": confirmation.get("text") or "Run this action?"}


def shown_action(action, user_id):
    """[action] as a device gets it: its confirmation is this user's question, or left out."""
    question = confirmation_for(action, user_id)
    shown = {key: value for key, value in action.items() if key != "confirmation"}
    return {**shown, "confirmation": question} if question else shown


def parse_lovelace_action(cfg, default_entity):
    """A Lovelace `tap_action`; None when there is none, NONE when it is `none` or broken. One with
    a `confirmation:` carries it."""
    action = _parse_action(cfg, default_entity)
    if action is None or action["kind"] == "None":
        return action
    confirmation = parse_confirmation(cfg)
    return action if confirmation is None else {**action, "confirmation": confirmation}


def _parse_action(cfg, default_entity):
    if not isinstance(cfg, dict):
        return None
    kind = cfg.get("action")
    if kind in ("toggle", "more-info"):
        entity = _text(cfg.get("entity")) or default_entity
        if not entity:
            return NONE
        return {"kind": "Toggle" if kind == "toggle" else "MoreInfo", "entity_id": entity}
    if kind == "navigate":
        path = _text(cfg.get("navigation_path"))
        return {"kind": "Navigate", "path": path} if path else NONE
    if kind == "url":
        url = _text(cfg.get("url_path"))
        return {"kind": "Url", "url": url} if url else NONE
    if kind in ("call-service", "perform-action"):
        svc = _text(cfg.get("perform_action")) or _text(cfg.get("service"))
        if not svc or "." not in svc:
            return NONE
        data = cfg.get("data") if isinstance(cfg.get("data"), dict) else None
        if data is None:
            data = cfg.get("service_data") if isinstance(cfg.get("service_data"), dict) else {}
        target = cfg.get("target") if isinstance(cfg.get("target"), dict) else None
        domain, service = svc.split(".", 1)
        return {
            "kind": "CallService",
            "domain": domain,
            "service": service,
            "data": dict(data),
            "target": dict(target) if target else None,
            "entity_id": (_text(target.get("entity_id")) if target else None)
            or _text(data.get("entity_id"))
            or default_entity,
        }
    return NONE


def default_tap_action(entity):
    if not entity:
        return NONE
    kind = "Toggle" if domain_of(entity) in TOGGLE_DEFAULT else "MoreInfo"
    return {"kind": kind, "entity_id": entity}


def _action_for_entity(entity_id, value=None):
    domain = domain_of(entity_id)
    if domain in ("button", "input_button"):
        return {"kind": "CallService", "domain": domain, "service": "press", "data": {}, "target": None, "entity_id": entity_id}
    if domain in ("script", "scene"):
        return {"kind": "CallService", "domain": domain, "service": "turn_on", "data": {}, "target": None, "entity_id": entity_id}
    if domain in ("select", "input_select") and isinstance(value, str) and value.strip():
        return {"kind": "CallService", "domain": domain, "service": "select_option", "data": {"option": value.strip()}, "target": None, "entity_id": entity_id}
    if domain in ("number", "input_number"):
        num = _finite(value)
        if num is not None:
            return {"kind": "CallService", "domain": domain, "service": "set_value", "data": {"value": num}, "target": None, "entity_id": entity_id}
    return default_tap_action(entity_id)


def _configured_named_action(cfg, default_entity, value=None):
    if isinstance(cfg, str):
        entity = cfg.strip()
        return _action_for_entity(entity, value) if "." in entity else NONE
    if not isinstance(cfg, dict):
        return NONE
    entity = _text(cfg.get("entity")) or _text(cfg.get("entity_id")) or default_entity
    has_service = _text(cfg.get("perform_action")) or _text(cfg.get("service"))
    if _text(cfg.get("action")) or has_service:
        normalized = cfg if _text(cfg.get("action")) else {**cfg, "action": "perform-action"}
        return parse_lovelace_action(normalized, entity) or NONE
    if entity:
        domain = domain_of(entity)
        if domain in ("select", "input_select") and cfg.get("option") is not None:
            return {"kind": "CallService", "domain": domain, "service": "select_option", "data": {"option": str(cfg["option"])}, "target": None, "entity_id": entity}
        if domain in ("number", "input_number") and cfg.get("value") is not None:
            num = _finite(cfg.get("value"))
            if num is not None:
                return {"kind": "CallService", "domain": domain, "service": "set_value", "data": {"value": num}, "target": None, "entity_id": entity}
        return _action_for_entity(entity, value)
    return NONE


def resolve_named_action(card, name, value=None):
    """Resolve a semantic button action [name] against [card]'s configured `actions:` map, or None."""
    actions = card.get("actions") if isinstance(card, dict) else None
    if not isinstance(actions, dict) or not isinstance(name, str) or not name.strip():
        return None
    key = name.strip()
    entries = slot_entries(card) or []
    first = entries[0][0] if entries else None
    val_str = value.strip() if isinstance(value, str) else ""
    if val_str and f"{key}:{val_str}" in actions:
        return _configured_named_action(actions[f"{key}:{val_str}"], first, value)
    if key in actions:
        return _configured_named_action(actions[key], first, value)
    return None


def _step(attributes, name, step, direction, low, high):
    """The number attribute [name] one [step] on, kept in [low]..[high]; None without one."""
    value = _finite(attributes.get(name))
    if value is None:
        return None
    number = round(min(max(value + direction * step, low), max(low, high)), 2)
    return int(number) if number == int(number) else number


def _or(value, default):
    number = _finite(value)
    return default if number is None else number


def _thermostat_control(service, data, state, unit):
    direction = {19.5: -1, 20.5: 1}.get(data.get("temperature")) if len(data) == 1 else None
    if service != "set_temperature" or direction is None:
        return None
    a = state.attributes
    unit = _text(a.get("temperature_unit")) or _text(a.get("unit_of_measurement")) or unit
    step = _or(a.get("target_temp_step"), 1 if unit == "\u00b0F" else 0.5)
    low, high = _or(a.get("min_temp"), 7), _or(a.get("max_temp"), 35)
    target = _step(a, "temperature", step, direction, low, high)
    return None if target is None else (service, {"temperature": target})


def _humidifier_control(service, data, state, _unit):
    direction = {45: -1, 55: 1}.get(data.get("humidity")) if len(data) == 1 else None
    if service != "set_humidity" or direction is None:
        return None
    a = state.attributes
    low, high = _or(a.get("min_humidity"), 0), _or(a.get("max_humidity"), 100)
    target = _step(a, "humidity", 5, direction, low, high)
    return None if target is None else (service, {"humidity": target})


def _light_control(service, data, state, _unit):
    if service in ("turn_on", "turn_off") and not data:
        return service, {}
    direction = {103: -1, 153: 1}.get(data.get("brightness")) if len(data) == 1 else None
    if service != "turn_on" or direction is None or state.state != "on":
        return None
    now = {"brightness": _or(state.attributes.get("brightness"), 255)}
    return service, {"brightness": int(_step(now, "brightness", 25, direction, 0, 255))}


def _media_control(service, data, state, _unit):
    if data:
        return None
    if service in ("media_play", "media_pause"):  # One button: what it does follows the player.
        return "media_pause" if state.state == "playing" else "media_play", {}
    return (service, {}) if service in ("media_previous_track", "media_next_track") else None


# The controls in a card's design besides its tap, by the card's type: its entity's domain, and what
# gives (service, data) for what the template sends. A design is made once, for a made-up entity (a
# thermostat set to 20, a light at 128), so its + always sends 20.5. That says which control it is;
# what it does is worked out from the entity as it is now. As the app's `CardConverter.designAction`.
CONTROLS = {
    "thermostat": ("climate", _thermostat_control),
    "humidifier": ("humidifier", _humidifier_control),
    "light": ("light", _light_control),
    "media-control": ("media_player", _media_control),
}


def _control(template, config, entity, state, unit):
    """The action of the control [template] is on [entity]'s card [config], or None if it is none."""
    domain, control = CONTROLS.get(config.get("type") if config else None, (None, None))
    if control is None or state is None or template["kind"] != "CallService":
        return None
    if not domain == domain_of(entity) == template.get("domain"):
        return None
    data = template.get("serviceData") or {}
    call = control(template.get("service"), data, state, unit) if isinstance(data, dict) else None
    if call is None:
        return None
    return {"kind": "CallService", "domain": domain, "service": call[0], "data": call[1],
            "target": None, "entity_id": entity}


def _entity_service(domain, service, feature=0):
    def call(state, _unit):
        supported = _finite(state.attributes.get("supported_features")) if state else None
        if feature and supported is not None and not int(supported) & feature:
            return None
        return domain, service, {}

    return call


def _entity_step(direction):
    def call(state, unit):
        # The step a thermostat card's own + and − take.
        data = {"temperature": 20 + direction * 0.5}
        done = _thermostat_control("set_temperature", data, state, unit) if state else None
        return None if done is None else ("climate", *done)

    return call


# What a design's control may do to its card's own entity, by its domain: a port of ha-model's
# CardEntityActions (and `entityActionCall` in embed/ha-card.js).
ENTITY_ACTIONS = {
    "cover": {
        "open_cover": _entity_service("cover", "open_cover", 1),
        "close_cover": _entity_service("cover", "close_cover", 2),
        "stop_cover": _entity_service("cover", "stop_cover", 8),
        "toggle": _entity_service("cover", "toggle"),
    },
    "climate": {
        "turn_on": _entity_service("climate", "turn_on"),
        "turn_off": _entity_service("climate", "turn_off"),
        "temperature_up": _entity_step(1),
        "temperature_down": _entity_step(-1),
    },
    **{
        domain: {name: _entity_service(domain, name) for name in ("turn_on", "turn_off", "toggle")}
        for domain in ("light", "switch", "fan", "input_boolean")
    },
}


def decode_entity_action(value):
    """(slot, action) of an entity action's payload, `{"entityId": "cover.s0", "action":
    "close_cover"}`, or None when [value] is another action's."""
    try:
        parsed = json.loads(value) if isinstance(value, str) else None
    except ValueError:
        return None
    if not isinstance(parsed, dict) or "type" in parsed:
        return None
    slot, action = parsed.get("entityId"), parsed.get("action")
    return (slot, action) if isinstance(slot, str) and isinstance(action, str) else None


def _entity_action(card, slot, action, states, unit):
    """What the entity action [action] does to the entity [card] has in [slot]. Nothing when it isn't
    one of its domain's, or the entity can't: never the card's own tap, which would open a closed
    door on Close."""
    match = SLOT_ENTITY.match(slot)
    entries = slot_entries(card) or []
    if not match or int(match.group(1)) >= len(entries):
        return NONE
    index = int(match.group(1))
    entity, config = entries[index]
    domain = domain_of(entity)
    rule = ENTITY_ACTIONS.get(domain, {}).get(action)
    if slot_id(domain, index) != slot or rule is None:
        return NONE
    call = rule((states or {}).get(entity), unit)
    if call is None:
        return NONE
    done = {"kind": "CallService", "domain": call[0], "service": call[1], "data": call[2],
            "target": None, "entity_id": entity}
    # It asks what the card's own tap asks.
    tap = config.get("tap_action") if config else None
    confirmation = parse_confirmation(tap) if isinstance(tap, dict) else None
    return done if confirmation is None else {**done, "confirmation": confirmation}


def touched_entity(card, value=None, at=None):
    """The entity of [card] a finger is on, for its details: the one whose slot the document's action
    [value] names; else the one drawn [at] (x, y, the width it is drawn in, and its font scale), as a thermostat's dial
    has no action; else the card's own when it has only one. None for none of these."""
    entries = slot_entries(card) or []
    template = decode_template_action(value)
    slot = template.get("entityId") if template else (decode_entity_action(value) or (None,))[0]
    match = SLOT_ENTITY.match(slot) if isinstance(slot, str) else None
    if match and int(match.group(1)) < len(entries):
        entity = entries[int(match.group(1))][0]
    elif at is not None:
        entity = _entity_at(card, *at)
    else:
        entities = entity_ids(card)
        entity = entities[0] if len(entities) == 1 else None
    return entity if entity != NO_ENTITY else None


def touched_at(body):
    """Where a finger is, from a request's [body]: (x, y, the width the card is drawn in, the font
    scale it is drawn at), or None."""
    at = tuple(_finite(body.get(name)) for name in ("x", "y", "width"))
    return (*at, _finite(body.get("font_scale")) or 1) if None not in at and at[2] > 0 else None


def touched_on(cid, at):
    """Where a finger is ([touched_at]) on screen [cid], with the text that screen has."""
    return (*at[:3], min(at[3], RICH_FONT_SCALE)) if at and is_rich(cid) else at


def _entity_at(card, x, y, width, font_scale=1):
    """The entity [card] draws at ([x], [y]) in [width], with text [font_scale] times
    its size, as near as [drawn_height] knows."""
    kind = card.get("type")
    larger = max(0, font_scale - 1)
    if kind == SIZED_CARD:
        entities = [entity for entity, _ in slot_entries(card) or []]
        if not entities or y > card["height"] + ROW_GAP / 2:
            return None
        if len(entities) > 1 and card["cards"][0].get("type") == "history-graph":
            # Its rows share the height it has.
            top = GRAPH_FRAME + (CARD_TITLE + TITLE_GROWTH * larger if _text(card["cards"][0].get("title")) else 0)
            row = max(1, card["height"] - top) / len(entities)
            return entities[min(int(max(0, y - top) // row), len(entities) - 1)]
        return entities[0] if len(entities) == 1 else None
    title = CARD_TITLE + TITLE_GROWTH * larger if _text(card.get("title")) else 0
    children = card.get("cards")
    children = [unwrap(c) for c in children if isinstance(c, dict)] if isinstance(children, list) else []
    if across := cards_across(card, width):
        share = (width - ROW_GAP * (across - 1)) / across
        stretches = kind == "grid" and not any(_keeps_column(card, child) for child in children)
        top = title
        for first in range(0, len(children), across):
            row = children[first : first + across]
            height = max(drawn_height(c, int(share), font_scale) for c in row)
            if y < top + height + ROW_GAP / 2:
                if stretches and len(row) < across:
                    share = (width - ROW_GAP * (len(row) - 1)) / len(row)
                column = max(int(x // (share + ROW_GAP)), 0)
                if column >= len(row):
                    return None
                return _entity_at(row[column], x - column * (share + ROW_GAP), y - top, share, font_scale)
            top += height + ROW_GAP
        return None
    if y > drawn_height(card, int(width), font_scale) + ROW_GAP / 2:
        return None  # Below what this column has.
    entries = slot_entries(card) or []
    row = {
        "entities": (ENTITIES_PADDING / 2, ENTITY_ROW),
        "history-graph": (GRAPH_FRAME, GRAPH_ROW + GRAPH_GROWTH * larger),
    }.get(kind)
    if row and len(entries) > 1:
        index = int(max(0, y - title - row[0]) // row[1])
        return entries[min(index, len(entries) - 1)][0]
    return entries[0][0] if len(entries) == 1 else None


def _count_cards(card):
    """How many cards the stacks of [card] have in all."""
    children = card.get("cards") if isinstance(card, dict) else None
    return sum(map(_count_cards, children)) if isinstance(children, list) else 1


def resolve_tap(card, value=None, states=None, unit=None):
    """The card-local action a tap runs. [value] is the `ha` host action's string the document
    fired, a semantic action name configured in `actions:`, or None for a tap on the card itself.
    Only a slot, a configured action name or which control of the card it is ([CONTROLS]) is taken
    from it: never a template's service or data. [states] are the states the person may read, by
    entity id, and [unit] the home's temperature unit: a control's step starts from them."""
    entries = slot_entries(card) or []
    first = entries[0][0] if entries and entries[0][0] != NO_ENTITY else None

    def card_action():
        # A screen or a stack isn't its first card: a tap that names none of them is on nothing.
        if _count_cards(card) > 1:
            return parse_lovelace_action(card.get("tap_action"), None) or NONE
        return parse_lovelace_action(card.get("tap_action"), first) or default_tap_action(first)

    if (asked := decode_entity_action(value)) is not None:
        return _entity_action(card, *asked, states, unit)

    if isinstance(value, str) and value.strip():
        named = resolve_named_action(card, value)
        if named is not None:
            return named
        if value.strip().startswith("{"):
            try:
                parsed = json.loads(value)
            except ValueError:
                parsed = None
            if isinstance(parsed, dict) and not str(parsed.get("type", "")).startswith(HA_ACTION_TYPE):
                action_name = _text(parsed.get("name")) or _text(parsed.get("action"))
                if action_name:
                    named = resolve_named_action(card, action_name, parsed.get("value"))
                    if named is not None:
                        return named

    template = decode_template_action(value)
    slot = template.get("entityId") if template else None
    if (pressed := _printer_action(card, slot, states)) is not None:
        return pressed
    match = SLOT_ENTITY.match(slot) if isinstance(slot, str) else None
    if not match:
        return card_action()
    index = int(match.group(1))
    if index >= len(entries) or slot_id(domain_of(entries[index][0]), index) != slot:
        return card_action()
    real, config = entries[index]
    if real == NO_ENTITY:
        return parse_lovelace_action(config.get("tap_action"), None) or NONE
    configured = parse_lovelace_action(config.get("tap_action"), real) if config else None
    control = _control(template, config, real, (states or {}).get(real), unit)
    if control is not None:
        # It asks what the card's own tap asks.
        confirmation = (configured or {}).get("confirmation")
        return control if confirmation is None else {**control, "confirmation": confirmation}
    return configured or default_tap_action(real)


def service_call(action):
    """(domain, service, data) for a resolved [action], or None when the device handles it
    itself (more-info, navigate, url) or it does nothing."""
    kind = action.get("kind")
    if kind == "Toggle":
        return "homeassistant", "toggle", {"entity_id": action["entity_id"]}
    if kind == "CallService":
        data = dict(action.get("data") or {})
        target = action.get("target")
        if target:
            data.update(target)
        elif action.get("entity_id") and "entity_id" not in data:
            data["entity_id"] = action["entity_id"]
        return action["domain"], action["service"], data
    return None


# ---------------------------------------------------------------------------------------------
# Values: each card's design and named values, and what changed after a cursor.
# ---------------------------------------------------------------------------------------------


class ValueStore:
    """Every card's latest design and values for one (dashboard, look), each value stamped with
    the cursor it changed at, so a poll answers only what is newer than the cursor it sends.

    A cursor is opaque to the device: it sends back what it got. A store made after a restart or a
    dashboard edit has a new [epoch]; a cursor from another epoch is answered in full.
    """

    def __init__(self, epoch):
        self.epoch = epoch
        self.seq = 0
        # card id → {"design": sha, "rc": url, "exact": bool, "at": seq of the design,
        #            "values": {name: (value, seq)}, "error": str or None}
        self.cards = {}
        # view index → (its screen ids, the seq they were set at)
        self.screens = {}

    def cursor(self):
        return f"{self.epoch}-{self.seq}"

    def is_current(self, cursor):
        """Whether [cursor] came from this store (this epoch)."""
        return isinstance(cursor, str) and cursor.rpartition("-")[0] == str(self.epoch)

    def since(self, cursor):
        """The seq [cursor] names in this epoch; 0 (everything) for another epoch or nonsense."""
        if not isinstance(cursor, str) or "-" not in cursor:
            return 0
        epoch, _, seq = cursor.rpartition("-")
        if epoch != str(self.epoch) or not seq.isdigit():
            return 0
        return min(int(seq), self.seq)

    def update(self, cid, design, rc, exact, values):
        """Record [cid]'s resolved design and values. True when anything changed."""
        entry = self.cards.get(cid)
        if (
            entry is not None
            and entry["design"] == design
            and entry["error"] is None
            and not entry.get("hidden")
        ):
            changed = {
                name: value
                for name, value in values.items()
                if name not in entry["values"] or not _same(entry["values"][name][0], value)
            }
            if not changed:
                return False
            self.seq += 1
            for name, value in changed.items():
                entry["values"][name] = (value, self.seq)
            return True
        self.seq += 1
        self.cards[cid] = {
            "design": design,
            "rc": rc,
            "exact": exact,
            "at": self.seq,
            "values": {name: (value, self.seq) for name, value in values.items()},
            "error": None,
        }
        return True

    def set_screens(self, view, ids):
        """Record view [view]'s screen ids. True when they changed."""
        old = self.screens.get(view)
        if old is not None and old[0] == list(ids):
            return False
        self.seq += 1
        # A device forgets a screen that leaves the list. One that comes back, as when a card is
        # hidden again, has to come whole, though its design is the one it had.
        for cid in set(ids).difference(old[0] if old is not None else ()):
            if cid in self.cards:
                self.cards[cid]["at"] = self.seq
        self.screens[view] = (list(ids), self.seq)
        return True

    def screens_since(self, view, since):
        """View [view]'s screen ids when they changed after [since], else None."""
        found = self.screens.get(view)
        return list(found[0]) if found is not None and found[1] > since else None

    def is_hidden(self, cid):
        """Whether [cid] was last found hidden."""
        return bool(self.cards.get(cid, {}).get("hidden"))

    def hide(self, cid):
        """Record that [cid]'s `conditional` wrapper hides it now. True when that's news."""
        entry = self.cards.get(cid)
        if entry is not None and entry.get("hidden"):
            return False
        self.seq += 1
        self.cards[cid] = {
            "design": None,
            "rc": None,
            "exact": False,
            "at": self.seq,
            "values": {},
            "error": None,
            "hidden": True,
        }
        return True

    def fail(self, cid, message):
        entry = self.cards.get(cid)
        if entry is not None and entry["error"] == message:
            return False
        self.seq += 1
        self.cards[cid] = {
            "design": None,
            "rc": None,
            "exact": False,
            "at": self.seq,
            "values": {},
            "error": message,
        }
        return True

    def changes(self, card_ids, since):
        """{card id: its change} for [card_ids] with anything newer than [since]. A card whose
        design is newer comes whole (`design`, `rc`, every value); else only its newer values."""
        out = {}
        for cid in card_ids:
            entry = self.cards.get(cid)
            if entry is None:
                continue
            if entry["at"] > since:
                if entry["error"] is not None:
                    out[cid] = {"error": entry["error"]}
                    continue
                if entry.get("hidden"):
                    out[cid] = {"hidden": True}
                    continue
                out[cid] = {
                    "design": entry["design"],
                    "rc": entry["rc"],
                    "exact": entry["exact"],
                    "values": {name: v for name, (v, _) in entry["values"].items()},
                }
                continue
            newer = {name: v for name, (v, at) in entry["values"].items() if at > since}
            if newer:
                out[cid] = {"values": newer}
        return out


def _same(a, b):
    # 1 and 1.0, True and 1 differ to a player's typed slots.
    return type(a) is type(b) and a == b


def clamp_wait(raw):
    """A `wait` query value as seconds to hold a poll: 0 answers at once."""
    try:
        wait = int(raw)
    except (TypeError, ValueError):
        return DEFAULT_WAIT
    return max(0, min(MAX_WAIT, wait))


# ---------------------------------------------------------------------------------------------
# Pictures: a template names a slot's `entity_picture` (`rc-slot://<slot>/entity_picture`), never
# a URL. The server finds that slot's real entity in the card's own config (as
# `CardDesignSlots.resolvePictureUrl`), fetches its picture and scales it for the device.
# ---------------------------------------------------------------------------------------------

SLOT_NAME = re.compile(r"^[a-z0-9_]+\.s(\d{1,4})$")
PICTURE_FORMATS = {"jpeg": "image/jpeg", "png": "image/png"}
PICTURE_FITS = ("contain", "cover")
# The largest box a device may ask for, per side.
MAX_PICTURE_SIDE = 2048


def picture_entity(card, slot):
    """The entity whose `entity_picture` [slot] (`camera.s0`) names in [card], or None: the slot is
    found by position, and must be of that entity's domain."""
    match = SLOT_NAME.match(slot or "")
    if not match:
        return None
    entries = slot_entries(card) or []
    index = int(match.group(1))
    if index >= len(entries) or slot_id(domain_of(entries[index][0]), index) != slot:
        return None
    return entries[index][0]


def picture_url(url_path, cid, slot, entity_picture):
    """Where a device fetches [slot]'s picture. `v` changes with the picture's own URL, so a device
    refetches only when it moved (a camera's still moves with its rotating token)."""
    version = hashlib.sha256(entity_picture.encode()).hexdigest()[:12]
    return f"{API}/pictures/{url_path or DEFAULT_DASHBOARD}/{cid}/{slot}?v={version}"


def picture_values(url_path, cid, card, pictures):
    """`<slot>.picture_url` for each of [card]'s slots whose entity has a picture. [pictures] is
    entity id → `entity_picture`, for the entities the user may read. These are for the device,
    not the document: a player that has a picture loader fetches the slot's picture from here."""
    out = {}
    for index, (entity, _) in enumerate(slot_entries(card) or []):
        picture = pictures.get(entity)
        if isinstance(picture, str) and picture:
            slot = slot_id(domain_of(entity), index)
            out[f"{slot}.picture_url"] = picture_url(url_path, cid, slot, picture)
    return out


def picture_source(entity_picture):
    """("local", path) for a picture Home Assistant serves itself (`/api/camera_proxy/…`,
    `/local/…`), ("remote", url) for an http(s) one, or None."""
    if not isinstance(entity_picture, str) or not entity_picture:
        return None
    if entity_picture.startswith("/") and not entity_picture.startswith("//"):
        return "local", entity_picture
    if re.match(r"^https?://", entity_picture, re.IGNORECASE):
        return "remote", entity_picture
    return None


def picture_query(query):
    """(w, h, fit, format) from a picture request's query: `w`/`h` the box in pixels (either may be
    left out), `fit` contain (default: all of it, inside the box) or cover (the box filled,
    cropped), `format` jpeg or png (default: as it came when nothing is resized, else jpeg).
    Raises WallError(400)."""

    def side(name):
        raw = query.get(name)
        if raw in (None, ""):
            return None
        if not str(raw).isdigit() or not 1 <= int(raw) <= MAX_PICTURE_SIDE:
            raise WallError(400, f"{name} must be 1 to {MAX_PICTURE_SIDE}")
        return int(raw)

    fit = query.get("fit") or "contain"
    if fit not in PICTURE_FITS:
        raise WallError(400, "fit must be contain or cover")
    fmt = query.get("format") or None
    if fmt == "jpg":
        fmt = "jpeg"
    if fmt is not None and fmt not in PICTURE_FORMATS:
        raise WallError(400, "format must be jpeg or png")
    return side("w"), side("h"), fit, fmt


def picture_box(src_w, src_h, w, h, fit):
    """(scaled width, scaled height, crop) to draw a [src_w]×[src_h] picture in a [w]×[h] box.
    A missing side follows the picture's aspect ratio; a picture is never scaled up. crop is a
    (left, top, right, bottom) box in the scaled picture, or None."""
    if w is None and h is None:
        return src_w, src_h, None
    if w is None or h is None:
        scale = (w / src_w) if w is not None else (h / src_h)
        scale = min(1.0, scale)
        return max(1, round(src_w * scale)), max(1, round(src_h * scale)), None
    if fit == "contain":
        scale = min(1.0, w / src_w, h / src_h)
        return max(1, round(src_w * scale)), max(1, round(src_h * scale)), None
    scale = min(1.0, max(w / src_w, h / src_h))
    scaled_w, scaled_h = max(1, round(src_w * scale)), max(1, round(src_h * scale))
    crop_w, crop_h = min(w, scaled_w), min(h, scaled_h)
    left, top = (scaled_w - crop_w) // 2, (scaled_h - crop_h) // 2
    return scaled_w, scaled_h, (left, top, left + crop_w, top + crop_h)


async def read_bounded(stream, limit):
    """Read an aiohttp-like stream until EOF, raising WallError(502) if it exceeds [limit] bytes.
    `StreamReader.read(n)` returns after a single chunk, so a single call can truncate a multi-chunk
    response; looping until EOF collects the full body while capping buffered bytes at limit + 1."""
    buf = bytearray()
    while True:
        chunk = await stream.read(limit - len(buf) + 1)
        if not chunk:
            return bytes(buf)
        buf.extend(chunk)
        if len(buf) > limit:
            raise WallError(502, "The picture is too large.")


# ---------------------------------------------------------------------------------------------
# Fonts: the faces designs name (`RemoteFontFamily.Named`), from the design server's manifest.
# ---------------------------------------------------------------------------------------------

FONT_FILE = re.compile(r"^([0-9a-f]{64})\.(ttf|otf|woff2?)$")


def font_manifest(manifest):
    """The design server's `fonts.json` for a device: each face also says where to fetch it, by
    its sha256 (`url`), so its bytes are immutable and cached by hash like designs."""
    families = []
    for family in manifest.get("families", []) if isinstance(manifest, dict) else []:
        if not isinstance(family, dict) or not _text(family.get("name")):
            continue
        fonts = []
        for face in family.get("fonts", []):
            if not isinstance(face, dict):
                continue
            sha, file = face.get("sha256"), _text(face.get("file"))
            if not isinstance(sha, str) or not SHA256.match(sha) or not file or "." not in file:
                continue
            ext = file.rsplit(".", 1)[1].lower()
            fonts.append({**face, "url": f"{API}/fonts/{sha}.{ext}"})
        if fonts:
            families.append({**family, "fonts": fonts})
    return {"families": families}


def font_file(manifest, sha):
    """The design server's file name for the face whose sha256 is [sha], or None."""
    for family in manifest.get("families", []) if isinstance(manifest, dict) else []:
        for face in family.get("fonts", []) if isinstance(family, dict) else []:
            if isinstance(face, dict) and face.get("sha256") == sha and _text(face.get("file")):
                file = face["file"]
                if "/" not in file and "\\" not in file and not file.startswith("."):
                    return file
    return None


def blob_url(sha):
    return f"{API}/blobs/{sha}.rc"


def parse_card_ids(raw, known):
    """The `cards` query value (comma separated, or empty for every card) against [known]."""
    if not raw:
        return list(known)
    wanted = [c for c in raw.split(",") if c]
    return [c for c in wanted if c in known]


# ---------------------------------------------------------------------------------------------
# Settings: a dashboard the integration makes for a panel, played like any other. Its choices tap
# through as `navigate` to SETTINGS_PATH, which the device takes as a setting, not a place.
# ---------------------------------------------------------------------------------------------

SETTINGS_DASHBOARD = "terrazzo-settings"
SETTINGS_PATH = f"/{SETTINGS_DASHBOARD}/set/"

# A settings button's slot: a sensor the user can read (the integration picks one), so the button
# has its plain entity design, which only light, switch, sensor and binary_sensor buttons have. Its
# state, name and icon aren't shown; only its slot carries the tap to the button's own action.
SETTINGS_ENTITY = "sensor.terrazzo_settings"

# The card themes (`style=`) a panel can play, as `HaUberTheme.all` lists them in rc-components:
# (id, name, the modes it draws in). A theme with one mode draws in it whatever the panel's mode.
THEMES = (
    ("classic", "Classic", ("light", "dark")),
    ("home-assistant", "Home Assistant", ("light", "dark")),
    ("expressive", "Material 3 Expressive", ("light", "dark")),
    ("trinitron", "Trinitron", ("dark",)),
    ("lcd", "LCD", ("light", "dark")),
    ("braun", "Braun", ("light", "dark")),
    ("nixie", "Nixie", ("dark",)),
    ("console", "Console", ("dark",)),
    ("ikea", "IKEA Showroom", ("light", "dark")),
    ("mushroom", "Mushroom", ("light", "dark")),
    ("bubble", "Bubble", ("light", "dark")),
    ("minimalist", "UI Minimalist", ("light", "dark")),
    ("cupertino", "Control Centre", ("light", "dark")),
    ("catppuccin", "Catppuccin", ("light", "dark")),
    ("obsidian", "Obsidian Minimal", ("light", "dark")),
    ("noctis", "Noctis", ("light", "dark")),
    ("lcars", "LCARS · Starship", ("light", "dark")),
    ("arctic", "Arctic", ("light", "dark")),
    ("aeon", "Aeon", ("light", "dark")),
    ("ev-dash", "EV Dash", ("light", "dark")),
    ("aurora", "Aurora", ("light", "dark")),
    ("engineered", "Engineered", ("light", "dark")),
    ("cockpit", "Cockpit", ("dark",)),
    ("rugged", "Rugged Digital", ("light", "dark")),
)

# The themes that draw best on an ESP32 panel, best first: the settings offer these before the others.
# Chosen by drawing every theme with the panel's own player (wall-panel-rs/README.md, "Which look to use").
RECOMMENDED_THEMES = ("home-assistant", "ev-dash", "classic", "ikea", "braun", "lcd")

# A card's own theme in the settings dashboard: its screen is resolved in it, not the panel's.
THEME_KEY = "terrazzo_theme"
DARK_KEY = "terrazzo_dark"

# Cards from the home dashboard each theme draws, as its preview.
PREVIEW_CARDS = 4
_PREVIEW_SKIP = {"heading", "picture-entity", "picture", "picture-glance", CONDITIONAL_CARD, "markdown"}


def setting_path(key, value):
    """The `navigate` path a settings choice taps through as."""
    return f"{SETTINGS_PATH}{key}/{value}"


def parse_setting(path):
    """(key, value) for a [path] from [setting_path], or None for any other."""
    if not isinstance(path, str) or not path.startswith(SETTINGS_PATH):
        return None
    key, _, value = path[len(SETTINGS_PATH) :].partition("/")
    return (key, value) if key and value else None


def drawn_dark(theme_id, dark):
    """Whether [theme_id] draws dark on a panel set to [dark]: its own mode when it has one."""
    for tid, _, modes in THEMES:
        if tid == theme_id:
            return dark if len(modes) > 1 else modes[0] == "dark"
    return dark


def preview_cards(config, limit=PREVIEW_CARDS):
    """The first cards of [config]'s first view that show entities, for a theme to draw."""
    views = config.get("views") if isinstance(config, dict) else None
    if not isinstance(views, list) or not views or not isinstance(views[0], dict):
        return []
    view = views[0]
    cards = []
    for section in view.get("sections") or [{"cards": view.get("cards") or []}]:
        if isinstance(section, dict):
            cards.extend(c for c in section.get("cards") or [] if isinstance(c, dict))
    out = []

    def walk(cards):
        for card in cards:
            if len(out) == limit:
                return
            if not isinstance(card, dict) or card.get("type") in _PREVIEW_SKIP:
                continue
            # Into grids and stacks for their cards: a whole one would push the theme's buttons off
            # its screen, as would a list taller than two rows.
            if card.get("type") in ("grid", "vertical-stack", "horizontal-stack"):
                walk(card.get("cards") or [])
            elif slot_entries(card) and card_size(card)[1] <= 2:
                out.append({k: v for k, v in card.items() if k not in ("grid_options", "visibility")})

    walk(cards)
    return out


def _choice(name, icon, chosen, key, value, entity=SETTINGS_ENTITY):
    return {
        "type": "button",
        "entity": entity,
        "name": name,
        "icon": "mdi:check-circle" if chosen else icon,
        "tap_action": {"action": "navigate", "navigation_path": setting_path(key, value)},
    }


def _choices(cards):
    # Four across: a dozen dashboards stay two rows, so their heading shares their screen.
    return {"type": "grid", "columns": 4, "square": False, "cards": cards}


def settings_config(dashboards, home, style, dark, preview, entity=SETTINGS_ENTITY):
    """The settings dashboard: a first view with the home dashboard, the mode and a button per
    theme, the [RECOMMENDED_THEMES] before the others, then a view per theme drawing [preview] (cards from the home dashboard) in it, with a
    button to use it and one back to the list. A view per theme, not a screen: a panel loads every
    screen of the view it shows, and two dozen previews at once are more than one holds.

    [dashboards] is [dashboard_list]'s; [home] the panel's home url_path (None: the list's
    default); [style] and [dark] the panel's theme and mode now; [entity] the sensor its buttons
    are bound to."""
    home = home or next((d["url_path"] for d in dashboards if d.get("default")), None)

    def go(name, icon, path, chosen=False):
        card = _choice(name, icon, chosen, "", "", entity)
        card["tap_action"] = {"action": "navigate", "navigation_path": f"/{SETTINGS_DASHBOARD}/{path}"}
        return card

    names = {tid: name for tid, name, _ in THEMES}

    def themes(heading, ids):
        if style in ids:
            heading = f"{heading} · {names[style]}"
        # Eight a grid, two rows: the heading stays with the first, and the screens cut between.
        rows = [ids[i : i + 8] for i in range(0, len(ids), 8)]
        return [
            {"type": "heading", "heading": heading},
            *[_choices([go(names[tid], "mdi:palette-outline", tid, tid == style) for tid in row]) for row in rows],
        ]

    general = [
        {"type": "heading", "heading": "Home dashboard"},
        _choices(
            [
                _choice(d["title"], "mdi:view-dashboard-outline", d["url_path"] == home, "home", d["url_path"], entity)
                for d in dashboards
            ]
        ),
        {"type": "heading", "heading": "Mode"},
        _choices(
            [
                _choice("Light", "mdi:weather-sunny", not dark, "dark", "0", entity),
                _choice("Dark", "mdi:weather-night", dark, "dark", "1", entity),
            ]
        ),
        *themes("Recommended themes", RECOMMENDED_THEMES),
        *themes("More themes", [tid for tid in names if tid not in RECOMMENDED_THEMES]),
    ]
    views = [{"title": "Settings", "path": "settings", "type": "sections", "max_columns": 1, "sections": [{"cards": general}]}]
    for tid, name, _ in THEMES:
        chosen = tid == style
        stack = {
            "type": "vertical-stack",
            THEME_KEY: tid,
            DARK_KEY: drawn_dark(tid, dark),
            "cards": [
                {"type": "heading", "heading": f"{name} · in use" if chosen else name},
                *([{"type": "grid", "columns": 2, "square": False, "cards": preview}] if preview else []),
                _choices(
                    [
                        _choice("In use" if chosen else f"Use {name}", "mdi:palette-outline", chosen, "theme", tid, entity),
                        go("All themes", "mdi:arrow-left", "settings"),
                    ]
                ),
            ],
        }
        # A subview: a panel goes there by its button, not by paging on from the settings.
        views.append(
            {"title": name, "path": tid, "subview": True, "type": "sections", "max_columns": 1, "sections": [{"cards": [stack]}]}
        )
    return {"title": "Settings", LAYOUT_KEY: COMPACT, "views": views}


def theme_of(card):
    """(theme, dark) a settings card is drawn in, or None: its own, not the panel's. [card] is
    returned without the keys that say so, as the design server takes it."""
    if not isinstance(card, dict) or THEME_KEY not in card:
        return None, card
    theme = (card.get(THEME_KEY), bool(card.get(DARK_KEY)))
    return theme, {k: v for k, v in card.items() if k not in (THEME_KEY, DARK_KEY)}


# ---------------------------------------------------------------------------------------------
# Details: a dashboard the integration makes of one entity, as the app's more-info sheet: its card,
# its attributes, and its history. A panel gets there by pressing a card, or by a tap that asks for
# more-info, and plays it like any other.
# ---------------------------------------------------------------------------------------------

DETAILS_PREFIX = "terrazzo-details."
# On a view: its sections start in a column each, though one column has room for them all.
BESIDE = "terrazzo_side_by_side"
# Where its Back button goes: the device goes to where it came from.
BACK = "back"

# A row or a tile that shows something else than its entity's state: {"entity", "attribute" (None: the
# state), "unit"}, or {"entity", "says"} for these words. Its own entity id is made up, so that one
# entity can have several.
READING_OF = "terrazzo_reading_of"
READING = "sensor.terrazzo_reading_"
# A text that is an entity's last changes, newest first. Its content is as many lines as there is
# room for.
CHANGES_OF = "terrazzo_changes_of"
CHANGES_ROOM = 9
# The same beside graphs of two lines or more, and on a screen without graphs.
SHORT_CHANGES_ROOM = 3
LONG_CHANGES_ROOM = 20
# How far back they go, in hours. A graph of the same time stands beside the last day's.
DETAILS_HOURS = 168

_TEMPERATURES = (
    ("current_temperature", "Current"),
    ("temperature", "Target"),
    ("target_temp_low", "Target low"),
    ("target_temp_high", "Target high"),
)
# The attributes that are a domain's readings, as (attribute, name). The state of these is a mode, or
# on and off. After `AttributeHistory.kt`, but for a light's brightness, which Home Assistant doesn't
# record.
_CHARTED = {
    "climate": _TEMPERATURES,
    "water_heater": _TEMPERATURES,
    "humidifier": (("current_humidity", "Current"), ("humidity", "Target")),
    "weather": (
        ("temperature", "Temperature"),
        ("humidity", "Humidity"),
        ("wind_speed", "Wind"),
        ("pressure", "Pressure"),
    ),
    "cover": (("current_position", "Position"),),
    "valve": (("current_position", "Position"),),
    "fan": (("percentage", "Speed"),),
}
_IN_DEGREES = {"climate", "water_heater", "weather"}
# The attribute that says what unit one of these is in, where that isn't the domain's.
_UNIT_ATTRIBUTES = {"wind_speed": "wind_speed_unit", "pressure": "pressure_unit"}

# The domains whose details have a card with controls. Any other gets a tile that only shows: a tap
# there would open a garage door that the dashboard asks about first.
_DETAILS_CARDS = {
    "climate": "thermostat",
    "humidifier": "humidifier",
    "light": "light",
    "media_player": "media-control",
    "weather": "weather-forecast",
}

# Attributes that say nothing to a person, or that the screen shows already.
_DULL_ATTRIBUTES = (
    "attribution", "assumed_state", "brightness", "color_mode", "current_humidity",
    "current_position", "current_temperature", "device_class", "editable", "entity_picture",
    "friendly_name", "humidity", "hvac_action", "icon", "id", "is_closed", "last_reset", "options",
    "percentage", "restored", "state_class", "supported_features", "target_temp_high",
    "target_temp_low", "target_temp_step", "temperature", "temperature_unit", "unit_of_measurement",
)
# How many lines of them there is room for under a tile, under a card with controls, and under one of
# those with a dial.
_ATTRIBUTE_LINES = 8
_FEW_ATTRIBUTE_LINES = 3
_DIAL_ATTRIBUTE_LINES = 2
_DIALS = {"thermostat", "humidifier", "light"}
# The letters in a line of a text in one of the two columns of an 800 dp wide panel, whose scroll bar
# leaves 776.
_LINE_LETTERS = ((776 - ROW_GAP) // 2 - CARD_PADDING) // TEXT_LETTER


def details_path(entity):
    """The dashboard of [entity]'s details."""
    return f"{DETAILS_PREFIX}{entity}"


def details_entity(url_path):
    """The entity whose details the dashboard [url_path] is, or None for any other dashboard."""
    if not isinstance(url_path, str) or not url_path.startswith(DETAILS_PREFIX):
        return None
    entity = url_path[len(DETAILS_PREFIX) :]
    return entity if _is_entity_id(entity) else None


def _is_numeric(entity, state, attributes):
    if "unit_of_measurement" in attributes or "state_class" in attributes:
        return True
    return domain_of(entity) in ("counter", "input_number", "number") or (
        domain_of(entity) == "sensor" and _finite(state) is not None
    )


def _charted(entity, state, attributes, unit):
    """What to draw of [entity]'s history, as (name, [READING_OF]): its state when that is a number,
    or the attributes that are its readings. [unit] is the home's of temperature."""
    if _is_numeric(entity, state, attributes):
        measured = _text(attributes.get("unit_of_measurement"))
        name = _text(attributes.get("friendly_name")) or entity
        return [(name, {"entity": entity, "attribute": None, "unit": measured})]
    domain = domain_of(entity)
    degrees = _text(attributes.get("temperature_unit")) or unit

    def unit_of(attribute):
        if attribute in _UNIT_ATTRIBUTES:
            return _text(attributes.get(_UNIT_ATTRIBUTES[attribute]))
        return degrees if domain in _IN_DEGREES and attribute != "humidity" else "%"

    return [
        (name, {"entity": entity, "attribute": attribute, "unit": unit_of(attribute)})
        for attribute, name in _CHARTED.get(domain, ())
        # A fan that is off has no speed. A thermostat has only the targets of its mode.
        if attributes.get(attribute) is not None or (domain == "fan" and attribute in attributes)
    ]


def _attributes_text(entity, lines):
    """The template of when [entity] was last heard of, and of its first attributes that fit in
    [lines]. One too long for a line takes two.
    A template, so that its dashboard stays the same while they change."""
    dull = ", ".join(f"'{name}'" for name in _DULL_ATTRIBUTES)
    return (
        f"{{%- set s = states['{entity}'] -%}}{{%- if s -%}}"
        "Updated {{ (s.last_updated | as_local).strftime('%a %-d %b, %H:%M') }}"
        "{%- set ns = namespace(left=" + str(lines) + ") -%}"
        "{%- for name, value in s.attributes.items() -%}"
        "{%- if ns.left > 0 and name not in [" + dull + "]"
        " and not name.startswith(('min_', 'max_'))"
        " and not name.endswith('_step') and name | length < 41 and (value is string or value is number)"
        " and value | string | length in range(1, 41)"
        " and '://' not in value | string and not (value | string).startswith('/') -%}"
        # A time, such as the sun's next rising.
        "{%- set is_time = value is string and value is match('\\\\d{4}-\\\\d\\\\d-\\\\d\\\\dT') -%}"
        "{%- set at = as_datetime(value, none) if is_time else none -%}"
        "{%- set says = ('Yes' if value else 'No') if value is boolean"
        " else (at | as_local).strftime('%a %-d %b, %H:%M') if at"
        " else value | round(2) if value is float else value -%}"
        "{%- set line = (name | replace('_', ' ') | capitalize) ~ ': ' ~ says -%}"
        "{%- set takes = 2 if line | length > " + str(_LINE_LETTERS) + " else 1 -%}"
        "{%- if takes <= ns.left -%}{%- set ns.left = ns.left - takes -%}{{ '\n' ~ line }}{%- endif -%}"
        "{%- endif -%}{%- endfor -%}{%- endif -%}"
    )


def details_config(entity, state, attributes, unit):
    """The dashboard of [entity]'s details, from its [state] and [attributes] now. It depends only on
    what kind of thing the entity is, so it is the same one while they change."""
    name = _text(attributes.get("friendly_name")) or entity
    # A tile, as the shortest thing with an action.
    back = {
        "type": "tile",
        "entity": f"{READING}back",
        "name": "Back",
        READING_OF: {"entity": entity, "says": "To the dashboard"},
        "icon": "mdi:arrow-left",
        "tap_action": {"action": "navigate", "navigation_path": f"/{details_path(entity)}/{BACK}"},
    }
    kind = _DETAILS_CARDS.get(domain_of(entity))
    about = {"type": kind or "tile", "entity": entity}
    if kind in (None, "weather-forecast"):
        # Its tap would open these details again.
        about["tap_action"] = {"action": "none"}
    lines = _DIAL_ATTRIBUTE_LINES if kind in _DIALS else _FEW_ATTRIBUTE_LINES if kind else _ATTRIBUTE_LINES
    left = [
        {"type": "heading", "heading": name},
        {**about, "grid_options": {"columns": GRID_COLUMNS, "rows": card_size(about)[1]}},
        {"type": "markdown", "content": _attributes_text(entity, lines)},
        back,
    ]
    charted = _charted(entity, state, attributes, unit)
    numbers = iter(range(1, 100))

    def graph(hours):
        rows = [
            {"entity": f"{READING}{next(numbers)}", "name": label, READING_OF: source}
            for label, source in charted
        ]
        return {"type": "history-graph", "hours_to_show": hours, "entities": rows}

    right = [{"type": "heading", "heading": "History"}]
    if charted:
        right.append(graph(GRAPH_HOURS))
    if not _is_numeric(entity, state, attributes):
        few = SHORT_CHANGES_ROOM if len(charted) > 1 else CHANGES_ROOM
        room = few if charted else LONG_CHANGES_ROOM
        right.append({"type": "markdown", CHANGES_OF: entity, "content": "\n".join(["-"] * room)})
    if charted:
        right.append(graph(DETAILS_HOURS))
    view = {"title": name, "path": "details", "type": "sections", "max_columns": 2, BESIDE: True}
    return {"title": name, LAYOUT_KEY: COMPACT, "views": [{**view, "sections": [{"cards": left}, {"cards": right}]}]}


def reading_sources(card):
    """The rows and tiles of [card] that show another entity's reading: made-up entity id → its
    [READING_OF]."""
    return {
        entity: config[READING_OF]
        for entity, config in slot_entries(card) or []
        if isinstance(config, dict) and isinstance(config.get(READING_OF), dict)
    }


def reading(source, state, attributes):
    """What a [READING_OF] says of an entity with this [state] and [attributes], as a state's text."""
    if "says" in source:
        return source["says"]
    attribute = source.get("attribute")
    if attribute is None:
        return state
    if state == "off" and domain_of(source["entity"]) == "fan":
        return "0"
    value = _finite(attributes.get(attribute))
    if value is None or state == "unavailable":
        return "unavailable"
    number = round(value, 1)
    return str(int(number) if number == int(number) else number)


def reading_attributes(source):
    """The attributes of the made-up entity that a [READING_OF] is sent as. Its name is the row's."""
    return {"unit_of_measurement": source["unit"]} if source.get("unit") else {}


def changes_of(card):
    """The entities whose last changes a text of [card] is."""
    if not isinstance(card, dict):
        return []
    out = [card[CHANGES_OF]] if _text(card.get(CHANGES_OF)) else []
    for child in card["cards"] if isinstance(card.get("cards"), list) else []:
        out.extend(changes_of(child))
    return out


def with_changes(card, texts):
    """[card] with the last changes of its [CHANGES_OF] entities, from [texts], written in."""
    if not isinstance(card, dict):
        return card
    out = dict(card)
    entity = out.pop(CHANGES_OF, None)
    if entity in texts:
        room = len(str(card.get("content")).splitlines())
        out["content"] = "\n".join(texts[entity].splitlines()[:room])
    if isinstance(card.get("cards"), list):
        out["cards"] = [with_changes(child, texts) for child in card["cards"]]
    return out


def last_changes(points, since, count=LONG_CHANGES_ROOM):
    """The last [count] times after [since] that an entity's state became another, newest first.
    [points] are its recorded (time, state), oldest first. The recorder's first is what it was
    [since] then, which is no change."""
    out = []
    for at, state in points:
        if not out or out[-1][1] != state:
            out.append((at, state))
    return [change for change in out if change[0] > since][: -count - 1 : -1]


def changes_text(changes, now):
    """[changes], (local time, what it says) newest first, as a text's lines. [now] is local too. A
    change is one line, so what it says is cut where it is longer."""
    if not changes:
        return "Nothing was recorded in the last 7 days."
    out = []
    for at, says in changes:
        days = (now.date() - at.date()).days
        day = {0: "Today", 1: "Yesterday"}.get(days) or at.strftime("%a %d %b")
        line = f"{day} {at.strftime('%H:%M')}  {says}"
        out.append(line if len(line) <= _LINE_LETTERS else f"{line[: _LINE_LETTERS - 1].rstrip()}…")
    return "\n".join(out)


def without_own_keys(card):
    """[card] without what only this file reads, as a design server takes it."""
    if isinstance(card, list):
        return [without_own_keys(item) for item in card]
    if not isinstance(card, dict):
        return card
    return {k: without_own_keys(v) for k, v in card.items() if k not in (READING_OF, CHANGES_OF, OWN_SHAPE, LAYOUT_KEY)}
