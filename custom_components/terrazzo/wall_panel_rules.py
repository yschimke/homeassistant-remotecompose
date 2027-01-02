"""The wall panels' records and what each is told, as plain data in and out: no Home Assistant
imports, so it is tested without it (`home-assistant/test/wall_panel_rules_test.py`).
`wall_panels.py` keeps them in Home Assistant.

A panel says who it is and what is on its screen ([Panels.report]), and is told its settings and
what to do in the answers it gets anyway ([Panels.answer]). Its cursor has two numbers: the
settings' revision, which is saved, and the last command's, which starts at the time Home Assistant
did, so that neither ever goes back.

Design: `docs/architecture/wall-display-api.md`, "Panels Home Assistant knows".
"""
import math
import re

from . import wall_api, wall_pages

PANEL_ID = re.compile(r"^[a-z0-9][a-z0-9-]{3,39}$")
# More than a home has: a panel registers itself, so something has to stop one that makes up ids.
MAX_PANELS = 50
# A command that its panel didn't ask for within this long (s) isn't run any more: nobody wants to see
# who rang an hour ago once the panel is back.
COMMAND_FOR = 60
# A panel is gone when it has asked for nothing for this long (s).
GONE_AFTER = 60
LONGEST_SHOW = 24 * 60 * 60
TEXT_MAX = 120

# How the cards fill the screen: each at its own size, or as large as there is room for.
LAYOUTS = ("compact", "rich")

# What a report may say, each with its type. The first ones are about the panel, and saved.
ABOUT = {"name": str, "model": str, "version": str, "width": int, "height": int}
PLACE = {
    "scale": float,
    "font_scale": float,
    "style": str,
    "dark": bool,
    "keeps_bar": bool,
    "dashboard": str,
    "view": int,
    "view_title": str,
    "screen": str,
    # Only of a panel that knows the setting.
    "layout": str,
}


class Refused(Exception):
    """A request that isn't done, with the HTTP [status] and why."""

    def __init__(self, status, message):
        super().__init__(message)
        self.status = status
        self.message = message


def _flag(value):
    if not isinstance(value, bool):
        raise ValueError("must be true or false")
    return value


def _style(value):
    if value not in {theme[0] for theme in wall_api.THEMES}:
        raise ValueError("is no card style")
    return value


def _short_text(value):
    if not isinstance(value, str) or not value.strip() or len(value) > TEXT_MAX:
        raise ValueError(f"must be a text of 1 to {TEXT_MAX} characters")
    return value.strip()


def _factor(least, most):
    def checked_factor(value):
        if isinstance(value, bool) or not isinstance(value, (int, float)) or not least <= value <= most:
            raise ValueError(f"must be a number from {least} to {most}")
        return float(value)

    return checked_factor


def _layout(value):
    if value not in LAYOUTS:
        raise ValueError(f"must be one of {', '.join(LAYOUTS)}")
    return value


# The least and the most of each factor.
FACTORS = {"scale": (0.75, 4), "font_scale": (0.75, 3)}

# What can be set for each panel, with what checks a value and gives the one to keep. One that isn't
# set, or is set to None, is as the panel has it. Another module may add its own.
SETTINGS = {
    "name": _short_text,
    "style": _style,
    "dark": _flag,
    "keeps_bar": _flag,
    # The `url_path` of the dashboard it starts on.
    "start": _short_text,
    # How many pixels a dp is, and how much larger text is on top of that.
    "scale": _factor(*FACTORS["scale"]),
    "font_scale": _factor(*FACTORS["font_scale"]),
    "layout": _layout,
    # The views it shows, and the cards it leaves out (wall_pages.py).
    "pages": wall_pages.clean_pages,
    "hidden": wall_pages.clean_hidden,
}
# What a panel isn't told: it only asks for the dashboard that is made of them.
COMPOSED = ("pages", "hidden")


