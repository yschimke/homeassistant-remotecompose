#!/usr/bin/env python3
"""Home Assistant dashboards, live in a terminal.

  terrazzo.py                     the public demo home, live
  terrazzo.py wall-panel          one dashboard (--list names them)
  terrazzo.py --print             print the dashboard once and exit
  terrazzo.py --serve 8099        then: curl "localhost:8099/?cols=$COLUMNS"
                                  live: curl -N "localhost:8099/?cols=$COLUMNS&rows=$LINES&watch=1"

Your own home: set HA_URL, and HA_TOKEN to a long-lived access token. See README.md for what it
needs. rcli (https://github.com/AshleyIngram/rcli) does the drawing: put it on the PATH or set RCLI.

The buttons at the bottom change page and list the dashboards. Keys: n/p, arrows or the wheel change
page; d lists dashboards; 1-9 change view; click to tap; q quits.
"""
import argparse
import base64
import http.server
import json
import os
import queue
import re
import select
import shutil
import signal
import subprocess
import sys
import threading
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request

DEMO = "https://ha-demo.coo.ee"
API = "/api/terrazzo/wall/v1"
CELL_W, CELL_H = 8, 16  # rcli's default cell, in the design's dp
MAX_COLS, MAX_ROWS = 256, 128  # the wall API's largest screen is 2048 dp a side
POLL_SECONDS = 25
ANIMATION_SECONDS = 1.0  # how long a change is animated at FRAME_SECONDS; then once a second
FRAME_SECONDS = 0.1
ACTION_TYPE = "ee.schimke.ha.rc.components.HaAction."


class ClientError(Exception):
    """Something to tell the user in a sentence."""


class NoRedirects(urllib.request.HTTPRedirectHandler):
    """urllib would send the token on to wherever a redirect points."""

    def redirect_request(self, *_):
        return None


def clean(text):
    """[text] from the server with nothing in it that a terminal obeys."""
    return "".join(c if unicodedata.category(c)[0] != "C" else " " for c in str(text))


class Home:
    """Home Assistant's side: sign-in and the wall display API."""

    def __init__(self, url=None, token=None):
        self.url = (url or os.environ.get("HA_URL") or DEMO).rstrip("/")
        self.given = token or os.environ.get("HA_TOKEN")
        self.demo = self.url == DEMO and not self.given
        self.opener = urllib.request.build_opener(NoRedirects)
        self.blobs = {}
        if not self.demo and not self.given:
            raise ClientError(f"Set HA_TOKEN to a long-lived access token for {self.url}")
        self.auth = self.sign_in()

    def sign_in(self):
        token = self.given
        if self.demo:
            client = DEMO + "/"
            flow = self.json("/auth/login_flow", {"client_id": client, "redirect_uri": client,
                                                  "handler": ["homeassistant", None]}, auth={})
            done = self.json("/auth/login_flow/" + flow["flow_id"],
                             {"client_id": client, "username": "demo", "password": "demo"}, auth={})
            form = {"grant_type": "authorization_code", "code": done["result"], "client_id": client}
            token = json.loads(self.send("/auth/token", urllib.parse.urlencode(form).encode(), {}))["access_token"]
        return {"Authorization": "Bearer " + token}

    def send(self, path, data=None, headers=None, timeout=POLL_SECONDS + 35):
        request = urllib.request.Request(self.url + path, data=data, headers=headers or {})
        with self.opener.open(request, timeout=timeout) as answer:
            return answer.read()

    def json(self, path, body=None, auth=None):
        headers = dict(self.auth if auth is None else auth)
        data = None
        if body is not None:
            headers["Content-Type"], data = "application/json", json.dumps(body).encode()
        return json.loads(self.send(path, data, headers))

    def get(self, path, body=None):
        """As [json], signing in again once if the demo's token has run out."""
        try:
            return self.json(path, body)
        except urllib.error.HTTPError as error:
            if error.code == 401 and self.demo:
                self.auth = self.sign_in()
                return self.json(path, body)
            raise

    def dashboards(self):
        return self.get(API + "/dashboards")["dashboards"]

    def layout(self, dashboard):
        return self.get(f"{API}/dashboards/{urllib.parse.quote(dashboard, safe='')}")

    def design(self, card):
        sha = card["design"]
        if sha not in self.blobs:
            self.blobs[sha] = self.send(card["rc"], headers=self.auth)
        return self.blobs[sha]

    def tap(self, dashboard, page, action, ask):
        path = f"{API}/actions/{urllib.parse.quote(dashboard, safe='')}/{urllib.parse.quote(page, safe='')}"
        return self.get(path, {"action": action, **({"ask": True} if ask else {})})


