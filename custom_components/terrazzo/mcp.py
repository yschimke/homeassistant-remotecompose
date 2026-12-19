"""The MCP protocol and tools for one Home Assistant instance, free of Home Assistant imports.

`mcp_view.py` serves this over MCP's Streamable HTTP transport and supplies the `home` object; the
tests drive it with a fake one. Only stateless request/response JSON is spoken: no sessions, no
server-sent events, no batching, which every current MCP client accepts.
"""
import base64
import hashlib
import json
import re

# A tool result's PNG bytes under this key become MCP image content.
IMAGE = "_png"

# Newest first; an older client gets its own version back when this server speaks it.
PROTOCOL_VERSIONS = ("2025-11-25", "2025-06-18", "2025-03-26")

# An agent may read these but never switch them, the same rule as the Android app's AppFunctions.
READ_ONLY_DOMAINS = frozenset({"lock", "alarm_control_panel"})
SEARCH_LIMIT = 25

PARSE_ERROR = -32700
INVALID_REQUEST = -32600
METHOD_NOT_FOUND = -32601
INVALID_PARAMS = -32602


class ToolError(Exception):
    """A tool's failure, reported to the agent as an `isError` result rather than a protocol error."""


class Unauthorized(ToolError):
    """Home Assistant's permissions don't let the pinned user do this."""


class SessionClosed(ToolError):
    """The edit session was applied or discarded; drafting goes on in a new one on [url_path]."""

    def __init__(self, message, url_path):
        super().__init__(message)
        self.url_path = url_path


def _entity_id_schema(description):
    return {
        "type": "object",
        "properties": {"entity_id": {"type": "string", "description": description}},
        "required": ["entity_id"],
        "additionalProperties": False,
    }


_SWITCH_NOTE = (
    " Returns the entity as it was before the call; Home Assistant reports the new state shortly"
    " after. Locks and alarm panels are refused."
)

