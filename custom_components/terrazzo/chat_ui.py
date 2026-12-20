"""Cards with working controls in the Terrazzo chat, as A2UI (docs/architecture/assist-rich-ui.md).

`show_controls` answers with the cards for the entities the person asked about, on a dashboard or
not, as one A2UI v0.9 surface: `createSurface` on Terrazzo's catalog, then `updateComponents` with a
`Column` of `HaCard`s. An `HaCard` names a Lovelace card config and its entities (`slots`), never a
state: the app draws it as a dashboard draws that card (its design, the person's own picks, live
states), and a tap runs the card's own action as the person. Until the cards are Livery contracts
(`livery-migration.md`), the app selects the template itself; then each card also names its exact
template by sha256.

Plain data, nothing from Home Assistant, so it is tested on its own
(home-assistant/test/chat_ui_test.py).
"""

A2UI_VERSION = "v0.9"
CATALOG_ID = "https://ha.coo.ee/a2ui/catalog/ha-cards-v1"
TOOL = "show_controls"


def catalogs_of(capabilities):
    """The A2UI catalog ids a client says it draws: `a2uiClientCapabilities` as A2UI sends it
    (`{"v0.9": {"supportedCatalogIds": [...]}}`, or v1.0's `{"1.0": {...}}`), or the bare inner
    object. A client that says nothing draws nothing, so its agent is offered no UI tool."""
    if not isinstance(capabilities, dict):
        return frozenset()
    found = set()
    for inner in [capabilities, *capabilities.values()]:
        ids = inner.get("supportedCatalogIds") if isinstance(inner, dict) else None
        if isinstance(ids, list):
            found.update(i for i in ids if isinstance(i, str))
    return frozenset(found)
# Cards one reply shows: a room's worth, not a whole house.
MAX_CARDS = 6
# Entity ids one call may name; more are dropped before matching.
MAX_IDS = 20

SPEC = {
    "name": TOOL,
    "description": (
        "Shows the person cards with working controls for entities, under your reply in the "
        "Terrazzo app: a thermostat's dial, a light's switch and brightness, a media player's "
        "buttons, a sensor's value, each in the person's own card design and kept live. Use it "
        "whenever they ask to see, check or adjust something (on a dashboard or not), alone or "
        "with your Assist tools, and after you change a device so they can see and fine-tune it. "
        "Give entity_ids (from find_entities, home_overview or what is on screen), or query to "
        f"match by name. Shows at most {MAX_CARDS}. Don't list the cards again in words: say "
        "what matters in a sentence."
    ),
    "inputSchema": {
        "type": "object",
        "properties": {
            "entity_ids": {
                "type": "array",
                "items": {"type": "string"},
                "description": "The entities to show, e.g. ['climate.hall', 'light.kitchen'].",
            },
            "query": {
                "type": "string",
                "description": "Words to match in entity names instead, e.g. 'kitchen lights'.",
            },
            "title": {"type": "string", "description": "An optional heading over the cards."},
        },
        "additionalProperties": False,
    },
    "annotations": {"readOnlyHint": True, "openWorldHint": False},
}

# The card a chat shows for an entity of each domain: the first of the app's own suggestions for a
# new card (`DashboardDraft.suggestedTypes`), so the chat and a fresh dashboard card agree.
_CARD_TYPES = {
    "climate": "thermostat",
    "humidifier": "humidifier",
    "script": "button",
    "scene": "button",
    "button": "button",
    "input_button": "button",
    "media_player": "media-control",
    "weather": "weather-forecast",
    "alarm_control_panel": "alarm-panel",
    "camera": "picture-entity",
    "image": "picture-entity",
    # A to-do list's items and a calendar's events aren't in their states: a dashboard fetches
    # them as it loads, a chat card has nobody to yet. Until it does they are tiles, which show
    # what the state says (items left; an event on now) rather than an empty list. Then:
    # "todo": "todo-list", "calendar": "calendar" (which takes `entities`).
}
# Card types that take a list of entities rather than one.
_LIST_CARDS = {"calendar"}