def problem(error):
    """[error] as a sentence, with the server's own words when it sent some."""
    if isinstance(error, urllib.error.HTTPError):
        try:
            said = json.loads(error.read()).get("message")
        except (ValueError, OSError, AttributeError):
            said = None
        if error.code == 401:
            return "Home Assistant refused the token (HA_TOKEN)"
        if error.code == 404 and not said:
            return "Not found: is the Terrazzo integration installed there?"
        return clean(said or f"Home Assistant answered {error.code}")
    if isinstance(error, urllib.error.URLError):
        return clean(f"Can't reach Home Assistant: {error.reason}")
    return clean(error) or type(error).__name__


class Pages:
    """One view of a dashboard as pages the size of the terminal, kept up to date by polling."""

    def __init__(self, home, dashboard, view, cols, rows, light):
        self.home, self.dashboard, self.view = home, dashboard, view
        self.query = {"screens": view, "width": cols * CELL_W, "height": rows * CELL_H, "density": 1,
                      "font_scale": 1, "profile": "androidx", "dark": 0 if light else 1}
        self.cursor, self.ids, self.cards = "", [], {}
        self.packed = False  # whether [ids] has come: a view can have no pages at all

    def poll(self, wait):
        """The changes since the last poll. Doesn't apply them: see [apply]."""
        query = urllib.parse.urlencode({**self.query, "wait": wait, "since": self.cursor})
        answer = self.home.get(f"{API}/values/{urllib.parse.quote(self.dashboard, safe='')}?{query}")
        self.cursor = answer["cursor"]
        return answer

    def apply(self, answer):
        """Takes in [answer]; the ids of the pages that changed."""
        if answer.get("reset"):
            self.cards = {}
        if "screens" in answer:  # left out when it hasn't changed
            self.ids, self.packed = answer["screens"], True
        for page, change in answer["cards"].items():
            if {"design", "error", "hidden"} & change.keys():
                self.cards[page] = change  # whole again: nothing of the old design's values stays
            else:
                card = self.cards.setdefault(page, {})
                self.cards[page] = {**card, "values": {**card.get("values", {}), **change.get("values", {})}}
        return set(answer["cards"])

    def ready(self, page):
        return bool({"design", "error", "hidden"} & self.cards.get(page, {}).keys())


