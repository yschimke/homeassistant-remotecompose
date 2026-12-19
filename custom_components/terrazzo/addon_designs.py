"""A person's own card designs in this Home Assistant's Card Designs add-on, for an agent: what they
have in its UI Builder, what is published, and publishing one privately (`publish_design`).

Plain data and one injected `request(method, path, body)` coroutine, nothing from Home Assistant,
so the rules are tested against a fake add-on; `design_server.async_as_user` is the real request
(through the Supervisor's ingress, as that person). Publishing is the app's own "Publish privately
and use it" (docs/architecture/app-card-studio.md), on the same server routes and checks:

1. `POST api/cards/resolve` with the card and its entities' states: the card's exact design key, as
   the app's converter keys it.
2. `POST api/my/designs` with the UI Builder design, that key and the design's own variant
   (`mine-<hash>`): the server publishes it for that card in each theme of its card style, private
   to this person, and refuses unless they own or edit the design (`getDesignAccess`).

Never shares a design (`api/my/designs/<sha>/share` is never called), and refuses to republish one
the person shared, since that would change what everyone sees.
"""
import hashlib
import json

USER_PREFIX = "user:"
CLASSIC_STYLE = "classic"
MOBILE_APP = "mobile-app"
# How many of a person's designs find_designs lists.
LISTED = 10


class NoAddon(Exception):
    """No Card Designs add-on this person can reach: none installed or running, or not an
    administrator (its panel is admin-only)."""


class Refused(Exception):
    """The add-on said no, in words for the agent."""

    def __init__(self, message, status=None):
        super().__init__(message)
        self.status = status


def private_variant(design_id):
    """The variant a UI Builder design publishes under, as the app's `privateVariant`: `mine-` and
    the first 12 hex digits of its id's SHA-256, so two cards' designs of one key both stay."""
    return "mine-" + hashlib.sha256(design_id.encode("utf-8")).hexdigest()[:12]


def card_style(theme):
    """A design key's card style (`DesignKey.cardStyle`): `style:<id>:<mode>` names it, a legacy
    `baked:<palette>:<mode>:<id>` names it last, any other baked theme is Classic."""
    parts = str(theme or "").split(":")
    if len(parts) == 3 and parts[0] == "style":
        return parts[1]
    if len(parts) == 4 and parts[0] == "baked":
        return parts[3]
    return CLASSIC_STYLE


def summarize(studio, published):
    """A person's designs, newest first: each UI Builder design the add-on lists for them
    ([studio], `GET api/my/studio`) and each they published ([published], `GET api/my/designs`),
    once, with its publish state. Wear widget entries made with a card's design are left out."""
    by_id = {}
    order = []

    def item(ui_id):
        if ui_id not in by_id:
            by_id[ui_id] = {
                "design_id": USER_PREFIX + ui_id,
                "ui_builder_id": ui_id,
                "card_type": None,
                "title": None,
                "published": False,
                "shared": False,
                "published_for": [],
                # Each key it is published under, so a ready config is offered only for a card
                # the app would draw it on (`DesignKey.accepts`: card type and shape).
                "published_keys": [],
            }
            order.append(ui_id)
        return by_id[ui_id]

    for made in studio or []:
        ui_id = made.get("designId") if isinstance(made, dict) else None
        if isinstance(ui_id, str) and ui_id:
            item(ui_id)["card_type"] = item(ui_id)["card_type"] or made.get("cardType")
    for design in published or []:
        if not isinstance(design, dict):
            continue
        entry = design.get("entry") if isinstance(design.get("entry"), dict) else {}
        ui_id = design.get("sourceDesignId")
        if not ui_id and str(entry.get("designId", "")).startswith(USER_PREFIX):
            ui_id = entry["designId"][len(USER_PREFIX):]
        if not isinstance(ui_id, str) or not ui_id:
            continue
        key = entry.get("key") if isinstance(entry.get("key"), dict) else {}
        if key.get("surface", MOBILE_APP) != MOBILE_APP:
            continue
        found = item(ui_id)
        found["published"] = True
        found["shared"] = found["shared"] or bool(design.get("shared"))
        found["title"] = found["title"] or entry.get("title")
        # A design made in UI Builder itself was seeded for no card: the card it was published for
        # is the one it draws on.
        found["card_type"] = found["card_type"] or key.get("cardType")
        target = {"card_type": key.get("cardType"), "card_style": card_style(key.get("theme"))}
        if target not in found["published_for"]:
            found["published_for"].append(target)
        published_key = {**target, "shape": key.get("shape") or ""}
        if published_key not in found["published_keys"]:
            found["published_keys"].append(published_key)
    return [by_id[ui_id] for ui_id in order]


