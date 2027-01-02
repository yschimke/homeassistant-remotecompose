"""A wall panel's own settings on its own screen: an ordinary dashboard, made of cards for the entities
its device has in Home Assistant. So whatever is set here, there or by an automation is the same.

This imports nothing from Home Assistant; `home-assistant/test/wall_panel_settings_test.py` tests it.
"""
from . import wall_api

PREFIX = "terrazzo-panel-settings."
TITLE = "Panel settings"
ICON = "mdi:tablet-dashboard"

# The entities it has cards for: the last part of each one's unique id → its domain.
ENTITIES = {
    "scale": "number",
    "font_scale": "number",
    "layout": "select",
    "style": "select",
    "dark": "switch",
    "keeps_bar": "switch",
}
# How far one tap goes, in percent, and between what. Home Assistant goes further: here, the buttons to
# go back have to stay large enough to hit, and on the screen.
STEP = 10
LEAST, MOST = 80, 250


def path(panel_id):
    """The dashboard of panel [panel_id]'s settings."""
    return f"{PREFIX}{panel_id}"


def panel_of(url_path):
    """The panel whose settings [url_path] is, or None for any other dashboard."""
    if not isinstance(url_path, str) or not url_path.startswith(PREFIX):
        return None
    return url_path[len(PREFIX) :] or None


def unique_id(panel_id, key):
    return f"wall_panel_{panel_id}_{key}"


def _run(service, entity, **data):
    return {"action": "perform-action", "perform_action": service, "target": {"entity_id": entity}, "data": data}


def _button(name, icon, action):
    return {"type": "button", "name": name, "icon": icon, "tap_action": action}


def _tile(name, icon, entity, columns, action=None):
    tile = {"type": "tile", "entity": entity, "name": name, "icon": icon}
    return {**tile, **({"tap_action": action} if action else {}), "grid_options": {"columns": columns, "rows": 1}}


def _size(name, icon, entity, now):
    """A size above its two buttons, half as wide as the screen. They go from [now], a factor."""
    now = round((now or 1) * 100)
    smaller = max(min(now, LEAST), -(-now // STEP) * STEP - STEP)
    larger = min(max(now, MOST), now // STEP * STEP + STEP)
    buttons = [
        _button("Smaller", "mdi:minus", _run("number.set_value", entity, value=smaller)),
        _button("Larger", "mdi:plus", _run("number.set_value", entity, value=larger)),
    ]
    return {
        "type": "vertical-stack",
        "cards": [_tile(name, icon, entity, 12), {"type": "horizontal-stack", "cards": buttons}],
        "grid_options": {"columns": 6},
    }


def config(panel, entities):
    """The dashboard for [panel], with a card for each of its [entities] (a key of [ENTITIES] → the
    entity's id) that there is."""

    def in_use(key):
        chosen = panel.settings.get(key)
        return panel.place.get(key) if chosen is None else chosen

    sizes, others = [], []
    if "scale" in entities:
        sizes.append(_size("Size", "mdi:magnify", entities["scale"], in_use("scale")))
    if "font_scale" in entities:
        sizes.append(_size("Text size", "mdi:format-size", entities["font_scale"], in_use("font_scale")))
    if "layout" in entities and "layout" in panel.place:
        entity = entities["layout"]
        others.append(_tile("Cards", "mdi:view-grid", entity, 4, _run("select.select_next", entity, cycle=True)))
    if "dark" in entities:
        others.append(_tile("Dark", "mdi:weather-night", entities["dark"], 4))
    if "keeps_bar" in entities:
        others.append(_tile("Bar stays", "mdi:dock-bottom", entities["keeps_bar"], 4))
    views = [_view(TITLE, "settings", [*sizes, *others])]
    if "style" in entities:
        names = {theme[0]: theme[1] for theme in wall_api.THEMES}
        ids = [*wall_api.RECOMMENDED_THEMES, *(one for one in names if one not in wall_api.RECOMMENDED_THEMES)]
        styles = [
            {
                **_button(
                    names[one],
                    "mdi:check-circle" if one == in_use("style") else "mdi:palette-outline",
                    _run("select.select_option", entities["style"], option=names[one]),
                ),
                "grid_options": {"columns": 3, "rows": 2},
            }
            for one in ids
        ]
        views.append(_view("Card style", "style", styles))
    return {"title": TITLE, wall_api.LAYOUT_KEY: wall_api.COMPACT, "views": views}


def _view(title, name, cards):
    return {"title": title, "path": name, "type": "sections", "max_columns": 1, "sections": [{"cards": cards}]}