class Rcli:
    """An `rcli stream` process: designs, values and input in; terminal output and taps back."""

    def __init__(self, profile, cols, rows, light, on_message, inline=False):
        program = os.environ.get("RCLI") or shutil.which("rcli")
        if not program:
            raise ClientError("Can't find rcli: put it on the PATH or set RCLI (see README.md)")
        try:
            self.process = subprocess.Popen([program, "stream", "--profile", profile], stdin=subprocess.PIPE,
                                            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                            start_new_session=True)
        except OSError as error:
            raise ClientError(f"Can't run {program}: {error.strerror}") from error
        self.names, self.lock = set(), threading.Lock()
        self.changed, self.ticked, self.repaint = time.monotonic(), 0, False
        self.reader = threading.Thread(target=self.read, args=(on_message,), daemon=True)
        self.reader.start()
        self.size(cols, rows, inline)
        self.send(type="set_theme", theme="light" if light else "dark")

    def read(self, on_message):
        for line in self.process.stdout:
            start = line.find(b'{"type"')  # rcli may print a document's debug messages around these
            if start < 0:
                continue
            try:
                message = json.loads(line[start:])
            except ValueError:
                continue
            if message["type"] == "frame":
                self.repaint = message.get("needsRepaint", False)
            on_message(message)
        on_message({"type": "closed"})

    def send(self, **message):
        try:
            with self.lock:
                self.process.stdin.write((json.dumps(message) + "\n").encode())
                self.process.stdin.flush()
        except (OSError, ValueError):
            pass  # `closed` says so

    def size(self, cols, rows, inline=False):
        self.send(type="resize", columns=cols, rows=rows, cellPixelWidth=CELL_W, cellPixelHeight=CELL_H,
                  density=1, inlineMode=inline)

    def tick(self):
        """`rcli stream` draws only when it's told something, so a clock or an animation needs a nudge."""
        now = time.monotonic()
        every = FRAME_SECONDS if now - self.changed < ANIMATION_SECONDS else 1.0
        if self.repaint and now - self.ticked >= every:
            self.ticked, self.repaint = now, False  # until its frame is back, so a slow rcli doesn't fall behind
            self.send(type="set_variable", name="USER:terrazzo.tick", intValue=0)

    def values(self, values):
        self.changed = time.monotonic()
        for name, value in values.items():
            wire = name if ":" in name else "USER:" + name
            if value is None:
                # A number that isn't one now. rcli's stream has no NaN, so the design's own value
                # stands in: at least the last reading doesn't stay up as if it were current.
                if wire in self.names:
                    self.names.discard(wire)
                    self.send(type="set_variable", name=wire, clear=True)
                continue
            self.names.add(wire)
            if isinstance(value, bool):
                field, value = "intValue", int(value)
            else:
                field = "intValue" if isinstance(value, int) else \
                    "floatValue" if isinstance(value, float) else "stringValue"
            self.send(type="set_variable", name=wire, **{field: value})

    def show(self, design, values):
        """A new document with its values. Two pages' slots share names, so the last one's go first."""
        for name in self.names - {n if ":" in n else "USER:" + n for n, v in values.items() if v is not None}:
            self.send(type="set_variable", name=name, clear=True)
        self.names = set()
        self.values(values)
        self.send(type="load_document", dataBase64=base64.b64encode(design).decode())

    def finish(self):
        self.send(type="shutdown")
        self.reader.join(20)
        self.stop()

    def stop(self):
        self.process.kill()
        self.process.wait()


KEYS = {
    b"\x1b[C": "next", b"\x1b[6~": "next", b"\x1b[B": "next", b"n": "next", b" ": "next",
    b"\x1b[D": "previous", b"\x1b[5~": "previous", b"\x1b[A": "previous", b"p": "previous",
    b"d": "menu", b"\r": "enter", b"\n": "enter", b"\x1b": "back", b"q": "quit",
}
SEQUENCE = re.compile(rb"\x1b\[<(\d+);(\d+);(\d+)([Mm])|\x1b[\[O][0-9;?]*[ -/]*[@-~]|\x1b|[^\x1b]", re.S)


def read_keys(data):
    """What was pressed in [data], and what is left of a sequence that hasn't all arrived."""
    found = []
    partial = re.search(rb"\x1b(\[[<0-9;?]*)?$", data)
    data, rest = (data[:partial.start()], data[partial.start():]) if partial else (data, b"")
    for match in SEQUENCE.finditer(data):
        if match.group(1):
            code, col, row = (int(match.group(i)) for i in (1, 2, 3))
            if code & 64:
                found.append(("key", "next" if code & 1 else "previous"))
            elif code & 3 == 0:
                kind = "up" if match.group(4) == b"m" else "move" if code & 32 else "down"
                found.append(("mouse", kind, col - 1, row - 1))
        else:
            text = match.group(0).replace(b"\x1bO", b"\x1b[")
            found.append(("key", KEYS.get(text) or text.decode("latin-1")))
    return found, rest


def describe(value, values):
    """A tap in words, from the document's action and the page's values."""
    try:
        action = json.loads(value)
    except (TypeError, ValueError):
        return "Tap this card?"
    if not isinstance(action, dict):
        return "Tap this card?"
    slot = action.get("entityId")
    name = values.get(f"{slot}.name") or slot or "this card"
    kind = str(action.get("type", "")).removeprefix(ACTION_TYPE)
    return clean(f"Toggle {name}?" if kind == "Toggle" else f"Tap {name}?")


