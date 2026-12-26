"""The agent's two tools for what happened in the home and what happens by itself: `get_history` and
`get_automations`. Plain data and functions, nothing from Home Assistant, so the rules are tested
without it; `past_reader.py` reads the home.

Both only read. History is each person's as they may read the entity; automations are an
administrator's, as Home Assistant's own automation editor is.
"""

import re

GET_HISTORY = "get_history"
GET_AUTOMATIONS = "get_automations"

DEFAULT_HOURS = 24
# Home Assistant keeps ten days of states unless told otherwise.
MAX_HOURS = 240
MAX_POINTS = 24
MAX_CHANGES = 30
# How many automations come with their whole configuration.
MAX_CONFIGS = 5
MAX_LISTED = 60

HISTORY_SPEC = {
    "name": GET_HISTORY,
    "description": (
        "What an entity did: a number's lowest and highest value with when, and its course; anything "
        "else's changes, newest first, each with what caused it when Home Assistant knows (an "
        "automation, an action, a person). Use it for past values, for when something last happened, "
        "and for why it did."
    ),
    "inputSchema": {
        "type": "object",
        "properties": {
            "entity_id": {"type": "string", "description": "The entity, from find_entities."},
            "hours": {
                "type": "integer",
                "minimum": 1,
                "maximum": MAX_HOURS,
                "description": f"How far back, {DEFAULT_HOURS} by default and at most {MAX_HOURS}.",
            },
        },
        "required": ["entity_id"],
        "additionalProperties": False,
    },
    "annotations": {"readOnlyHint": True, "openWorldHint": False},
}

AUTOMATIONS_SPEC = {
    "name": GET_AUTOMATIONS,
    "description": (
        "The home's automations: what starts each, its conditions and what it does. Give entity_id for "
        "the ones a device has a part in (or one automation), query to look by name, or neither to "
        "list them all. It only reads."
    ),
    "inputSchema": {
        "type": "object",
        "properties": {
            "entity_id": {"type": "string", "description": "A device's entity, or an automation's."},
            "query": {"type": "string", "description": "Words in an automation's name or description."},
        },
        "additionalProperties": False,
    },
    "annotations": {"readOnlyHint": True, "openWorldHint": False},
}

PROMPT = (
    "- get_history says how an entity's value ran, when it last changed and what caused that: use it for "
    "anything about the past, and for why something happened, before you say you can't tell."
)
AUTOMATIONS_PROMPT = (
    "- get_automations says what each automation does and which ones a device has a part in. It can't "
    "make or change one."
)

_ENTITY = re.compile(r"\b[a-z_]+\.[a-z0-9_]+\b")
_NOT_A_VALUE = (None, "unknown", "unavailable", "")
_SECRET = ("webhook_id", "token", "password", "api_key", "secret", "authorization")


def hours_of(arguments):
    """How far back a call asks for, held to what there can be."""
    hours = arguments.get("hours")
    if isinstance(hours, bool) or not isinstance(hours, (int, float)):
        return DEFAULT_HOURS
    return max(1, min(MAX_HOURS, int(hours)))


def number(state):
    """[state] as a number, or None."""
    try:
        value = float(state)
    except (TypeError, ValueError):
        return None
    return value if value == value and abs(value) != float("inf") else None


def is_numeric(rows, unit):
    """Whether `[(time, state)]` is a number's course: it has a unit, or nothing but numbers."""
    values = [state for _, state in rows if state not in _NOT_A_VALUE]
    return bool(values) and all(number(state) is not None for state in values) and (
        unit is not None or len(set(values)) > 2
    )