def checked(changes):
    """[changes] to a panel's settings, as they are to be kept. Raises Refused(400)."""
    if not isinstance(changes, dict):
        raise Refused(400, "Settings must be an object.")
    out = {}
    for key, value in changes.items():
        if key not in SETTINGS:
            raise Refused(400, f"There is no setting {key}.")
        try:
            out[key] = None if value is None else SETTINGS[key](value)
        except ValueError as failure:
            raise Refused(400, f"{key} {failure}.") from None
        if key in COMPOSED and not out[key]:
            out[key] = None
    return out


def _said(body, fields):
    """What [body] says of [fields], without what isn't of the right type."""
    out = {}
    for key, kind in fields.items():
        value = body.get(key)
        if kind is float and isinstance(value, int) and not isinstance(value, bool):
            value = float(value)
        if not isinstance(value, kind) or (kind is int and isinstance(value, bool)):
            continue
        if kind is float and not math.isfinite(value):
            continue
        out[key] = value[:TEXT_MAX] if kind is str else value
    return out


class Panel:
    """One panel's record."""

    def __init__(self, panel_id, user_id, about=None, settings=None, revision=1):
        self.id = panel_id
        # Whose token it has: it sees what they may see.
        self.user_id = user_id
        self.about = about or {}
        self.settings = settings or {}
        self.revision = revision
        # What it last said of itself and its screen. Not saved.
        self.place = {}
        # Dashboard → the key of the hub (wall.py) that packs it for this panel's screen. Not saved.
        self.hubs = {}
        # (number, when it was given, the command).
        self.commands = []
        # Until when somebody watches its screen.
        self.watch_until = 0
        self.watched_at = 0
        # Requests of its that are being held, and when the last one ended.
        self.polls = 0
        self.seen_at = None

    @property
    def name(self):
        return self.settings.get("name") or self.about.get("name") or "Wall panel"

    @property
    def is_composed(self):
        """Whether views or cards were chosen for it, so that it has a dashboard of its own."""
        return any(self.settings.get(key) for key in COMPOSED)

    def told_settings(self):
        """Each setting a panel is told, with None for one that isn't set."""
        out = {key: self.settings.get(key) for key in SETTINGS if key not in COMPOSED}
        if self.is_composed:
            out["start"] = wall_pages.panel_path(self.id)
        return out

    def is_connected(self, now):
        return self.polls > 0 or (self.seen_at is not None and now - self.seen_at < GONE_AFTER)