class App:
    """The live screen: everything happens on the main thread, from one queue of events."""

    def __init__(self, home, dashboard, view, args, out=None):
        self.home, self.dashboard, self.view, self.args = home, dashboard, view, args
        self.out = out or sys.stdout
        self.events = queue.Queue()
        self.layout = home.layout(dashboard)
        self.index, self.shown, self.pages, self.rcli = 0, None, None, None
        self.playing = False  # whether rcli's document is what's on screen, rather than a message
        self.hold, self.full_next, self.drawn, self.bar_text = [], False, False, None
        self.message, self.message_until, self.problem = "", 0, ""
        self.question = None
        self.buttons = []  # the bar's: first column, the one after the last, and the key it stands for
        self.menu, self.choice = None, 0  # the list of places, while it's what's on screen
        self.pressing = False  # whether the mouse went down on a card
        self.measure()

    # What's on screen

    def measure(self):
        size = shutil.get_terminal_size((80, 24))
        self.cols = max(1, min(MAX_COLS, size.columns))
        self.rows = max(1, min(MAX_ROWS, size.lines - 1))
        self.last_row = max(2, size.lines)

    def write(self, text):
        self.out.write(text)
        self.out.flush()

    def bar(self):
        views = self.layout.get("views", [])
        title = views[self.view].get("title") if self.view < len(views) else None
        total = len(self.pages.ids) if self.pages else 0
        self.buttons = []
        if self.question:
            return f" {self.question['text']}  y/n"[:self.cols].ljust(self.cols)
        buttons = ""
        for label, key in (("[≡]", "menu"), ("[▲]", "previous"), ("[▼]", "next")):
            buttons += " "
            self.buttons.append((len(buttons), len(buttons) + len(label), key))
            buttons += label
        if self.message and time.monotonic() < self.message_until:
            text = " " + self.message
        elif self.menu:
            text = " Click one, or Enter  Esc back  q quit"
        else:
            parts = [self.layout.get("title") or self.dashboard, title if title != self.layout.get("title") else None]
            text = " " + " > ".join(clean(p) for p in parts if p)
            text += f"  page {self.index + 1}/{total}" if total else \
                "  no pages" if self.pages and self.pages.packed else "  loading"
            text += f"  {self.problem}" if self.problem else ""
            text += "  d dashboards  n/p page" + ("  1-9 view" if len(views) > 1 else "") + "  q quit"
        return (buttons + " " + text)[:self.cols].ljust(self.cols)

    def draw_bar(self, force=False):
        text = self.bar()
        if force or text != self.bar_text:
            self.bar_text = text
            self.write(f"\x1b[{self.last_row};1H\x1b[0;7m{text}\x1b[0m")

    def say(self, text, seconds=5):
        self.message, self.message_until = clean(text), time.monotonic() + seconds

    # Pages

    def open_view(self, view, index=0):
        self.view, self.index, self.shown, self.playing = view, index, None, False
        self.question = self.menu = None
        self.pages = Pages(self.home, self.dashboard, view, self.cols, self.rows, self.args.light)
        threading.Thread(target=self.follow, args=(self.pages,), daemon=True).start()

    def follow(self, pages):
        """Polls [pages] until another view replaces it."""
        wait = 0
        while self.pages is pages:
            try:
                answer = pages.poll(wait)
                wait = POLL_SECONDS
                self.events.put(("poll", pages, answer))
            except (OSError, ValueError, KeyError) as error:
                self.events.put(("lost", pages, problem(error)))
                time.sleep(5)

    def page(self):
        ids = self.pages.ids
        return ids[min(self.index, len(ids) - 1)] if ids else None

    def show_page(self):
        if self.menu:
            return  # [close_menu] shows it
        self.pressing = False
        page = self.page()
        if not self.pages.ready(page) if page else not self.pages.packed:
            return
        card = self.pages.cards[page] if page else {}
        self.shown = page
        self.playing = "design" in card
        if not self.playing:
            self.write("\x1b[H\x1b[0m\x1b[2J " + clean(card.get("error") or "Nothing to show here just now"))
            self.draw_bar(force=True)
            return
        try:
            design = self.home.design(card)
        except OSError as error:
            self.shown, self.playing = None, False
            self.say(problem(error))
            return
        # Nothing rcli draws is written while the values change under the old document. It sends only
        # what differs from its last frame, so a change of size comes last, for a whole one to write.
        self.hold.append(self.rows + 1)
        self.rcli.show(design, card.get("values", {}))
        self.rcli.size(self.cols, self.rows + 1)
        self.rcli.size(self.cols, self.rows)

    def turn(self, by):
        total = len(self.pages.ids)
        index = min(max(self.index + by, 0), max(total - 1, 0))
        if index != self.index:
            self.index = index
            self.show_page()

    # The list of dashboards, with this one's views

    def open_menu(self):
        def run():
            try:
                self.events.put(("menu", self.home.dashboards()))
            except (OSError, ValueError, KeyError) as error:
                self.events.put(("said", problem(error)))
        threading.Thread(target=run, daemon=True).start()

    def on_menu(self, dashboards):
        if not dashboards:
            return self.say("There are no dashboards to list")
        views = self.layout.get("views", [])
        self.menu, self.choice = [], 0
        for item in dashboards:
            path, here = item["url_path"], item["url_path"] == self.dashboard
            if here:
                self.choice = len(self.menu) + (1 + self.view if len(views) > 1 else 0)
            self.menu.append((item.get("title") or path, path, 0))
            if here and len(views) > 1:
                self.menu += [(f"   {view.get('title') or f'View {index + 1}'}", path, index)
                              for index, view in enumerate(views)]
        self.playing = False
        self.draw_menu()

    def menu_top(self):
        """The first place listed, so that the chosen one is on screen."""
        return max(0, self.choice - self.rows + 1)

    def draw_menu(self):
        top = self.menu_top()
        lines = [f"\x1b[{row + 1};1H\x1b[{7 if top + row == self.choice else 0}m" +
                 f" {clean(label)}"[:self.cols].ljust(self.cols)
                 for row, (label, _, _) in enumerate(self.menu[top:top + self.rows])]
        self.write("\x1b[0m\x1b[2J" + "".join(lines) + "\x1b[0m")
        self.draw_bar(force=True)

    def close_menu(self):
        self.menu, self.shown = None, None
        self.show_page()

    def on_menu_input(self, key):
        if key in ("next", "previous"):
            self.choice = min(max(self.choice + (1 if key == "next" else -1), 0), len(self.menu) - 1)
            self.draw_menu()
        elif key == "enter" and self.menu:
            _, dashboard, view = self.menu[self.choice]
            self.go(dashboard, view)
        elif key in ("menu", "back"):
            self.close_menu()

    # Events

    def on_poll(self, pages, answer):
        if pages is not self.pages:
            return
        self.problem = ""
        if answer.get("etag") and self.layout.get("etag") not in (None, answer["etag"]):
            self.layout = self.home.layout(self.dashboard)
            self.view = min(self.view, max(len(self.layout.get("views", [])) - 1, 0))
            return self.open_view(self.view, self.index)
        changed = pages.apply(answer)
        self.index = min(self.index, max(len(pages.ids) - 1, 0))
        page = self.page()
        if page is None or self.shown != page or answer["cards"].get(page, {}).keys() & {"design", "error", "hidden"}:
            self.show_page()
        elif page in changed:
            self.rcli.values(answer["cards"][page].get("values", {}))

    def on_rcli(self, message):
        kind = message["type"]
        if kind == "frame":
            self.drawn = True
            if self.full_next:
                self.full_next = False
                self.hold.pop(0)
                if not self.hold and self.playing:
                    self.write("\x1b[0m\x1b[2J\x1b[H" + message["wire"] + "\x1b[0m")
                    self.draw_bar(force=True)
            elif self.hold:
                self.full_next = message["rows"] == self.hold[0]
            elif message["wire"] and self.playing:
                self.write(message["wire"] + "\x1b[0m")
        elif kind == "host_action" and message.get("name") == "ha":
            self.on_tap(message.get("value") or "")
        elif kind == "error":
            if self.hold and not self.drawn and message.get("code") == "invalid_document":
                self.hold.pop(0)  # rcli has no document yet, so no frame will come
            self.say("rcli: " + message.get("message", "error"))
        elif kind == "closed":
            raise ClientError("rcli stopped")

    def on_tap(self, action):
        if self.question or not self.playing:
            return
        tap = {"dashboard": self.dashboard, "page": self.shown, "action": action, "ask": True}
        if self.args.no_ask:
            return self.run_tap(tap)
        self.question = {"text": describe(action, self.pages.cards[self.shown].get("values", {})), "tap": tap}

    def run_tap(self, tap):
        def run():
            try:
                self.events.put(("tapped", tap, self.home.tap(**tap)))
            except (OSError, ValueError) as error:
                self.events.put(("said", problem(error)))
        threading.Thread(target=run, daemon=True).start()

    def on_tapped(self, tap, answer):
        action = answer.get("action") or {}
        question = action.get("confirmation")
        if answer.get("ran"):
            self.say("Done: " + answer["ran"])
        elif question and tap["ask"]:
            text = question.get("text") if isinstance(question, dict) else None
            self.question = {"text": clean(text or "Are you sure?"), "tap": {**tap, "ask": False}}
        elif action.get("kind") == "Navigate":
            self.navigate(str(action.get("path", "")))
        elif action.get("kind") == "Url":
            self.say(action.get("url") or action.get("path") or "", 15)
        else:
            self.say("That tap only opens details, which a terminal can't show")

    def navigate(self, path):
        parts = [p for p in urllib.parse.urlparse(path).path.split("/") if p]
        self.go(parts[0] if parts else self.dashboard, parts[1] if len(parts) > 1 else "0")

    def go(self, dashboard, target):
        """Opens [target]: a view's index, or from a link its path or index as text."""
        layout = self.layout
        if dashboard != self.dashboard:
            try:
                layout = self.home.layout(dashboard)
            except (OSError, ValueError) as error:
                return self.say(problem(error))
        for index, view in enumerate(layout.get("views", [])):
            if target == index or target in (view.get("path"), str(index)):
                self.dashboard, self.layout = dashboard, layout
                return self.open_view(index)
        self.say(f"No view {target}")

    def on_input(self, event):
        if event[0] == "mouse":
            _, kind, col, row = event
            if kind == "down":
                self.pressing = False
                if row == self.last_row - 1:
                    key = next((key for start, end, key in self.buttons if start <= col < end), None)
                    return key is None or self.on_input(("key", key))
                if self.menu:
                    if self.menu_top() + row < len(self.menu) and row < self.rows:
                        self.choice = self.menu_top() + row
                        self.on_menu_input("enter")
                    return True
                self.pressing = row < self.rows and col < self.cols
            if self.playing and not self.question and self.pressing:
                self.rcli.send(type="mouse_event", kind=kind, col=min(col, self.cols - 1), row=min(row, self.rows - 1))
                self.rcli.changed = time.monotonic()
            return True
        key = event[1]
        if self.question:
            question, self.question = self.question, None
            if key in ("y", "Y"):
                self.run_tap(question["tap"])
            return key != "quit"
        if key == "quit":
            return False
        if self.menu:
            self.on_menu_input(key)
        elif key == "menu":
            self.open_menu()
        elif key in ("next", "previous"):
            self.turn(1 if key == "next" else -1)
        elif key.isdigit() and 0 < int(key) <= len(self.layout.get("views", [])) and int(key) - 1 != self.view:
            self.open_view(int(key) - 1)
        return True

    def on_resize(self):
        self.measure()
        self.write("\x1b[0m\x1b[2J")
        self.bar_text = None
        self.open_view(self.view, 0)

    def handle(self, event):
        """False to quit."""
        kind, *rest = event
        if kind == "input":
            return self.on_input(rest[0])
        if kind == "poll":
            self.on_poll(*rest)
        elif kind == "lost" and rest[0] is self.pages:
            self.problem = rest[1]
        elif kind == "rcli":
            self.on_rcli(rest[0])
        elif kind == "tapped":
            self.on_tapped(*rest)
        elif kind == "menu":
            self.on_menu(*rest)
        elif kind == "said":
            self.say(rest[0])
        elif kind == "resize":
            self.on_resize()
        return True

    def run(self):
        import termios
        import tty

        keyboard = sys.stdin.fileno()
        before = termios.tcgetattr(keyboard)
        self.rcli = Rcli(self.args.profile, self.cols, self.rows, self.args.light,
                         lambda message: self.events.put(("rcli", message)))

        def read_input():
            rest = b""
            while True:
                if rest and not select.select([keyboard], [], [], 0.05)[0]:
                    if rest == b"\x1b":  # Escape on its own
                        self.events.put(("input", ("key", "back")))
                    rest = b""
                data = os.read(keyboard, 4096)
                if not data:
                    return self.events.put(("input", ("key", "quit")))
                found, rest = read_keys(rest + data)
                for item in found:
                    self.events.put(("input", item))

        def end(*_):
            raise KeyboardInterrupt

        signal.signal(signal.SIGWINCH, lambda *_: self.events.put(("resize",)))
        for name in (signal.SIGTERM, signal.SIGHUP):
            signal.signal(name, end)
        try:
            tty.setcbreak(keyboard)
            # Another screen, no cursor, and clicks, drags and the wheel as text.
            self.write("\x1b[?1049h\x1b[?25l\x1b[?1000h\x1b[?1002h\x1b[?1006h\x1b[2J")
            threading.Thread(target=read_input, daemon=True).start()
            self.open_view(self.view)
            going = True
            while going:
                self.draw_bar()
                try:
                    going = self.handle(self.events.get(timeout=FRAME_SECONDS))
                except queue.Empty:
                    pass
                if self.playing and not self.hold:
                    self.rcli.tick()
        finally:
            self.pages = None
            self.rcli.stop()
            self.write("\x1b[0m\x1b[?1006l\x1b[?1002l\x1b[?1000l\x1b[?25h\x1b[?1049l")
            termios.tcsetattr(keyboard, termios.TCSADRAIN, before)


