"""A2UI's basic catalog in the Terrazzo chat (docs/architecture/assist-rich-ui.md).

`show_ui` lets the agent lay out a small surface of its own from A2UI's basic components (text,
images, a form, choices, a slider) when words alone would be clumsy: a choice of times, a short
form, a comparison. It is offered only when the app says it draws the basic catalog
(`a2uiClientCapabilities`, `chat_ui.catalogs_of`), and the model decides whether to use it.

A basic surface switches nothing: its buttons answer the agent as the person's words (the button's
label, or the action's `message`, with the values the form holds), and the agent then uses its
own tools. Devices are `show_controls`' cards, whose taps the app's controls lock checks.

Plain data, nothing from Home Assistant (home-assistant/test/chat_basic_ui_test.py).
"""

import json
import secrets

A2UI_VERSION = "v0.9"
TOOL = "show_ui"
BASIC_CATALOG_ID = "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"
# The basic catalog's components (catalogs/basic/v0_9/catalog.json in a2ui-project/a2ui).
COMPONENTS = frozenset(
    {
        "Text",
        "Image",
        "Icon",
        "Video",
        "AudioPlayer",
        "Row",
        "Column",
        "List",
        "Card",
        "Tabs",
        "Modal",
        "Divider",
        "Button",
        "CheckBox",
        "TextField",
        "DateTimeInput",
        "ChoicePicker",
        "Slider",
    }
)
# A reply's surface, not a page: past this the agent should say it in words.
MAX_COMPONENTS = 60
# The data model a surface starts with, as JSON text.
MAX_DATA_CHARS = 8000

SPEC = {
    "name": TOOL,
    "description": (
        "Shows the person a small interface under your reply in the Terrazzo app, laid out from "
        "A2UI v0.9 basic components, when it says something better than words: a few choices to "
        "pick from, a short form, a slider, a comparison. Optional: most replies are words alone. "
        "Give `components`, a flat list in which each has an `id` and a `component` (one of "
        + ", ".join(sorted(COMPONENTS))
        + "); the one with id 'root' is drawn, and others are its children by id (`children`: "
        "[ids], or `child`: id). Values are literals or {'path': '/x'} into `data`, the starting "
        "data model; inputs (TextField, CheckBox, ChoicePicker, Slider, DateTimeInput) write their "
        "`value` path. A Button needs `child` (a Text's id) and `action`: {'event': {'name': ..., "
        "'context': {'message': 'what the person says when they tap it', 'chosen': {'path': "
        "'/x'}}}}; the tap comes back to you as the person's message, with the context's values. "
        "It switches nothing itself: for devices use show_controls. At most "
        f"{MAX_COMPONENTS} components. Don't repeat what it shows in words."
    ),
    "inputSchema": {
        "type": "object",
        "properties": {
            "components": {
                "type": "array",
                "items": {"type": "object"},
                "description": (
                    "The components, e.g. [{'id': 'root', 'component': 'Column', 'children': "
                    "['q', 'go']}, {'id': 'q', 'component': 'Text', 'text': 'Which room?'}, …]."
                ),
            },
            "data": {"type": "object", "description": "The data model the inputs start with."},
        },
        "required": ["components"],
        "additionalProperties": False,
    },
    "annotations": {"readOnlyHint": True, "destructiveHint": False, "openWorldHint": False},
}


def show(arguments, surface_id=None):
    """What `show_ui` answers for [arguments]: `{shown, a2ui, note}`, or `{error}` naming what to
    fix. Components outside the basic catalog, and ids given twice, are dropped and named."""
    raw = arguments.get("components") if isinstance(arguments, dict) else None
    if not isinstance(raw, list) or not raw:
        return {"error": "Give components: a list with one whose id is 'root'"}
    if len(raw) > MAX_COMPONENTS:
        return {"error": f"At most {MAX_COMPONENTS} components; say the rest in words"}
    components, dropped, seen = [], [], set()
    for component in raw:
        if not isinstance(component, dict):
            dropped.append(str(component)[:40])
            continue
        cid, kind = component.get("id"), component.get("component")
        if not isinstance(cid, str) or not cid or cid in seen or kind not in COMPONENTS:
            dropped.append(f"{cid}:{kind}" if isinstance(cid, str) else str(kind))
            continue
        seen.add(cid)
        components.append(component)
    if "root" not in seen:
        return {"error": "No component with id 'root' (in the basic catalog) to draw"}
    data = arguments.get("data")
    if isinstance(data, dict) and len(json.dumps(data)) > MAX_DATA_CHARS:
        return {"error": f"data is over {MAX_DATA_CHARS} characters; keep it small"}
    surface_id = surface_id or f"ui-{secrets.token_hex(4)}"
    messages = [
        {
            "version": A2UI_VERSION,
            "createSurface": {"surfaceId": surface_id, "catalogId": BASIC_CATALOG_ID},
        },
        {
            "version": A2UI_VERSION,
            "updateComponents": {"surfaceId": surface_id, "components": components},
        },
    ]
    if isinstance(data, dict) and data:
        messages.append(
            {
                "version": A2UI_VERSION,
                "updateDataModel": {"surfaceId": surface_id, "path": "/", "value": data},
            }
        )
    result = {
        "shown": len(components),
        "a2ui": {"version": A2UI_VERSION, "surfaceId": surface_id, "messages": messages},
        "note": "The person sees this under your reply; a button's tap comes back as their message.",
    }
    if dropped:
        result["dropped"] = dropped[:10]
    return result