class AddonDesigns:
    """The add-on's app API for one person. [request] is `async (method, path, body) -> (status,
    text)`, path relative to the add-on's root (`api/my/studio`); it raises NoAddon when there is
    no add-on to ask."""

    def __init__(self, request):
        self._request = request

    async def _json(self, method, path, body=None, ok=(200,)):
        status, text = await self._request(method, path, body)
        if status not in ok:
            raise Refused(_refusal(status, text), status)
        try:
            return json.loads(text)
        except ValueError as failure:
            raise Refused(
                f"The Card Designs add-on answered {path} with something that isn't JSON"
            ) from failure

    async def designs(self):
        """This person's designs (`summarize`)."""
        studio = await self._json("GET", "api/my/studio")
        published = await self._json("GET", "api/my/designs")
        return summarize(studio, published)

    async def publish(self, ui_id, card, states, style=CLASSIC_STYLE):
        """Publish UI Builder design [ui_id] privately for [card] (the Home Assistant card it is
        drawn for; [states] its entities' states) in card style [style]: the design id to draft
        with, and what it now draws."""
        mine = next((d for d in await self.designs() if d["ui_builder_id"] == ui_id), None)
        if mine is not None and mine["shared"]:
            raise Refused(
                f"{USER_PREFIX}{ui_id} is shared with everyone: republishing it would change the "
                "shared design, so the person republishes it themselves in Card Studio. Draft with "
                f"design_id {USER_PREFIX}{ui_id} as it is."
            )
        status, text = await self._request(
            "POST", "api/cards/resolve", {"card": card, "states": states, "cardStyle": style}
        )
        if status == 404:
            raise Refused(
                f"No card design draws a {card.get('type')} card in the {style} card style, so "
                "there is nothing for this design to stand in for. Use another card type "
                "(find_designs lists the ones a design can wrap) or card_style.",
                status,
            )
        if status != 200:
            raise Refused(_refusal(status, text), status)
        try:
            match = json.loads(text)
            key = match["key"]
        except (ValueError, KeyError, TypeError) as failure:
            raise Refused(
                "The Card Designs add-on couldn't say how this card is keyed"
            ) from failure
        if not match.get("exact"):
            raise Refused(
                "The Card Designs add-on couldn't tell this card's exact design from its states, "
                "so a design published for it might not draw. Give the card's entity_id (one this "
                "home has), or the whole card as find_designs' config.card shows it.",
            )
        variant = private_variant(ui_id)
        design = await self._json(
            "POST",
            "api/my/designs",
            {"designId": ui_id, "key": key, "variant": variant},
            ok=(200, 201),
        )
        entry = design.get("entry") if isinstance(design, dict) else None
        entry = entry if isinstance(entry, dict) else {}
        design_id = entry.get("designId") or USER_PREFIX + ui_id
        published_style = card_style((entry.get("key") or key).get("theme"))
        return {
            "design_id": design_id,
            "ui_builder_id": ui_id,
            "published": True,
            "shared": bool(design.get("shared")) if isinstance(design, dict) else False,
            "draws": True,
            "card_type": key.get("cardType"),
            "card_style": published_style,
            "variant": variant,
            "title": entry.get("title"),
        }


def _refusal(status, text):
    """The add-on's refusal as the agent reads it: its own words where they're about the design,
    and what to do."""
    said = (text or "").strip()[:300]
    if status == 401:
        return (
            "The Card Designs add-on doesn't know who this Home Assistant user is: only a user who "
            "signs in with a Home Assistant username can publish designs there."
        )
    if status == 403:
        return (
            f"The Card Designs add-on refused: {said or 'not a design you may publish'}. Only a "
            "design the person owns or edits in this Home Assistant's Card Designs add-on (its UI "
            "Builder) publishes."
        )
    if status == 404:
        return "This Card Designs add-on can't publish designs: update it."
    if status == 503:
        return "This Card Designs add-on has no UI Builder to publish from."
    if status in (400, 422):
        return f"The Card Designs add-on refused it: {said or 'it can not be used for this card'}"
    return f"The Card Designs add-on failed ({status}). Try again later."