# Without a keyboard: printing, and curl


def wait_for(pages, index):
    """The page at [index], once its design has been made, or None past the last."""
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        if pages.packed and index >= len(pages.ids):
            return None
        if pages.ids and pages.ready(pages.ids[index]):
            return pages.ids[index]
        pages.apply(pages.poll(5 if pages.cursor else 0))
    raise ClientError("The dashboard's designs took more than 30 seconds")


def print_pages(home, dashboard, view, args, write):
    pages = Pages(home, dashboard, view, args.cols, args.rows, args.light)
    index = 0
    while (page := wait_for(pages, index)) is not None:
        index += 1
        card = pages.cards[page]
        if "design" not in card:
            if "error" in card:
                write(clean(card["error"]) + "\n")
            continue
        frames = []
        rcli = Rcli(args.profile, args.cols, args.rows, args.light,
                    lambda message: frames.append(message.get("wire", "")), inline=True)
        try:
            rcli.show(home.design(card), card.get("values", {}))
            rcli.finish()
        finally:
            rcli.stop()
        lines = "".join(frames).replace("\r", "").split("\n")
        while lines and not re.sub(r"\x1b\[[0-9;:]*[A-Za-z]", "", lines[-1]).strip():
            lines.pop()
        write("\n".join(lines) + "\x1b[0m\n")


