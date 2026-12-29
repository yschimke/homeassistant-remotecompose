#!/usr/bin/env python3
"""Records the sample dashboards: `record.py`, with network access. Standard library only.

Packs the made-up dashboards below into screens as the integration does, asks the public design
server for each screen's design and values in every state its entities take, and writes
`recorded/`. Nothing here is from a real home.
"""
import copy
import importlib
import itertools
import json
import os
import sys
import types
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
SERVER = os.environ.get("DESIGN_SERVER", "https://ha.coo.ee")
WIDTH, HEIGHT = 800, 480

# The integration's own rules, which need no Home Assistant.
package = types.ModuleType("terrazzo_rules")
package.__path__ = [str(HERE.parents[2] / "custom_components/terrazzo")]
sys.modules[package.__name__] = package
sys.dont_write_bytecode = True
wall_api = importlib.import_module("terrazzo_rules.wall_api")


def tile(entity):
    return {"type": "tile", "entity": entity}


DASHBOARDS = [
    {"url_path": "sample-home", "title": "Sample home", "views": [
        {"title": "Home", "path": "home", "type": "sections", "sections": [
            {"title": "Living room", "cards": [
                {"type": "heading", "heading": "Living room"},
                tile("light.sofa"), tile("cover.blind"),
                tile("sensor.temperature"), tile("switch.coffee"),
            ]},
            {"title": "Today", "cards": [
                {"type": "heading", "heading": "Today"},
                {"type": "entities", "title": "Around the house",
                 "entities": ["sensor.temperature", "sensor.humidity", "light.sofa", "switch.coffee"]},
            ]},
            {"title": "Power", "cards": [
                {"type": "gauge", "entity": "sensor.power", "min": 0, "max": 3000},
            ]},
            {"title": "Lamp", "cards": [{"type": "light", "entity": "light.sofa"}]},
            {"title": "Buttons", "cards": [
                {"type": "button", "entity": "switch.coffee"},
                {"type": "button", "entity": "light.sofa"},
            ]},
            {"title": "Heating", "cards": [{"type": "thermostat", "entity": "climate.hall"}]},
        ]},
    ]},
    {"url_path": "sample-workshop", "title": "Sample workshop", "views": [
        {"title": "Workshop", "path": "workshop", "type": "sections", "sections": [
            {"title": "Workshop", "cards": [
                {"type": "heading", "heading": "Workshop"},
                tile("switch.saw"), tile("cover.door"), tile("sensor.humidity"), tile("sensor.power"),
            ]},
        ]},
    ]},
]


def states(name, values, **attributes):
    return [{"state": value, "attributes": {"friendly_name": name, **attributes}} for value in values]


def lamp():
    off, on = states("Sofa lamp", ["off", "on"], supported_color_modes=["brightness"])
    on["attributes"].update(brightness=180, color_mode="brightness")
    return [off, on]


def cover(name, device_class):
    closed, opened = states(name, ["closed", "open"], device_class=device_class, supported_features=15)
    closed["attributes"]["current_position"] = 0
    opened["attributes"]["current_position"] = 100
    return [closed, opened]


def thermostat():
    found = []
    for now, action in [(19.5, "heating"), (20.0, "heating"), (20.5, "heating"), (21.0, "idle")]:
        found += states("Hall", ["heat"], temperature=21, current_temperature=now, hvac_action=action,
                        hvac_modes=["off", "heat"], min_temp=7, max_temp=30, target_temp_step=0.5,
                        supported_features=385)
    return found


# Every state an entity takes. A tap goes to the next one, or time does, there and back, after so
# many seconds.
ENTITIES = {
    "light.sofa": (lamp(), None),
    "switch.coffee": (states("Coffee", ["off", "on"]), None),
    "switch.saw": (states("Table saw", ["off", "on"]), None),
    "cover.blind": (cover("Blind", "blind"), None),
    "cover.door": (cover("Workshop door", "garage"), None),
    "sensor.temperature": (states("Temperature", ["20.9", "21.2", "21.4", "21.7"],
                                  unit_of_measurement="°C", device_class="temperature"), 7),
    "sensor.humidity": (states("Humidity", ["44", "45", "47"], unit_of_measurement="%",
                               device_class="humidity"), 11),
    "sensor.power": (states("Power", ["310", "640", "1280", "2150"], unit_of_measurement="W",
                            device_class="power"), 5),
    "climate.hall": (thermostat(), 13),
}