def course(rows, unit, when, start=None):
    """A number's `[(time, state)]`, oldest first, as its extremes and at most [MAX_POINTS] points;
    [when] writes a time. A row at [start] is the value it had then, not a change."""
    known = [(at, number(state)) for at, state in rows if number(state) is not None]
    # The recorder also has a row for each change of an attribute alone.
    known = [row for i, row in enumerate(known) if i == 0 or row[1] != known[i - 1][1]]
    low = min(known, key=lambda row: row[1])
    high = max(known, key=lambda row: row[1])
    # Even steps through the changes, always with the last.
    step = max(1, -(-len(known) // MAX_POINTS))
    points = known[::-1][::step][::-1]
    return {
        "unit": unit,
        "lowest": {"value": low[1], "at": when(low[0])},
        "highest": {"value": high[1], "at": when(high[0])},
        "latest": {"value": known[-1][1], "at": when(known[-1][0])},
        "recorded_since": when(known[0][0]),
        "changes": sum(start is None or at > start for at, _ in known),
        "points": [[when(at), value] for at, value in points],
    }


def cause(row, can_read, user_id):
    """What the logbook's [row] says caused a change, in words, or None. An entity the person may
    not read ([can_read]) stays unnamed, and so does another person."""
    by = row.get("context_entity_id")
    if by and by != row.get("entity_id"):
        if not can_read(by):
            return "something you can't see"
        name = row.get("context_name") or row.get("context_entity_id_name") or by
        kind = by.split(".", 1)[0]
        source = str(row.get("context_source") or "")
        if not all(can_read(one) for one in _ENTITY.findall(source)):
            source = ""
        return f"{kind} {name} ({by})" + (f", started by {source}" if source else "")
    if who := row.get("context_user_id"):
        return "you" if who == user_id else "another person"
    if row.get("context_service"):
        return f"the action {row.get('context_domain')}.{row['context_service']}"
    if row.get("context_name") and row.get("context_domain") not in (None, "homeassistant"):
        return str(row["context_name"])
    return None


def changes(rows, when, can_read, user_id):
    """The logbook's [rows] of one entity, oldest first, as its newest changes."""
    listed = []
    for row in reversed(rows):
        if row.get("state") is None:
            continue
        by = cause(row, can_read, user_id)
        listed.append({"at": when(row["when"]), "state": row["state"], **({"because": by} if by else {})})
    return {"changes": listed[:MAX_CHANGES], **({"more": len(listed) - MAX_CHANGES} if len(listed) > MAX_CHANGES else {})}


def plain_changes(rows, when, start):
    """`[(time, state)]`, oldest first, as its newest changes with no causes: where the logbook has
    none. The recorder puts the state an entity already had at [start], which is no change."""
    kept = [row for i, row in enumerate(rows) if row[0] > start and (i == 0 or row[1] != rows[i - 1][1])]
    if not kept:
        return {
            "changes": [],
            "note": f"It didn't change in that time, only before it. A call can go back {MAX_HOURS} hours at most.",
        }
    return changes([{"when": at, "state": state} for at, state in kept], when, lambda _: False, None)


def without_secrets(config):
    """An automation's [config] with its secrets blanked: the model doesn't need them."""
    if isinstance(config, dict):
        return {
            key: "(hidden)" if any(word in str(key).lower() for word in _SECRET) else without_secrets(value)
            for key, value in config.items()
        }
    if isinstance(config, (list, tuple)):
        return [without_secrets(value) for value in config]
    return config if config is None or isinstance(config, (str, int, float, bool)) else str(config)


def matches(automation, query):
    """Whether every word of [query] is in the [automation]'s name or description."""
    config = automation.get("config") or {}
    text = f"{automation['name']} {config.get('description') or ''} {automation['entity_id']}".casefold()
    return all(word in text for word in str(query or "").casefold().split())


def automations(found):
    """[found] as the tool answers it: with their configurations while there are few."""
    if len(found) <= MAX_CONFIGS:
        return {"automations": [{**a, "config": without_secrets(a.get("config"))} for a in found]}
    listed = [{key: value for key, value in a.items() if key != "config"} for a in found[:MAX_LISTED]]
    return {
        "automations": listed,
        **({"more": len(found) - MAX_LISTED} if len(found) > MAX_LISTED else {}),
        "next": "Call again with one's entity_id, a device's, or a query for what it does.",
    }