def watch_page(home, dashboard, view, args, write):
    """One page, for as long as [write] works."""
    pages = Pages(home, dashboard, view, args.cols, args.rows, args.light)
    if wait_for(pages, args.page - 1) is None:
        return write(f"There is no page {args.page}\n")
    lock, broken = threading.Lock(), threading.Event()

    def send(text):
        try:
            with lock:
                write(text)
        except OSError:
            broken.set()

    rcli, shown, change = None, None, {}
    done = threading.Event()

    def tick():
        while not done.wait(FRAME_SECONDS):
            if playing := rcli:
                playing.tick()

    threading.Thread(target=tick, daemon=True).start()
    try:
        while not broken.is_set():
            # The wall API packs the pages again when the dashboard or a card changes: new ids.
            page = pages.ids[min(args.page, len(pages.ids)) - 1] if pages.ids else None
            card = pages.cards.get(page, {})
            ready = page is None or pages.ready(page)  # None: the view has no pages left
            if ready and (page != shown or {"design", "error", "hidden"} & change.keys()):
                # A new rcli draws all of the page, rather than what differs from its last one.
                if rcli:
                    rcli.stop()
                    rcli.reader.join()
                    rcli = None
                send("\x1b[0m\x1b[2J\x1b[H")
                shown = page
                if "design" in card:
                    design = home.design(card)
                    rcli = Rcli(args.profile, args.cols, args.rows, args.light,
                                lambda message: send(message.get("wire", "")))
                    rcli.show(design, card.get("values", {}))
                else:
                    send(clean(card.get("error") or "Nothing to show here just now"))
            elif rcli and page == shown:
                rcli.values(change.get("values", {}))
            try:
                answer = pages.poll(POLL_SECONDS)
                pages.apply(answer)
                change = answer["cards"].get(shown, {})
            except (OSError, ValueError):
                change = {}
                time.sleep(5)
            send("\x1b[0m")  # notices a curl that has gone, when nothing changes for a while
    finally:
        done.set()
        if rcli:
            rcli.stop()