class Panels:
    """Every panel's record, by id. [started] is a number that is higher after each start of Home
    Assistant, such as the time in milliseconds."""

    def __init__(self, data, started):
        self.last = started
        self.by_id = {}
        for panel_id, kept in ((data or {}).get("panels") or {}).items():
            self.by_id[panel_id] = Panel(
                panel_id, kept["user_id"], kept.get("about"), kept.get("settings"), kept.get("revision", 1)
            )

    def to_data(self):
        return {
            "panels": {
                panel.id: {
                    "user_id": panel.user_id,
                    "about": panel.about,
                    "settings": panel.settings,
                    "revision": panel.revision,
                }
                for panel in self.by_id.values()
            }
        }

    def of(self, panel_id, user_id):
        """The panel with this id, if it is [user_id]'s, else None."""
        panel = self.by_id.get(panel_id)
        return panel if panel is not None and panel.user_id == user_id else None

    def report(self, panel_id, user_id, body, now):
        """Takes what a panel says of itself. Returns (panel, whether it is new, whether what is
        saved changed). Raises Refused."""
        if not PANEL_ID.match(panel_id):
            raise Refused(400, "Not a panel's id.")
        if not isinstance(body, dict):
            raise Refused(400, "A panel's report must be an object.")
        picked = checked(body.get("picked") or {})
        panel = self.by_id.get(panel_id)
        is_new = panel is None
        if is_new:
            if len(self.by_id) >= MAX_PANELS:
                raise Refused(409, "There are too many panels. Delete one in Home Assistant first.")
            panel = self.by_id[panel_id] = Panel(panel_id, user_id)
        elif panel.user_id != user_id and panel.is_connected(now):
            raise Refused(403, "Another user's panel has this id.")
        about = _said(body, ABOUT)
        is_changed = is_new or panel.user_id != user_id or about != panel.about
        panel.user_id, panel.about, panel.place = user_id, about, _said(body, PLACE)
        panel.seen_at = now
        if self.set(panel, picked):
            is_changed = True
        return panel, is_new, is_changed

    def set(self, panel, changes):
        """Changes [panel]'s settings. False when they already are like that. Raises Refused."""
        changes = checked(changes)
        settings = {key: value for key, value in {**panel.settings, **changes}.items() if value is not None}
        if settings == panel.settings:
            return False
        was_composed = panel.is_composed
        panel.settings = settings
        shown = panel.place.get("dashboard")
        if panel.is_composed and not was_composed and "start" not in settings and is_listed(shown):
            # It goes on with the dashboard it has, less what is hidden.
            settings["start"] = shown
        panel.revision += 1
        return True

    def command(self, panel, command, now):
        """Has [panel] do [command] when it next asks."""
        panel.commands = [kept for kept in panel.commands if now - kept[1] < COMMAND_FOR]
        # Only the last place to show counts.
        panel.commands = [kept for kept in panel.commands if kept[2]["kind"] != command["kind"]]
        self.last += 1
        panel.commands.append((self.last, now, {"id": self.last, **command}))

    def watch(self, panel, seconds, now):
        """Says that somebody watches [panel]'s screen for so long, or no more with 0."""
        if seconds > 0 or panel.watch_until > now:
            self.last += 1
            panel.watched_at = self.last
        panel.watch_until = now + seconds

    def cursor(self, panel):
        return f"{panel.revision}.{self.last}"

    def has_news(self, panel, since, now):
        """Whether [answer] would tell [panel] anything after the cursor [since]."""
        revision, number = _numbers(since)
        return (
            revision != panel.revision
            or panel.watched_at > number
            or any(at > number and now - given < COMMAND_FOR for at, given, _ in panel.commands)
        )

    def answer(self, panel, since, now):
        """What [panel] is told after the cursor [since]. Without one, as after its start, that is
        no command: it was for what was on before."""
        revision, number = _numbers(since)
        out = {
            "cursor": self.cursor(panel),
            "commands": [
                command
                for at, given, command in panel.commands
                if number and at > number and now - given < COMMAND_FOR
            ],
            "watch": max(0, math.ceil(panel.watch_until - now)),
        }
        if revision != panel.revision:
            # Each of them, so that one not set any more is as the panel has it again.
            out["settings"] = panel.told_settings()
        return out


def is_listed(url_path):
    """Whether [url_path] is a dashboard of Home Assistant's, not one that is made for a panel."""
    return bool(url_path) and not url_path.startswith("terrazzo-")


def _numbers(cursor):
    match = re.fullmatch(r"(\d{1,18})\.(\d{1,18})", cursor or "")
    return (int(match.group(1)), int(match.group(2))) if match else (0, 0)


def show(dashboard, view=None, seconds=0):
    """The command that shows a dashboard, or a view of it by its path or number. With [seconds], the
    panel goes back when it hasn't been touched for so long."""
    out = {"kind": "show", "dashboard": dashboard, "seconds": min(max(int(seconds), 0), LONGEST_SHOW)}
    if view not in (None, ""):
        out["view"] = str(view)
    return out


def find_view(config, view):
    """Whether the dashboard [config] has a [view] with this path or number."""
    views = config.get("views") if isinstance(config, dict) else None
    views = views if isinstance(views, list) else []
    if any(isinstance(one, dict) and one.get("path") == str(view) for one in views):
        return True
    return str(view).isdecimal() and int(view) < len(views)
