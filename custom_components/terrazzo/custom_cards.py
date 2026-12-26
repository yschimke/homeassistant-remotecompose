"""Designs for custom cards Terrazzo has no drawing for: the rules, as plain data in and out.

The Card Designs add-on holds a card adapter for some `custom:*` types and says which of the card's
integration's WebSocket commands to read (docs/architecture/card-adapters.md). Home Assistant runs
them as the person, adds which devices and entities there are, and the add-on answers with a design.
Everything stays in the home. `custom_card_builds.py` does the asking; nothing here imports Home
Assistant.

An adapter may be written from a stranger's source, so what it asks to read is checked here too,
whatever the add-on let through: only a command of the card's own integration, named as a read.
"""
import hashlib
import json
import re

ADAPTERS_PATH = "api/custom-cards/adapters"
BUILD_PATH = "api/custom-cards/build"
# A person approves one version of an adapter for one card (terrazzo/design_selections), under this.
DESIGN_ID_PREFIX = "custom-card:"
MAX_READS = 8

_DOMAIN = re.compile(r"[a-z][a-z0-9_]{0,63}\Z")
_READ = re.compile(r"([a-z0-9_]+)(?:/[a-z0-9_]+)*/(?:get|list|read|info)(?:_[a-z0-9_]+)?\Z")


class Unreadable(Exception):
    """An adapter asks for something an adapter may not read."""


def design_id(adapter):
    """The design a person approves: this version of the adapter, whatever the home's data then
    says. A changed adapter is a new design, so it is asked about again."""
    return DESIGN_ID_PREFIX + adapter


def adapter_for(adapters, card):
    """The entry of the add-on's [adapters] answer that draws [card], or None."""
    wanted = card.get("type")
    if not isinstance(wanted, str) or not wanted.startswith("custom:"):
        return None
    entries = adapters.get("adapters") if isinstance(adapters, dict) else None
    return next(
        (e for e in entries or [] if isinstance(e, dict) and e.get("card_type") == wanted), None
    )


def commands(entry):
    """The commands [entry] reads, by name. Raises Unreadable for any that isn't its own
    integration's read, or that has more than plain parameters."""
    integration = entry.get("integration")
    reads = entry.get("reads") or {}
    if not isinstance(reads, dict) or len(reads) > MAX_READS:
        raise Unreadable("too many reads")
    if not reads:
        return {}
    if not isinstance(integration, str) or not _DOMAIN.match(integration):
        raise Unreadable("no integration to read from")
    for name, command in reads.items():
        kind = command.get("type") if isinstance(command, dict) else None
        found = _READ.match(kind) if isinstance(kind, str) else None
        if found is None or found.group(1) != integration:
            raise Unreadable(f"{name} isn't one of {integration}'s reads")
        if "id" in command or any(isinstance(v, (dict, list)) for v in command.values()):
            raise Unreadable(f"{name} has parameters it can't have")
    return reads


def adapter_version(text):
    """The version of an adapter written in this home, as the add-on works it out too."""
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def request(card, answers, entities, devices, dark, adapter=None):
    """What the add-on builds a design from. [adapter] is the text of one written in this home."""
    return {
        **({} if adapter is None else {"adapter": adapter}),
        "card": card,
        "reads": answers,
        "entities": entities,
        "devices": devices,
        "dark": bool(dark),
    }


def digest(entry, body):
    """Tells one build from another: the adapter's version and all it was given."""
    text = json.dumps([entry.get("adapter"), body], sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def answer(built, have=None):
    """What the app gets for [built], the add-on's answer. The document is left out when the app
    already holds it ([have], its hash)."""
    out = {
        "available": True,
        "design_id": design_id(built["adapter"]),
        "sha256": built["sha256"],
        "playback": built["playback"],
        "left_out": built.get("left_out") or {},
    }
    if have != built["sha256"]:
        out["design"] = built["design"]
    return out


class Builds:
    """The last designs built, so a dashboard opened again doesn't build them again."""

    def __init__(self, limit=16):
        self._limit = limit
        self._held = {}

    def get(self, key):
        built = self._held.pop(key, None)
        if built is not None:
            self._held[key] = built
        return built

    def put(self, key, built):
        self._held.pop(key, None)
        self._held[key] = built
        while len(self._held) > self._limit:
            del self._held[next(iter(self._held))]