def ask(path, body=None):
    request = urllib.request.Request(
        SERVER + path,
        json.dumps(body).encode() if body else None,
        {"Content-Type": "application/json", "User-Agent": "terrazzo-wall-sample"},
    )
    with urllib.request.urlopen(request, timeout=60) as answer:
        return answer.read()


def resolve(card, at):
    """The design and values of [card] with each entity in the state [at] says."""
    match = json.loads(ask("/api/cards/resolve", {
        "card": wall_api.strip_wrapper_meta(card),
        "states": {entity: ENTITIES[entity][0][i] for entity, i in at.items()},
        "cardStyle": "home-assistant", "dark": True, "timeZone": "UTC",
        "player": {"display": {"density": 1, "fontScale": 1, "width": WIDTH, "height": HEIGHT},
                   "profile": "androidx",
                   "colors": {wall_api.CARD_BACKGROUND: "#000000"}},
    }))
    return match["sha256"], match["blob"], match["bindings"]


def record(card, blobs):
    """One screen: its entities by slot, its designs, and what each state of an entity sets."""
    entities = [entity for entity, _ in wall_api.slot_entries(card)]
    unique = list(dict.fromkeys(entities))
    first = {entity: 0 for entity in unique}
    base = resolve(card, first)
    fixed = dict(base[2])
    changes = {}
    makes_design = []
    for entity in unique:
        sets = [resolve(card, {**first, entity: i}) for i in range(len(ENTITIES[entity][0]))]
        if len({sha for sha, _, _ in sets}) > 1:
            makes_design.append(entity)
        names = {n for _, _, values in sets for n in values if any(
            n not in other or other[n] != values[n] for _, _, other in sets)}
        for name in names:
            fixed.pop(name, None)
        changes[entity] = [{n: values[n] for n in sorted(names) if n in values} for _, _, values in sets]
    designs = []
    for at in itertools.product(*(range(len(ENTITIES[e][0])) for e in makes_design)):
        sha, blob, _ = resolve(card, {**first, **dict(zip(makes_design, at))})
        blobs[sha] = blob
        designs.append({"when": dict(zip(makes_design, at)), "sha": sha})
    return {"slots": entities, "fixed": fixed, "changes": changes, "designs": designs}


def main():
    blobs, dashboards = {}, []
    for config in copy.deepcopy(DASHBOARDS):
        layout = wall_api.layout(config, config["url_path"])
        wall_api.screens(layout, HEIGHT, frozenset(), frozenset(), WIDTH)
        views = []
        for view in layout["views"]:
            screens = []
            for screen in view["screens"]:
                found = record(wall_api.find_card(config, screen["id"]), blobs)
                print(config["url_path"], screen["id"], len(found["designs"]), "designs")
                screens.append({"id": screen["id"], **found})
            views.append({"title": view["title"], "path": view["path"], "screens": screens})
        dashboards.append({"url_path": config["url_path"], "title": config["title"], "views": views})

    recorded = HERE / "recorded"
    for old in recorded.glob("*"):
        old.unlink()
    lines = []
    for sha, blob in sorted(blobs.items()):
        name = f"{sha[:16]}.rc"
        (recorded / name).write_bytes(ask(blob))
        lines.append(f'    (\n        "{sha}",\n        include_bytes!("../recorded/{name}"),\n    ),\n')
    entities = {entity: {"states": len(found), "every_s": every}
                for entity, (found, every) in ENTITIES.items()}
    (recorded / "sample.json").write_text(json.dumps(
        {"entities": entities, "dashboards": dashboards}, ensure_ascii=False, indent=1) + "\n")
    (HERE / "src/designs.rs").write_text(
        "//! Written by `record.py`.\n\n"
        "pub(crate) const DESIGNS: &[(&str, &[u8])] = &[\n" + "".join(lines) + "];\n")


if __name__ == "__main__":
    main()
