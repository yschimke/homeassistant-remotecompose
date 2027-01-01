"""What one wall panel shows: the views chosen for it, from any dashboards, without the cards hidden
on it, as a dashboard of its own. The dashboards themselves don't change.

This imports nothing from Home Assistant; `home-assistant/test/wall_pages_test.py` tests it.

A panel's settings have two keys for it:

- `pages`: `[{"dashboard": "lovelace", "view": "rooms"}]`, in the order the panel turns them. A view
  goes by its path, or its index as text when it has none. Without any, a panel shows a whole dashboard.
- `hidden`: `[{"dashboard", "view", "card", "type", "entities"}]`. `card` is [card_key], which
  holds while the card is moved. Once the card is edited, its type and entities find it, if only one
  card of the view has them.
"""
import hashlib
import json

PANEL_PREFIX = "terrazzo-panel."
OVERVIEW = "lovelace"
# In a view of a panel's dashboard: its `place` by its number, which links may have too.
NUMBERED = "terrazzo_numbered"
MAX_PAGES = 64
MAX_HIDDEN = 512
MAX_TEXT = 255
MAX_ENTITIES = 64


def panel_path(panel_id):
    """The dashboard that is what panel [panel_id] shows."""
    return f"{PANEL_PREFIX}{panel_id}"


def panel_of(url_path):
    """The panel whose dashboard [url_path] is, or None for any other dashboard."""
    if not isinstance(url_path, str) or not url_path.startswith(PANEL_PREFIX):
        return None
    return url_path[len(PANEL_PREFIX) :] or None


def _text(value, what):
    if not isinstance(value, str) or not value or len(value) > MAX_TEXT:
        raise ValueError(f"{what} isn't a name")
    return value


def _list(value, most, what):
    if not isinstance(value, list) or len(value) > most:
        raise ValueError(f"{what} isn't a list of at most {most}")
    if not all(isinstance(item, dict) for item in value):
        raise ValueError(f"{what} has something that isn't an object")
    return value


def clean_pages(value):
    """[value] as `pages`, each once. Raises ValueError for anything else."""
    pages = []
    for page in _list(value, MAX_PAGES, "pages"):
        page = {
            "dashboard": _text(page.get("dashboard"), "a page's dashboard"),
            "view": _text(page.get("view"), "a page's view"),
        }
        if page not in pages:
            pages.append(page)
    return pages


def clean_hidden(value):
    """[value] as `hidden`, each once. Raises ValueError for anything else."""
    hidden = []
    for card in _list(value, MAX_HIDDEN, "hidden"):
        entities = card.get("entities") or []
        if not isinstance(entities, list) or len(entities) > MAX_ENTITIES:
            raise ValueError("a hidden card's entities aren't a list")
        card = {
            "dashboard": _text(card.get("dashboard"), "a hidden card's dashboard"),
            "view": _text(card.get("view"), "a hidden card's view"),
            "card": _text(card.get("card"), "a hidden card's key"),
            "type": _text(card.get("type"), "a hidden card's type"),
            "entities": [_text(entity, "a hidden card's entity") for entity in entities],
        }
        if card not in hidden:
            hidden.append(card)
    return hidden


def card_key(card):
    """A name for [card] that is the same wherever it is in its view."""
    raw = json.dumps(card, sort_keys=True, separators=(",", ":"), default=str)
    return hashlib.sha256(raw.encode()).hexdigest()[:16]


def entities_of(card):
    """The entities [card] names, in order, with those of the cards in it."""
    found = []

    def look(value):
        if isinstance(value, list):
            for item in value:
                if isinstance(item, str):
                    found.append(item)
                else:
                    look(item)
        elif isinstance(value, dict):
            if isinstance(value.get("entity"), str):
                found.append(value["entity"])
            for key in ("entities", "card", "cards", "elements"):
                if key in value:
                    look(value[key])

    look(card)
    return list(dict.fromkeys(found))[:MAX_ENTITIES]


def _type(card):
    kind = card.get("type")
    return kind if isinstance(kind, str) and kind else "card"


def views_of(config):
    """(name, view) for each of the dashboard [config]'s views: [name] as `pages` has it."""
    views = config.get("views") if isinstance(config, dict) else None
    out = []
    for index, view in enumerate(views if isinstance(views, list) else []):
        if isinstance(view, dict):
            path = view.get("path")
            out.append((path if isinstance(path, str) and path else str(index), view))
    return out


def _holders(view):
    """The lists of cards in [view], as a wall draws them: its sections', then its own."""
    header = view.get("header")
    if isinstance(header, dict) and isinstance(header.get("card"), dict):
        yield [header["card"]]
    sections = view.get("sections")
    for section in sections if isinstance(sections, list) else []:
        if isinstance(section, dict) and isinstance(section.get("cards"), list):
            yield section["cards"]
    if isinstance(view.get("cards"), list):
        yield view["cards"]


def _cards(view):
    return [card for cards in _holders(view) for card in cards if isinstance(card, dict)]


def hidden_keys(view, hidden):
    """The [card_key]s of [view]'s cards that [hidden] (this view's `hidden`) hides."""
    cards = {card_key(card): card for card in _cards(view)}
    out = set()
    for entry in hidden:
        if entry["card"] in cards:
            out.add(entry["card"])
            continue
        # It was edited since. Hiding another card than was asked for is worse than showing one.
        alike = [
            key
            for key, card in cards.items()
            if entry["entities"] and _type(card) == entry["type"] and entities_of(card) == entry["entities"]
        ]
        if len(alike) == 1:
            out.add(alike[0])
    return out