def serve(home, dashboard, view, args):
    port = args.serve
    hosts = {f"{name}:{port}" for name in ("localhost", "127.0.0.1")}

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            # A web page can point its own name at this machine; it can't change the Host it sends.
            if self.headers.get("Host") not in hosts:
                return self.send_error(403, "Ask for localhost")
            url = urllib.parse.urlparse(self.path)
            query = dict(urllib.parse.parse_qsl(url.query))
            here = argparse.Namespace(**vars(args))
            live = "watch" in query
            try:
                here.cols = min(MAX_COLS, max(1, int(query.get("cols", 100))))
                here.rows = min(MAX_ROWS, max(1, int(query.get("rows", 40 if live else args.rows))))
                here.page = max(1, int(query.get("page", 1)))
                which = int(query.get("view", view + 1)) - 1
            except ValueError:
                return self.send_error(400, "cols, rows, page and view are numbers")
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.end_headers()

            def write(text):
                self.wfile.write(text.encode())
                self.wfile.flush()

            try:
                (watch_page if live else print_pages)(
                    home, urllib.parse.unquote(url.path.strip("/")) or dashboard, which, here, write)
            except (BrokenPipeError, ConnectionResetError):
                pass
            except (OSError, ValueError, KeyError, ClientError) as error:
                write(problem(error) + "\n")

        def log_message(self, *_):
            pass

    print(f'Listening on this machine only. Try: curl "localhost:{port}/?cols=$COLUMNS"', file=sys.stderr)
    http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


