"""Small changes to a dashboard config, as JSON Patch (RFC 6902) operations.

`submit_draft` takes these in place of the whole config, so an agent changes one card without
writing the other hundred out again: Home Assistant's own conversation agents stop a reply at a few
thousand tokens, which a large dashboard doesn't fit in. Nothing here is from Home Assistant.
"""
import copy

MAX_EDITS = 100
# No copy: repeated, it doubles a config until it fills Home Assistant's memory.
_NEEDS = {
    "add": ("path", "value"),
    "replace": ("path", "value"),
    "remove": ("path",),
    "move": ("from", "path"),
}
# What names a card, section or view in what the agent is told it changed.
_NAMES = ("entity", "heading", "title", "name", "path")


class PatchError(Exception):
    """An edit that doesn't fit the config, said so that the agent can correct it."""


def apply(config, edits):
    """[config] with [edits] made in order, and what each did, in words: a new config, or a
    PatchError with nothing changed."""
    if not isinstance(edits, list) or not edits:
        raise PatchError("edits must be a list with at least one edit")
    if len(edits) > MAX_EDITS:
        raise PatchError(f"At most {MAX_EDITS} edits at once: send the whole config instead")
    config = copy.deepcopy(config)
    changed = []
    for index, edit in enumerate(edits):
        try:
            changed.append(_apply(config, edit))
        except PatchError as failure:
            raise PatchError(f"edits[{index}]: {failure}. None of the edits were made") from failure
    return config, changed


def _apply(config, edit):
    op = edit.get("op") if isinstance(edit, dict) else None
    if op not in _NEEDS:
        raise PatchError(f"op must be one of {', '.join(_NEEDS)}")
    for key in _NEEDS[op]:
        if key not in edit:
            raise PatchError(f"{op} needs {key}")
    path = _segments(edit["path"])
    if op == "add":
        value = copy.deepcopy(edit["value"])
        return f"added {_describe(value)} at {_add(config, path, value)}"
    if op == "replace":
        parent, key = _existing(config, path)
        old, parent[key] = parent[key], copy.deepcopy(edit["value"])
        return f"replaced {_describe(old)} at {_pointer(path)} with {_describe(parent[key])}"
    if op == "remove":
        parent, key = _existing(config, path)
        return f"removed {_describe(parent.pop(key))} from {_pointer(path)}"
    source = _segments(edit["from"])
    parent, key = _existing(config, source)
    if path[: len(source)] == source and len(path) > len(source):
        raise PatchError(f"{_pointer(source)} can't move inside itself")
    value = parent.pop(key)
    return f"moved {_describe(value)} from {_pointer(source)} to {_add(config, path, value)}"


def _segments(pointer):
    """A JSON Pointer's parts. The whole config has none, and is sent as `config` instead."""
    if not isinstance(pointer, str) or not pointer.startswith("/") or pointer == "/":
        raise PatchError('a path looks like "/views/0/sections/1/cards/2"')
    return [part.replace("~1", "/").replace("~0", "~") for part in pointer[1:].split("/")]


def _pointer(segments):
    return "".join("/" + part.replace("~", "~0").replace("/", "~1") for part in segments)


def _child(node, key, where):
    """The key that [key] is in [node], when there is something there."""
    if isinstance(node, list):
        index = _index(key)
        if index is None or index >= len(node):
            raise PatchError(f"{where or 'the config'} has {_count(node)}, so there is no {key}")
        return index
    if isinstance(node, dict) and key in node:
        return key
    has = f"; it has {', '.join(map(str, node))}" if isinstance(node, dict) and node else ""
    raise PatchError(f"{where or 'the config'} has no {key}{has}")


def _index(key):
    return int(key) if key.isascii() and key.isdigit() else None


def _count(items):
    return f"{len(items)} item{'' if len(items) == 1 else 's'}, counted from 0"


def _parent(config, segments):
    node = config
    for depth, key in enumerate(segments[:-1]):
        node = node[_child(node, key, _pointer(segments[:depth]))]
    return node


def _existing(config, segments):
    parent = _parent(config, segments)
    return parent, _child(parent, segments[-1], _pointer(segments[:-1]))


def _add(config, segments, value):
    """Puts [value] at [segments]: before the item there in a list, last with "-", or as a key.
    Returns where it went."""
    parent, key = _parent(config, segments), segments[-1]
    where = _pointer(segments[:-1]) or "the config"
    if isinstance(parent, dict):
        parent[key] = value
        return _pointer(segments)
    if not isinstance(parent, list):
        raise PatchError(f"{where} is neither a list nor an object")
    index = len(parent) if key == "-" else _index(key)
    if index is None or index > len(parent):
        raise PatchError(f'{where} has {_count(parent)}: add at one of them, or at "-" for the end')
    parent.insert(index, value)
    return _pointer([*segments[:-1], str(index)])


def _describe(value):
    """[value] in a few words, so the agent sees whether it changed the card it meant to."""
    if isinstance(value, dict):
        card = value.get("card")
        named = {**card, **value} if isinstance(card, dict) else value
        name = next((named[key] for key in _NAMES if isinstance(named.get(key), str)), None)
        kind = str(value.get("type") or "an object")
        if name:
            return f"{kind} {name}"
        # A section or a stack is known by what is in it, usually its heading.
        inside = next((value[key] for key in ("cards", "sections") if value.get(key) and isinstance(value[key], list)), None)
        return f"{kind} that starts with {_describe(inside[0])}" if inside else kind
    if isinstance(value, list):
        return f"a list of {len(value)}"
    text = str(value)
    return f'"{text[:60]}{"…" if len(text) > 60 else ""}"'