def domain_of(entity_id):
    return entity_id.split(".", 1)[0] if isinstance(entity_id, str) and "." in entity_id else ""


def card_for(entity_id):
    """The Lovelace card the chat shows for [entity_id]."""
    card_type = _CARD_TYPES.get(domain_of(entity_id), "tile")
    if card_type in _LIST_CARDS:
        return {"type": card_type, "entities": [entity_id]}
    if card_type == "weather-forecast":
        # A dashboard fetches its weather cards' forecasts as it loads; a chat card has nobody to
        # fetch them yet, so it shows the conditions now rather than an empty forecast strip.
        return {"type": card_type, "entity": entity_id, "show_forecast": False}
    return {"type": card_type, "entity": entity_id}


def requested_ids(arguments):
    """[arguments]' `entity_ids` as well-formed ids, each once, in order, at most `MAX_IDS`: a list,
    or one string of ids separated by commas or spaces (what a small model sometimes sends)."""
    raw = arguments.get("entity_ids")
    if isinstance(raw, str):
        raw = raw.replace(",", " ").split()
    if not isinstance(raw, (list, tuple)):
        return []
    seen = []
    for entity_id in raw:
        if isinstance(entity_id, str):
            entity_id = entity_id.strip()
            if domain_of(entity_id) and entity_id not in seen:
                seen.append(entity_id)
        if len(seen) >= MAX_IDS:
            break
    return seen


def surface(surface_id, cards, title=None):
    """One A2UI surface of [cards] (Lovelace configs, each with the entities it shows): its
    messages, in order, as `{version, surfaceId, messages}`."""
    children = []
    components = []
    if title:
        components.append({"id": "title", "component": "Text", "text": title[:80], "variant": "h5"})
        children.append("title")
    for index, (card, slots) in enumerate(cards[:MAX_CARDS]):
        component_id = f"card{index}"
        components.append({"id": component_id, "component": "HaCard", "card": card, "slots": list(slots)})
        children.append(component_id)
    components.insert(0, {"id": "root", "component": "Column", "children": children})
    return {
        "version": A2UI_VERSION,
        "surfaceId": surface_id,
        "messages": [
            {"version": A2UI_VERSION, "createSurface": {"surfaceId": surface_id, "catalogId": CATALOG_ID}},
            {"version": A2UI_VERSION, "updateComponents": {"surfaceId": surface_id, "components": components}},
        ],
    }


def show(arguments, entity, search, surface_id):
    """What `show_controls` answers for [arguments]: [entity] reads one entity the person may read
    (or None), [search] matches names (`mcp.search` over what they may read). The model reads
    `shown`; the app draws `a2ui`. An error names what to fix."""
    arguments = arguments if isinstance(arguments, dict) else {}
    wanted = requested_ids(arguments)
    query = arguments.get("query")
    query = query.strip() if isinstance(query, str) else ""
    found, missing = [], []
    for entity_id in wanted:
        state = entity(entity_id)
        if state is None:
            missing.append(entity_id)
        else:
            found.append(state)
    if not wanted and query:
        found = list(search(query))
    if not wanted and not query:
        return {"error": "Give entity_ids, or a query to match names"}
    if not found:
        what = ", ".join(missing) if missing else f"'{query}'"
        return {"error": f"No entity for {what}; use find_entities"}
    found = found[:MAX_CARDS]
    title = arguments.get("title")
    result = {
        "shown": [_shown(state) for state in found],
        "a2ui": surface(
            surface_id,
            [(card_for(state["entity_id"]), [state["entity_id"]]) for state in found],
            title.strip() if isinstance(title, str) and title.strip() else None,
        ),
        "note": "The person sees these cards with working controls under your reply.",
    }
    if missing:
        result["missing"] = missing
    return result


def _shown(state):
    attributes = state.get("attributes") or {}
    name = attributes.get("friendly_name")
    unit = attributes.get("unit_of_measurement")
    value = str(state.get("state", ""))
    return {
        "entity_id": state["entity_id"],
        "name": name if isinstance(name, str) and name.strip() else state["entity_id"],
        "state": f"{value} {unit}" if isinstance(unit, str) and unit else value,
    }