def arguments(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("dashboard", nargs="?", help="its path in Home Assistant (default: Terrazzo's own choice)")
    parser.add_argument("--view", type=int, default=1, help="which view, from 1")
    parser.add_argument("--light", action="store_true", help="light cards")
    parser.add_argument("--profile", choices=["auto", "standard", "kitty"], help="rcli's profile")
    parser.add_argument("--no-ask", action="store_true", help="run taps without asking, except a card's own question")
    how = parser.add_mutually_exclusive_group()
    how.add_argument("--list", action="store_true", help="list the dashboards")
    how.add_argument("--print", action="store_true", dest="once", help="print the dashboard once and exit")
    how.add_argument("--serve", type=int, metavar="PORT", help="answer curl on this machine")
    args = parser.parse_args(argv)
    if args.view < 1:
        parser.error("--view counts from 1")
    args.cols = min(MAX_COLS, shutil.get_terminal_size((100, 24)).columns)
    args.rows = 90  # pages overlap, so tall ones repeat fewer cards
    args.profile = args.profile or ("standard" if args.serve else "auto")
    return args


def main():
    args = arguments()
    try:
        home = Home()
        dashboards = home.dashboards()
        if args.list:
            for item in dashboards:
                print(f"{clean(item['url_path'])}\t{clean(item.get('title') or '')}")
            return
        chosen = next((d["url_path"] for d in dashboards if d.get("default")), "lovelace")
        dashboard, view = args.dashboard or chosen, args.view - 1
        if args.serve:
            serve(home, dashboard, view, args)
        elif args.once or not (sys.stdin.isatty() and sys.stdout.isatty()):
            print_pages(home, dashboard, view, args, lambda text: print(text, end="", flush=True))
        else:
            App(home, dashboard, view, args).run()
    except KeyboardInterrupt:
        pass
    except BrokenPipeError:
        os.dup2(os.open(os.devnull, os.O_WRONLY), 1)
    except (ClientError, OSError, ValueError) as error:
        sys.exit("terrazzo: " + problem(error))


if __name__ == "__main__":
    main()