TOOLS = [
    {
        "name": "find_entities",
        "title": "Find entities",
        "description": (
            "Finds this Home Assistant's entities (lights, switches, sensors, scenes, scripts and "
            "others) by name, best match first, with their current state. Call it first to turn "
            "what the user said into an entity_id."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {
                    "type": "string",
                    "description": "Words to match in the name or entity id, e.g. 'kitchen light'. "
                    "Omit to list entities.",
                },
                "domain": {
                    "type": "string",
                    "description": "Only this domain, e.g. 'light', 'switch', 'sensor', 'scene'.",
                },
            },
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "get_entity_state",
        "title": "Get entity state",
        "description": "Reads one entity's current state, unit and attributes.",
        "inputSchema": _entity_id_schema("The entity id, e.g. 'sensor.living_room_temperature'."),
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "turn_on",
        "title": "Turn on",
        "description": "Turns an entity on (a light, switch, fan or similar), or runs a scene or script."
        + _SWITCH_NOTE,
        "inputSchema": _entity_id_schema("The entity id, e.g. 'light.kitchen' or 'scene.movie'."),
        "annotations": {"readOnlyHint": False, "destructiveHint": False, "openWorldHint": False},
    },
    {
        "name": "turn_off",
        "title": "Turn off",
        "description": "Turns an entity off (a light, switch, fan or similar)." + _SWITCH_NOTE,
        "inputSchema": _entity_id_schema("The entity id, e.g. 'light.kitchen'."),
        "annotations": {"readOnlyHint": False, "destructiveHint": False, "openWorldHint": False},
    },
    {
        "name": "toggle",
        "title": "Toggle",
        "description": "Toggles an entity between on and off." + _SWITCH_NOTE,
        "inputSchema": _entity_id_schema("The entity id, e.g. 'switch.coffee_machine'."),
        "annotations": {"readOnlyHint": False, "destructiveHint": False, "openWorldHint": False},
    },
    {
        "name": "list_dashboards",
        "title": "List dashboards",
        "description": (
            "Lists this Home Assistant's Lovelace dashboards, with each one's link in the Terrazzo "
            "panel."
        ),
        "inputSchema": {"type": "object", "properties": {}, "additionalProperties": False},
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "get_dashboard",
        "title": "Get dashboard",
        "description": (
            "Reads a Lovelace dashboard's configuration: its views and cards, and the entities "
            "they show, with its revision for a submit_draft without a session_id."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "url_path": {
                    "type": "string",
                    "description": "The dashboard's url_path from list_dashboards. Omit for the "
                    "default Overview dashboard.",
                }
            },
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
]

_SESSION_ID = {
    "type": "string",
    "description": "The edit session's id, from list_edit_sessions, the person's prompt or start_edit_session.",
}

EDIT_TOOLS = [
    {
        "name": "list_edit_sessions",
        "title": "Find open dashboard edits",
        "description": "Lists open edit requests and notes on dashboards this user can see, newest first. Use get_edit_session to inspect a request before drafting.",
        "inputSchema": {"type": "object", "properties": {}, "additionalProperties": False},
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "start_edit_session",
        "title": "Start a dashboard edit",
        "description": (
            "Opens an edit session on a dashboard for a change the user asked for, or on a new "
            "dashboard (new_dashboard_title) that applying its draft creates, and returns the "
            "dashboard's current config (dashboard) so you can draft straight away. Drafts you "
            "submit to it are previewed and applied by a person; nothing you do saves the "
            "dashboard. Skip this when the user gave you a session id, or when you already have "
            "the config: submit_draft without a session_id opens the session itself."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "url_path": {
                    "type": "string",
                    "description": "The dashboard's url_path from list_dashboards. Omit for the "
                    "default Overview dashboard.",
                },
                "new_dashboard_title": {
                    "type": "string",
                    "description": "Build a new dashboard with this title instead of editing one "
                    "(url_path is then ignored). It starts empty; submit its whole config.",
                },
                "request": {"type": "string", "description": "What the user wants changed."},
            },
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": False, "destructiveHint": False, "openWorldHint": False},
    },
    {
        "name": "get_edit_session",
        "title": "Get a dashboard edit",
        "description": (
            "Reads an edit session: the request, the dashboard's current config, your latest draft, "
            "and the person's notes on it. Read the notes before submitting again."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {"session_id": _SESSION_ID},
            "required": ["session_id"],
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "find_designs",
        "title": "Find card designs for an entity",
        "description": (
            "Lists harc's card designs made for an entity's device or kind (a garage door drawn as "
            "the door itself, a printer's own controls, or a multi-entity device fascia), best fit "
            "first, each with the card config that draws it: a custom:remote-compose-card wrapping "
            "a Home Assistant card, with the design's design_id. Multi-entity packs also list their "
            "contract `inputs` (and optional `actions`) so you can bind helper/virtual entities with "
            "`bindings:` (and `actions:` / `device_id:`). Give entity_id, query, or both: query "
            "searches designs by words in their title, id and device (e.g. dishwasher, bosch), for "
            "helper or bridged entities whose device isn't the one a design names. Results list "
            "different devices before a second style of one; each says its variant and the "
            "device's other variants, and variant narrows a search to one style. An empty list "
            "means Home Assistant's own cards are the right choice. A UI Builder design's URL "
            "(https://ui.coo.ee/<id> or …/ui-builder/<id>) or user:<id> as query answers with the "
            "design_id it draws by and whether the app can draw it yet."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "entity_id": {
                    "type": "string",
                    "description": "The entity to find designs for, e.g. cover.garage_door.",
                },
                "query": {
                    "type": "string",
                    "description": "Words to search designs for, e.g. dishwasher or bosch; or a "
                    "UI Builder design's URL or user:<id>.",
                },
                "variant": {
                    "type": "string",
                    "description": "Only designs in this style, e.g. fascia, default or glasses: "
                    "the variants a result lists.",
                },
            },
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": True},
    },
    {
        "name": "get_card_guide",
        "title": "Get the card guide",
        "description": (
            "How to write a dashboard harc draws well: the card types it draws natively, how to "
            "size cards, and where to see harc's card designs."
        ),
        "inputSchema": {"type": "object", "properties": {}, "additionalProperties": False},
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "submit_draft",
        "title": "Submit a dashboard draft",
        "description": (
            "Submits the complete new dashboard config to an edit session, with a one-line summary "
            "of the change. A person previews it with live cards and applies it; it isn't saved by "
            "this call. Every entity it names must exist in this home. A session whose scope is "
            "a section (get_edit_session's scope) takes changes to that section only. Without a "
            "session_id it first opens one, as start_edit_session would (url_path with the "
            "revision get_dashboard gave, or new_dashboard_title, and request), and returns its "
            "session_id: one call instead of two."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "session_id": {
                    "type": "string",
                    "description": "The edit session's id. Omit it to open one for this draft.",
                },
                "url_path": {
                    "type": "string",
                    "description": "Without a session_id: the dashboard's url_path from "
                    "list_dashboards. Omit for the default Overview dashboard.",
                },
                "revision": {
                    "type": "string",
                    "description": "Without a session_id, for an existing dashboard: the revision "
                    "get_dashboard returned with the config this draft changes.",
                },
                "new_dashboard_title": {
                    "type": "string",
                    "description": "Without a session_id: a new dashboard with this title instead.",
                },
                "request": {
                    "type": "string",
                    "description": "Without a session_id: what the user asked for.",
                },
                "config": {
                    "type": "object",
                    "description": "The whole dashboard config: an object with a views list, "
                    "keeping every view, section and card the user didn't ask to change.",
                },
                "summary": {"type": "string", "description": "One line: what changed."},
            },
            "required": ["config"],
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": False, "destructiveHint": False, "openWorldHint": False},
    },
]
EDIT_TOOLS += [
    {
        "name": "await_request",
        "title": "Listen for dashboard requests",
        "description": (
            "Waits up to 25 s for edit sessions the person starts in the app after cursor (0 at "
            "first), and returns them. While you listen, the person starts a request with "
            "nothing to copy. Work each one (get_edit_session, submit_draft, await_feedback), "
            "then call this again with the returned cursor."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "since": {"type": "number", "description": "The cursor from the last call; 0 at first."},
            },
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "await_feedback",
        "title": "Wait for the person's feedback",
        "description": (
            "Waits up to 25 s for the person's notes on an edit session after cursor (0 at "
            "first). The person watches each draft in the app and comments, sometimes on one card "
            "(target). Call it again with the returned cursor until it returns feedback, or the "
            "status is applied or discarded."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "session_id": _SESSION_ID,
                "since": {"type": "integer", "description": "The cursor from the last call; 0 at first."},
            },
            "required": ["session_id"],
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "get_draft_render",
        "title": "See the draft as the person does",
        "description": (
            "Shows your newest draft: exactly as the person's app draws it (their cards and live "
            "states) once they have opened it, and until then drawn by the design server with "
            "made-up sample states (drawn_by says which). Use it after submit_draft to check the "
            "layout: sizes, clipping, empty cards."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {"session_id": _SESSION_ID},
            "required": ["session_id"],
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": "send_message",
        "title": "Message the person",
        "description": "Says something to the person in the app: a question, or what you changed.",
        "inputSchema": {
            "type": "object",
            "properties": {"session_id": _SESSION_ID, "text": {"type": "string"}},
            "required": ["session_id", "text"],
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": False, "destructiveHint": False, "openWorldHint": False},
    },
    {
        "name": "set_status",
        "title": "Show what you're doing",
        "description": "Shows the person, in a few words, what you're doing (e.g. Drafting a garden section).",
        "inputSchema": {
            "type": "object",
            "properties": {"session_id": _SESSION_ID, "status": {"type": "string"}},
            "required": ["session_id", "status"],
            "additionalProperties": False,
        },
        "annotations": {"readOnlyHint": False, "destructiveHint": False, "openWorldHint": False},
    },
]
TOOLS += EDIT_TOOLS

# What an agent reads before drafting (get_card_guide). skills/ha-dashboard/SKILL.md says the same
# for agents that load skills; change them together.
CARD_GUIDE = {
    "native_card_types": [
        "tile", "entities", "glance", "gauge", "sensor", "thermostat", "humidifier", "light",
        "button", "entity", "history-graph", "statistics-graph", "statistic", "weather-forecast",
        "media-control", "alarm-panel", "area", "picture-entity", "markdown", "heading",
        "todo-list", "calendar", "logbook", "map", "clock", "vertical-stack", "horizontal-stack",
        "grid", "conditional", "entity-filter",
    ],
    "rules": [
        "Submit the complete dashboard config; keep every view, section and card the user "
        "didn't ask to change.",
        "Use only entity ids from find_entities. Never invent entities.",
        "Prefer the native card types; other (custom) cards show as a plain list of entities.",
        'Lay views out with "type": "sections" and group related cards into sections that start '
        "with a heading card. harc shows sections in one column on a phone, side by side wider.",
        "Give a card a short name or title when the entity's own name is unclear.",
        "Reordering is an edit like any other: move cards within and between sections, and "
        "sections within a view, when the request asks for a different order or layout.",
        "Don't add automations, scripts, scenes or helpers: this only edits dashboards.",
    ],
    "sizing": [
        'Each section is a 12-column grid. Size a card with "grid_options": {"columns": N, '
        '"rows": R}: columns 3, 6, 9 or "full", rows a number of 56 dp rows or "auto".',
        "On a phone a section is about 400 dp wide: two tiles share a row at 6 columns each; "
        'gauges, graphs, forecasts and lists read best "full".',
        "Cards fill a section's rows in order, so order them the way they should read.",
    ],
    "remote_compose": [
        "A card can be drawn by one of harc's card designs: wrap a Home Assistant card in "
        '{"type": "custom:remote-compose-card", "card": {<the HA card>}, "design_id": "<id>"}. '
        "The wrapped card keeps its entity, name and actions; the design only changes how it looks.",
        "Multi-entity device designs can collapse a device's entities into one "
        "custom:remote-compose-card. Sibling entities on the same Home Assistant device "
        "auto-discover by default; add optional `device_id`, `bindings` (mapping contract `inputs` "
        "from find_designs to entity ids or {entity, attribute, format, prefix, suffix, scale, "
        "on_text, off_text, uppercase, default_if, fallback}), and `actions` (mapping semantic "
        "button names to entity ids or service calls) when binding helper/virtual entities or "
        "customizing formatting.",
        "Get design ids only from find_designs, for the entity the card shows, and use the config "
        "it returns. Never invent a design_id or wrap a card no design was found for.",
        "A design made in UI Builder draws by design_id user:<its UI Builder id>, once it has been "
        "published to Card Studio; give find_designs its URL to check.",
        "When the user asks for a device to look like the real thing (skeuomorphic, the actual "
        "garage door, a wall thermostat) or for a design made for their device, call find_designs "
        "on its main entity first.",
        "Size a design card like the card it wraps; a device design reads best at 6 columns or full.",
    ],
    "designs": (
        "harc's card designs are published in the hosted Compose Preview catalog, an MCP server "
        "at https://preview.coo.ee/mcp (catalog homeassistant-remotecompose; reading needs a "
        "grant from request_access / poll_access). catalog_list_previews with query card-<type> "
        "lists a type's designs; catalog_render_preview (observe png) shows one, and its device "
        "override or catalog_render_matrix shows it at other widths."
    ),
}

TOOL_NAMES = frozenset(tool["name"] for tool in TOOLS)
_SWITCH_SERVICES = {"turn_on": "turn_on", "turn_off": "turn_off", "toggle": "toggle"}


# The Home Assistant cards a design can wrap, and how many designs find_designs lists.
# The cards custom:remote-compose-card wraps (its setConfig refuses any other).
DESIGN_CARD_TYPES = ("tile", "button", "entity", "gauge")
DESIGN_LIMIT = 5
_MATCH_FIELDS = ("integration", "manufacturer", "model", "translationKey", "deviceClass")


def _set_fields(match):
    return [f for f in _MATCH_FIELDS if isinstance((match or {}).get(f), str) and match[f].strip()]


def _waived_integration(match, device):
    """Whether [match]'s integration may differ from [device]'s: it also names the manufacturer and
    model, so a device bridged another way (MQTT, Matter, Zigbee2MQTT, a simulator) still fits."""
    fields = _set_fields(match)
    if "integration" not in fields or "manufacturer" not in fields or "model" not in fields:
        return False
    actual = (device or {}).get("integration")
    return not isinstance(actual, str) or actual.lower() != match["integration"].strip().lower()


def design_matches(match, device):
    """`DeviceMatch.matches` (ha-model): every field [match] sets, without case; `*` in a model.
    The integration is waived when the manufacturer and model match (`_waived_integration`)."""
    fields = _set_fields(match)
    if not device or not fields:
        return False
    if _waived_integration(match, device):
        fields = [f for f in fields if f != "integration"]
    for field in fields:
        wanted = match[field].strip().lower()
        actual = device.get(field)
        if not isinstance(actual, str):
            return False
        if field == "model":
            pattern = ".*".join(re.escape(part) for part in wanted.split("*"))
            if not re.fullmatch(pattern, actual, re.IGNORECASE):
                return False
        elif wanted != actual.lower():
            return False
    return True


def design_rank(match, device=None):
    """`DeviceMatch.rank` (ha-model): model over brand over role over class, then field count. A
    waived integration (`_waived_integration`) doesn't count, so the device's own integration wins."""
    fields = _set_fields(match)
    if device is not None and _waived_integration(match, device):
        fields = [f for f in fields if f != "integration"]
    if "model" in fields:
        scope = 4
    elif "integration" in fields or "manufacturer" in fields:
        scope = 3
    elif "translationKey" in fields:
        scope = 2
    elif "deviceClass" in fields:
        scope = 1
    else:
        return 0
    return scope * 8 + len(fields)


def _string_list(design, *keys):
    for key in keys:
        raw = design.get(key)
        if isinstance(raw, list):
            items = [item.strip() for item in raw if isinstance(item, str) and item.strip()]
            if items:
                return items
    return None


def design_text_matches(design, query):
    """Whether every word of [query] is in [design]'s title, id, domain or device fields."""
    words = (query or "").casefold().split()
    if not words:
        return False
    device = design.get("device") if isinstance(design.get("device"), dict) else {}
    parts = [design.get("title"), design.get("designId"), design.get("domain"), *device.values()]
    text = " ".join(part for part in parts if isinstance(part, str)).casefold()
    return all(word in text for word in words)


def design_group(design):
    """The device a design draws, and its style: a pack titled "Bosch Dishwasher · Front Fascia"
    is the Bosch Dishwasher, in the Front Fascia variant. An untitled design is its own group."""
    title = design.get("title")
    if isinstance(title, str) and " · " in title:
        device, variant = title.rsplit(" · ", 1)
        return device.strip().casefold(), variant.strip()
    return design["designId"].casefold(), None


def _variant_matches(design, wanted):
    words = (wanted or "").casefold().split()
    if not words:
        return True
    text = f"{design_group(design)[1] or 'default'} {design['designId']}".casefold()
    return all(word in text for word in words)


def _by_device_first(designs):
    """[designs] (best fit first) with each device's best design before any device's second:
    a broad search shows every matching device instead of one device's five variants."""
    groups = {}
    for design in designs:
        groups.setdefault(design_group(design)[0], []).append(design)
    out, round_ = [], 0
    while len(out) < len(designs):
        out += [group[round_] for group in groups.values() if round_ < len(group)]
        round_ += 1
    return out


def find_designs(index, entity=None, device=None, limit=DESIGN_LIMIT, query=None, variant=None):
    """The designs in the library's suggestion [index] made for [entity]'s [device] or kind, best
    fit first (what the card picker suggests, remote-compose-card.js), then those whose words match
    [query]; each with its card config and any contract `inputs` / `actions` the pack declares.
    A word match for another domain than [entity]'s (a helper standing in for a device), or with no
    entity, leaves the card's entity out: the design's `domain` says which kind it shows, and the
    helper binds through `bindings`."""
    entity_id = entity["entity_id"] if entity else None
    domain = domain_of(entity_id) if entity_id else None
    facts = dict(device or {})
    if entity:
        facts["deviceClass"] = (entity.get("attributes") or {}).get("device_class")
    by_device, by_words = {}, {}
    for design in (index or {}).get("designs") or []:
        if not isinstance(design, dict):
            continue
        design_id, card_type = design.get("designId"), design.get("cardType")
        if not isinstance(design_id, str) or card_type not in DESIGN_CARD_TYPES:
            continue
        key = (design_id, card_type)
        if entity and design.get("domain") in (None, domain) and design_matches(design.get("device"), facts):
            by_device.setdefault(key, design)
        elif design_text_matches(design, query):
            by_words.setdefault(key, design)
    ranked = sorted(by_device.values(), key=lambda d: -design_rank(d.get("device"), facts))
    ranked += [d for key, d in by_words.items() if key not in by_device]
    variants = {}
    for d in ranked:
        group, style = design_group(d)
        if style and style not in variants.setdefault(group, []):
            variants[group].append(style)
    ranked = _by_device_first([d for d in ranked if _variant_matches(d, variant)])
    out = []
    for d in ranked if limit is None else ranked[:limit]:
        card = {"type": d["cardType"]}
        fits = entity_id is not None and d.get("domain") in (None, domain)
        if fits:
            card["entity"] = entity_id
        item = {
            "design_id": d["designId"],
            "title": d.get("title") or f"Made for this device ({d['cardType']})",
            "card_type": d["cardType"],
            "made_for": {k: v for k, v in (d.get("device") or {}).items() if v},
            "config": {"type": "custom:remote-compose-card", "card": card, "design_id": d["designId"]},
        }
        if not fits and isinstance(d.get("domain"), str):
            item["domain"] = d["domain"]
        group, style = design_group(d)
        if style:
            item["variant"] = style
            others = [v for v in variants.get(group, []) if v != style]
            if others:
                item["other_variants"] = others
        inputs = _string_list(d, "inputs", "contractInputs", "contract_inputs")
        if inputs:
            item["inputs"] = inputs
        actions = _string_list(d, "actions", "contractActions", "contract_actions")
        if actions:
            item["actions"] = actions
        out.append(item)
    return out


# A UI Builder design named in a find_designs query: its URL on the hosted builder
# (https://ui.coo.ee/<id>, or any host's …/ui-builder/<id>), or the design id it draws by.
USER_DESIGN_PREFIX = "user:"
_UI_BUILDER_REF = re.compile(
    r"^(?:user:(?P<user>[A-Za-z0-9._-]+)"
    r"|https?://[^/\s?#]+(?:/[^\s?#]*)?/ui-builder/(?P<path>[A-Za-z0-9._-]+)(?:[/?#]\S*)?"
    r"|https?://ui\.coo\.ee/(?P<short>[A-Za-z0-9._-]+)/?(?:[?#]\S*)?)$"
)


def ui_builder_design(text):
    """The UI Builder design id [text] names (a URL or `user:<id>`), else None."""
    match = _UI_BUILDER_REF.match((text or "").strip())
    if match is None:
        return None
    found = match.group("user") or match.group("path") or match.group("short")
    return None if found in ("ui-builder", "api", "mcp") else found


def published_designs(manifest):
    """The design ids a library manifest ([manifest], its JSON bytes or text) serves, each with
    its card type and title: the library's own and the designs people shared. A private design is
    served only to its owner's signed-in app, so it is never here."""
    body = json.loads(manifest)
    found = {}
    for entry in (body or {}).get("designs") or []:
        if not isinstance(entry, dict) or entry.get("revoked"):
            continue
        design_id = entry.get("designId")
        if not isinstance(design_id, str) or design_id in found:
            continue
        key = entry.get("key") if isinstance(entry.get("key"), dict) else {}
        found[design_id] = {"card_type": key.get("cardType"), "title": entry.get("title")}
    return found


def draft_design_ids(config):
    """The design_id of every custom:remote-compose-card in a draft [config], in order, once each."""
    found = []

    def visit(node):
        if isinstance(node, dict):
            design_id = node.get("design_id")
            if node.get("type") == "custom:remote-compose-card" and isinstance(design_id, str):
                if design_id.strip() and design_id not in found:
                    found.append(design_id)
            for value in node.values():
                visit(value)
        elif isinstance(node, list):
            for value in node:
                visit(value)

    visit(config)
    return found


def _publish_note(design_id):
    return (
        f"{design_id} is a UI Builder design: the app draws it only once it has been published to "
        "Card Studio (the person publishes it there, privately or shared). Until then the card "
        "falls back to the plain Home Assistant card."
    )


def design_warnings(design_ids, published):
    """Why each of [design_ids] may not draw, given [published] (`published_designs`; None when
    the library couldn't be read, which warns of nothing). A design that isn't published to anyone
    may still be the person's private one, which only their signed-in app sees, so a `user:` id is
    a warning, never a refusal."""
    if published is None:
        return []
    warnings = []
    for design_id in design_ids:
        if design_id in published:
            continue
        if design_id.startswith(USER_DESIGN_PREFIX):
            warnings.append(
                f"{design_id} isn't a shared design in the card design library. "
                + _publish_note(design_id)
                + " If the person published it privately, only their signed-in app draws it."
            )
        else:
            warnings.append(
                f"{design_id} isn't a design in the card design library, so the card will be drawn "
                "as the plain Home Assistant card. Use a design_id find_designs returned."
            )
    return warnings


async def _published(home):
    lookup = getattr(home, "published_designs", None)
    return await lookup() if lookup is not None else None


async def _with_design_warnings(home, config, result):
    """[result] with `warnings` for any of [config]'s design ids that may not draw. The draft is
    taken either way: an id can't always be checked from here (a private design)."""
    design_ids = draft_design_ids(config)
    warnings = design_warnings(design_ids, await _published(home)) if design_ids else []
    return {**result, "warnings": warnings} if warnings else result


async def _ui_builder_result(home, query, design_id, entity):
    """find_designs' answer for a UI Builder design: the design_id it draws by, and whether the
    app can draw it yet."""
    full_id = USER_DESIGN_PREFIX + design_id
    published = await _published(home)
    entry = (published or {}).get(full_id)
    card = {"type": (entry or {}).get("card_type") or "tile"}
    if entity is not None:
        card["entity"] = entity["entity_id"]
    item = {
        "design_id": full_id,
        "title": (entry or {}).get("title") or f"UI Builder design {design_id}",
        "source": "ui-builder",
        "published": True if entry else None,
        "config": {"type": "custom:remote-compose-card", "card": card, "design_id": full_id},
    }
    if entry:
        next_step = (
            f"{full_id} is published: use its config as a card in the draft, with the entity it "
            "should show."
        )
    else:
        next_step = (
            _publish_note(full_id)
            + " It isn't among the shared designs; a private one can't be checked from here."
            + " Its card type is a guess (tile): wrap the Home Assistant card the design was made "
            "for. submit_draft takes it either way and warns if it can't be checked."
        )
    return {
        "entity_id": entity["entity_id"] if entity else None,
        "query": query,
        "designs": [item],
        "more": 0,
        "next": next_step,
    }


def domain_of(entity_id):
    return entity_id.split(".", 1)[0] if "." in entity_id else ""


def name_of(entity):
    name = (entity.get("attributes") or {}).get("friendly_name")
    return name if isinstance(name, str) and name.strip() else entity["entity_id"]


def search(entities, query=None, domain=None, limit=SEARCH_LIMIT):
    """Every word of [query] in the name or id, in [domain]; exact names first, then prefixes."""
    wanted = (query or "").strip().casefold()
    words = wanted.split()
    in_domain = (domain or "").strip().casefold() or None

    def rank(entity):
        name = name_of(entity).casefold()
        if not wanted:
            tier = 2
        elif name == wanted or entity["entity_id"].casefold() == wanted:
            tier = 0
        elif name.startswith(wanted):
            tier = 1
        else:
            tier = 2
        return (tier, name, entity["entity_id"])

    matches = [
        entity
        for entity in entities
        if (in_domain is None or domain_of(entity["entity_id"]) == in_domain)
        and all(word in f"{name_of(entity).casefold()} {entity['entity_id'].casefold()}" for word in words)
    ]
    return sorted(matches, key=rank)[:limit]


def write_refusal(entity_id):
    domain = domain_of(entity_id)
    if domain in READ_ONLY_DOMAINS:
        return f"{entity_id} is a {domain}; Terrazzo doesn't let assistants change it"
    return None


def summary(entity, with_attributes=False):
    attributes = entity.get("attributes") or {}
    unit = attributes.get("unit_of_measurement")
    result = {
        "entity_id": entity["entity_id"],
        "name": name_of(entity),
        "domain": domain_of(entity["entity_id"]),
        "state": entity["state"],
        "unit": unit if isinstance(unit, str) and unit else None,
        "can_switch": write_refusal(entity["entity_id"]) is None,
    }
    if with_attributes:
        result["attributes"] = attributes
        result["last_changed"] = entity.get("last_changed")
    return result


def _entity_id(arguments):
    entity_id = arguments.get("entity_id")
    if not isinstance(entity_id, str) or not domain_of(entity_id):
        raise ToolError("entity_id must be an entity id like light.kitchen")
    return entity_id


def _optional_text(arguments, key):
    value = arguments.get(key)
    if value is not None and not isinstance(value, str):
        raise ToolError(f"{key} must be a string")
    return value or ""


def _session_id(arguments):
    session_id = arguments.get("session_id")
    if not isinstance(session_id, str) or not session_id:
        raise ToolError("session_id must be the edit session's id")
    return session_id


def _entity(home, arguments):
    entity_id = _entity_id(arguments)
    entity = home.state(entity_id)
    if entity is None:
        raise ToolError(f"No entity {entity_id}; use find_entities")
    return entity


def dashboard_revision(config):
    """A short fingerprint of a dashboard [config]: a one-call submit_draft names the read it
    changed, so a dashboard edited since then is refused rather than overwritten."""
    canonical = json.dumps(config, sort_keys=True, separators=(",", ":"), default=str)
    return hashlib.sha256(canonical.encode()).hexdigest()[:16]


DRAWN_BY_APP = "app"
DRAWN_BY_SAMPLE = "sample"


def sample_render(body):
    """The design server's `render-dashboard` answer as a home's draft render: its PNGs, captions
    and the cards it couldn't draw."""
    images = [i for i in (body or {}).get("images") or [] if isinstance(i, dict)]
    pngs, captions = [], []
    for image in images:
        try:
            pngs.append(base64.b64decode(image.get("png") or "", validate=True))
        except (ValueError, TypeError):
            continue
        captions.append(image.get("caption") or "")
    undrawable = [
        {"path": u.get("path"), "reason": u.get("reason")}
        for u in (body or {}).get("undrawable") or []
        if isinstance(u, dict)
    ]
    return {"drawn_by": DRAWN_BY_SAMPLE, "pngs": [p for p in pngs if p], "captions": captions,
            "undrawable": undrawable}


def draft_render_result(render):
    """`get_draft_render`'s answer from the home's [render] (`HassHome.draft_render`)."""
    if render is None:
        return {"status": "none", "next": "There's no draft yet: submit_draft first."}
    result = {"draft_id": render["draft_id"], "drawn_by": render.get("drawn_by")}
    if render.get("drawn_by") == DRAWN_BY_APP:
        result["note"] = "As the person's app draws it, with their cards and live states."
    elif render.get("drawn_by") == DRAWN_BY_SAMPLE:
        result["note"] = (
            "Nobody has opened this draft yet, so the design server drew it with made-up sample "
            "states, never this home's: check the layout, not the values."
        )
        if render.get("captions"):
            result["captions"] = render["captions"]
        if render.get("undrawable"):
            result["undrawable"] = render["undrawable"]
    if not render.get("pngs"):
        result["status"] = "none"
        result["next"] = render.get("reason") or "It couldn't be drawn; the person's app draws it once they open it."
        return result
    result[IMAGE] = render["pngs"] if len(render["pngs"]) > 1 else render["pngs"][0]
    return result


async def _start(home, arguments):
    """Opens the edit session [arguments] ask for: a new dashboard (new_dashboard_title) or one."""
    title = _optional_text(arguments, "new_dashboard_title").strip()
    if title:
        return await home.start_new_dashboard(title, _optional_text(arguments, "request"))
    url_path = _optional_text(arguments, "url_path")
    return await home.start_edit_session(url_path or None, _optional_text(arguments, "request"))


async def _closed_message(home, closed):
    """The refusal for a draft sent to an applied or discarded session, with how to go on: a draft
    without session_id opens a new session, given the dashboard's url_path and revision now."""
    url_path = closed.url_path
    where = f'url_path "{url_path}"' if url_path else "no url_path (the Overview dashboard)"
    try:
        revision = f'revision "{dashboard_revision(await home.dashboard(url_path))}"'
    except ToolError:
        revision = "the revision get_dashboard returns"
    return (
        f"{closed}: it takes no more drafts. To keep editing, call submit_draft again without "
        f"session_id, with {where} and {revision} (the dashboard as it is now), which opens a new "
        "session; redo your change on get_dashboard's config if it changed since your draft."
    )


async def call_tool(home, name, arguments):
    """Runs tool [name]; returns its structured result or raises ToolError."""
    if name == "find_entities":
        matches = search(home.states(), arguments.get("query"), arguments.get("domain"))
        return {"entities": [summary(entity) for entity in matches]}
    if name == "get_entity_state":
        return summary(_entity(home, arguments), with_attributes=True)
    if name in _SWITCH_SERVICES:
        entity_id = _entity_id(arguments)
        if refusal := write_refusal(entity_id):
            raise ToolError(refusal)
        before = _entity(home, arguments)
        await home.switch(_SWITCH_SERVICES[name], entity_id)
        return summary(before)
    if name == "list_dashboards":
        return {"dashboards": home.dashboards()}
    if name == "list_edit_sessions":
        return {"sessions": home.edit_sessions()}
    if name == "start_edit_session":
        return await _start(home, arguments)
    if name == "get_edit_session":
        return await home.edit_session(_session_id(arguments))
    if name == "get_card_guide":
        return CARD_GUIDE
    if name == "find_designs":
        query = _optional_text(arguments, "query").strip()
        if arguments.get("entity_id") is None and not query:
            raise ToolError("Give entity_id, query (words like dishwasher or bosch), or both")
        entity = _entity(home, arguments) if arguments.get("entity_id") is not None else None
        if (ui_builder := ui_builder_design(query)) is not None:
            return await _ui_builder_result(home, query, ui_builder, entity)
        index = await home.design_index()
        if index is None:
            raise ToolError("The card design library can't be reached right now; use Home Assistant's own cards")
        device = home.device_info(entity["entity_id"]) if entity else None
        variant = _optional_text(arguments, "variant").strip()
        found = find_designs(index, entity, device, limit=None, query=query, variant=variant)
        designs = found[:DESIGN_LIMIT]
        if designs and all("entity" in d["config"]["card"] for d in designs):
            next_step = "Use a design's config as a card in the draft."
        elif designs:
            next_step = (
                "A design whose config card has no entity yet needs one of its domain there; map its "
                "inputs to this home's entities (helpers too) with bindings, then use it in the draft."
            )
        elif entity and not query:
            next_step = (
                "Nothing is made for this entity's device. Try once with query (the device's kind or "
                "brand, e.g. dishwasher); otherwise use Home Assistant's own cards."
            )
        else:
            next_step = "No design matches: use Home Assistant's own cards. Don't invent a design_id."
        if len(found) > len(designs):
            next_step += (
                f" {len(found) - len(designs)} more match: narrow query to one device, or pass "
                "variant (a style the results list) to see that style for every device."
            )
        return {
            "entity_id": entity["entity_id"] if entity else None,
            "query": query or None,
            "variant": variant or None,
            "designs": designs,
            "more": len(found) - len(designs),
            "next": next_step,
        }
    if name == "await_request":
        since = arguments.get("since", 0)
        if not isinstance(since, (int, float)) or isinstance(since, bool) or since < 0:
            raise ToolError("since must be the cursor from the last call, or 0")
        return await home.await_request(since)
    if name == "await_feedback":
        since = arguments.get("since", 0)
        if not isinstance(since, int) or isinstance(since, bool) or since < 0:
            raise ToolError("since must be the cursor from the last call, or 0")
        return await home.await_feedback(_session_id(arguments), since)
    if name == "get_draft_render":
        return draft_render_result(await home.draft_render(_session_id(arguments)))
    if name == "send_message":
        text = _optional_text(arguments, "text")
        if not text.strip():
            raise ToolError("text must say something")
        return home.send_message(_session_id(arguments), text)
    if name == "set_status":
        return home.set_status(_session_id(arguments), _optional_text(arguments, "status"))
    if name == "submit_draft":
        config = arguments.get("config")
        if not isinstance(config, dict):
            raise ToolError("config must be the dashboard config object")
        summary_text = _optional_text(arguments, "summary")
        if arguments.get("session_id") is not None:
            try:
                result = await home.submit_draft(_session_id(arguments), config, summary_text)
            except SessionClosed as closed:
                raise ToolError(await _closed_message(home, closed)) from closed
            return await _with_design_warnings(home, config, result)
        request = _optional_text(arguments, "request").strip() or summary_text
        new_dashboard = bool(_optional_text(arguments, "new_dashboard_title").strip())
        revision = _optional_text(arguments, "revision")
        if not new_dashboard and not revision:
            raise ToolError(
                "Without a session_id, pass the revision get_dashboard returned with the config "
                "you changed, or start_edit_session first"
            )
        started = await _start(home, {**arguments, "request": request})
        session_id = started["session_id"]
        if not new_dashboard and revision != dashboard_revision(started.get("dashboard")):
            # The dashboard changed since that read: a draft from it would undo those changes.
            raise ToolError(
                f"The dashboard changed since get_dashboard. Edit session {session_id} is open with "
                "it as it is now: get_edit_session, redo the change on that, and submit_draft with "
                "that session_id"
            )
        try:
            result = await home.submit_draft(session_id, config, summary_text)
        except ToolError as failure:
            raise ToolError(f"{failure} (edit session {session_id} is open: pass it as session_id next time)") from failure
        return await _with_design_warnings(home, config, {**result, "session_id": session_id})
    if name == "get_dashboard":
        url_path = arguments.get("url_path")
        if url_path is not None and not isinstance(url_path, str):
            raise ToolError("url_path must be a string")
        config = await home.dashboard(url_path or None)
        return {"url_path": url_path or None, "config": config, "revision": dashboard_revision(config)}
    raise ToolError(f"Unknown tool {name}")


def _result(message_id, result):
    return {"jsonrpc": "2.0", "id": message_id, "result": result}


def _error(message_id, code, text):
    return {"jsonrpc": "2.0", "id": message_id, "error": {"code": code, "message": text}}


async def handle(message, home, server_version):
    """One JSON-RPC message in, its response out: None for a notification or a client response."""
    if not isinstance(message, dict) or message.get("jsonrpc") != "2.0":
        return _error(None, INVALID_REQUEST, "Expected one JSON-RPC 2.0 message")
    method = message.get("method")
    message_id = message.get("id")
    if not isinstance(method, str):
        # A response to a server request; this server never sends one.
        return None
    if "id" not in message:
        return None  # notifications/initialized and the like need no answer.
    params = message.get("params") or {}
    if not isinstance(params, dict):
        return _error(message_id, INVALID_PARAMS, "params must be an object")

    if method == "initialize":
        requested = params.get("protocolVersion")
        version = requested if requested in PROTOCOL_VERSIONS else PROTOCOL_VERSIONS[0]
        return _result(
            message_id,
            {
                "protocolVersion": version,
                "capabilities": {"tools": {"listChanged": False}},
                "serverInfo": {"name": "terrazzo", "title": "Terrazzo", "version": server_version},
                "instructions": (
                    f"Controls one private Home Assistant instance, '{home.name}', as the user "
                    "Terrazzo's MCP server is pinned to, with that user's permissions. Use "
                    "find_entities to resolve names to entity ids before reading or switching. "
                    "To change a dashboard, listen with await_request (or find open requests with "
                    "list_edit_sessions), then work in an edit session (get_edit_session, get_card_guide, submit_draft, then "
                    "await_feedback in a loop): the person watches your drafts live and comments; "
                    "you submit drafts and they apply them."
                ),
            },
        )
    if method == "ping":
        return _result(message_id, {})
    if method == "tools/list":
        return _result(message_id, {"tools": TOOLS})
    if method == "tools/call":
        name = params.get("name")
        arguments = params.get("arguments") or {}
        if not isinstance(arguments, dict):
            return _error(message_id, INVALID_PARAMS, "arguments must be an object")
        if not isinstance(name, str) or name not in TOOL_NAMES:
            return _error(message_id, INVALID_PARAMS, f"Unknown tool {name}")
        try:
            structured = await call_tool(home, name, arguments)
        except ToolError as failure:
            return _result(message_id, {"content": [{"type": "text", "text": str(failure)}], "isError": True})
        if IMAGE in structured:
            # An image (or a few) is MCP image content; the rest stays structured.
            pngs = structured.pop(IMAGE)
            pngs = pngs if isinstance(pngs, list) else [pngs]
            return _result(
                message_id,
                {
                    "content": [
                        {"type": "image", "data": base64.b64encode(png).decode("ascii"), "mimeType": "image/png"}
                        for png in pngs
                    ]
                    + [{"type": "text", "text": json.dumps(structured, ensure_ascii=False, default=str)}],
                    "structuredContent": structured,
                },
            )
        return _result(
            message_id,
            {
                "content": [{"type": "text", "text": json.dumps(structured, ensure_ascii=False, default=str)}],
                "structuredContent": structured,
            },
        )
    return _error(message_id, METHOD_NOT_FOUND, f"Unknown method {method}")