def _of_view(hidden, dashboard, view):
    return [h for h in hidden or [] if h["dashboard"] == dashboard and h["view"] == view]


def without(view, keys):
    """[view] without the cards with those [keys]. A section whose cards are all gone goes too, with
    its title, and so does a heading that has nothing left below it."""
    if not keys:
        return view

    def left(cards):
        kept = [c for c in cards if not isinstance(c, dict) or card_key(c) not in keys]
        if len(kept) == len(cards):
            return cards
        out = []
        for at, card in enumerate(kept):
            below = kept[at + 1] if at + 1 < len(kept) else None
            is_heading = isinstance(card, dict) and card.get("type") == "heading"
            is_last = below is None or (isinstance(below, dict) and below.get("type") == "heading")
            if is_heading and is_last and _had_cards(cards, card):
                continue
            out.append(card)
        return out

    view = dict(view)
    header = view.get("header")
    if isinstance(header, dict) and isinstance(header.get("card"), dict) and card_key(header["card"]) in keys:
        view["header"] = {key: value for key, value in header.items() if key != "card"}
    if isinstance(view.get("cards"), list):
        view["cards"] = left(view["cards"])
    if isinstance(view.get("sections"), list):
        sections = []
        for section in view["sections"]:
            if isinstance(section, dict) and isinstance(section.get("cards"), list):
                cards = left(section["cards"])
                if not cards and section["cards"]:
                    continue
                section = {**section, "cards": cards}
            sections.append(section)
        view["sections"] = sections
    return view


def _had_cards(cards, heading):
    """Whether [heading] had a card below it in [cards]: one that never had is there for itself."""
    at = next((i for i, card in enumerate(cards) if card is heading), None)
    below = cards[at + 1] if at is not None and at + 1 < len(cards) else None
    return isinstance(below, dict) and below.get("type") != "heading"


def place(dashboard, view):
    """The path that a view has in a panel's dashboard: two dashboards may both have a `home`."""
    return f"{dashboard}.{view}"


def compose(configs, pages, hidden, default):
    """A panel's dashboard: [pages] of the dashboards [configs] (url_path → config), without the
    cards that [hidden] hides. Without pages, all views of the dashboard [default]. A page whose
    dashboard or view is gone, or whose cards are all hidden, is left out. When nothing else is left,
    the first of those with hidden cards stays, empty: that isn't the same as having no views."""
    if not pages:
        pages = [{"dashboard": default, "view": name} for name, _ in views_of(configs.get(default))]
        is_chosen = False
    else:
        is_chosen = True
    views, emptied = [], []
    for page in pages:
        dashboard, name = page["dashboard"], page["view"]
        config = configs.get(dashboard)
        number, view = next(
            ((at, v) for at, (n, v) in enumerate(views_of(config)) if n == name), (None, None)
        )
        if view is None:
            continue
        had_cards = bool(_cards(view))
        view = without(view, hidden_keys(view, _of_view(hidden, dashboard, name)))
        view = {**view, "path": place(dashboard, name), NUMBERED: place(dashboard, number)}
        if not view.get("title") and isinstance(config.get("title"), str):
            view["title"] = config["title"]
        if "terrazzo_layout" in config:
            # How the dashboard's cards fill a screen (wall_api.py), unless the view has its own.
            view.setdefault("terrazzo_layout", config["terrazzo_layout"])
        if is_chosen:
            # Home Assistant has no tab for a subview, but this panel was told to show it.
            view.pop("subview", None)
            view.pop("visible", None)
        (emptied if had_cards and not _cards(view) else views).append(view)
    title = configs.get(default, {}).get("title") if not is_chosen else None
    return {**({"title": title} if isinstance(title, str) else {}), "views": views or emptied[:1]}


def moved(path, views):
    """Where the navigation [path] of a card (`/lovelace/rooms`, or `/lovelace/0` by its number) goes
    in a panel's dashboard, as the path of one of its [views] (compose's), or None when it has no
    such view."""
    if not isinstance(path, str) or not path.startswith("/"):
        return None
    dashboard, _, view = path[1:].split("?")[0].split("#")[0].strip("/").partition("/")
    shown = [v["path"] for v in views]
    if view:
        wanted = place(dashboard, view)
        if wanted in shown:
            return wanted
        return next((v["path"] for v in views if v.get(NUMBERED) == wanted), None)
    first = f"{dashboard}."
    return next((one for one in shown if dashboard and one.startswith(first)), None)


def catalogue(dashboard, title, config, hidden=()):
    """What the app offers of a dashboard, to choose from: its views and their cards, with which of
    them [hidden] hides."""
    views = []
    for name, view in views_of(config):
        gone = hidden_keys(view, _of_view(hidden, dashboard, name))
        cards = {}
        for card in _cards(view):
            key = card_key(card)
            cards.setdefault(
                key,
                {
                    "card": key,
                    "type": _type(card),
                    "title": next(
                        (card[k] for k in ("title", "name", "heading") if isinstance(card.get(k), str) and card[k]),
                        None,
                    ),
                    "entities": entities_of(card),
                    "hidden": key in gone,
                },
            )
        label = view.get("title")
        views.append(
            {
                "view": name,
                "title": label if isinstance(label, str) and label else name,
                "cards": list(cards.values()),
            }
        )
    return {"dashboard": dashboard, "title": title, "views": views}
