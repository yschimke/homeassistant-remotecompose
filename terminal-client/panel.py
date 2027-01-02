#!/usr/bin/env python3
"""A Home Assistant dashboard as a web page, live, for a phone or tablet used as a desk panel.

  panel.py                        the public demo home
  panel.py wall-panel             one dashboard (--list names them)

It prints the page's address. Put that in PhoneBox's Custom HTML widget (Web page address), or open
it in any browser on your network. Your own home: set HA_URL, and HA_TOKEN to a long-lived access
token. The token stays on this computer. See panel.md.

Needs terrazzo.py beside it, and nothing else.
"""
import argparse
import hmac
import http.server
import json
import os
import pathlib
import re
import secrets
import socket
import sys
import threading
import time
import urllib.parse
import urllib.request

import terrazzo
from terrazzo import API, ClientError, clean, problem

PORT = 8770
PLAYER = "https://ha.coo.ee/embed/v1/rc-player.js"
MAX_SIDE = 2048  # the wall API's largest screen, in dp
MAX_FEEDS = 16  # sizes, dashboards and views followed at once
IDLE_SECONDS = 90  # a view nobody has asked for is followed no longer
WAIT_SECONDS = 25
RETRY_SECONDS = 5
MAX_BODY = 16 * 1024
SHA = re.compile(r"[0-9a-zA-Z]{1,128}")
NAME = re.compile(r"[0-9a-z_]+\.s[0-9]+")

CSP = ("default-src 'none'; script-src 'self'; connect-src 'self'; img-src 'self' blob: data:; "
       "style-src 'unsafe-inline' https://fonts.googleapis.com; font-src https://fonts.gstatic.com data:; "
       "base-uri 'none'; form-action 'none'")


class Feed(terrazzo.Pages):
    """One view at one size, polled on a thread of its own for as long as somebody asks for it."""

    def __init__(self, home, dashboard, view, width, height, light):
        super().__init__(home, dashboard, view, 1, 1, light)
        self.query.update(width=width, height=height)
        self.seq, self.problem, self.asked, self.closed = 0, None, time.monotonic(), False
        self.changed = threading.Condition()
        threading.Thread(target=self.follow, daemon=True).start()

    def follow(self):
        while not self.closed:
            if time.monotonic() - self.asked > IDLE_SECONDS:
                self.close()
                return
            try:
                answer = self.poll(WAIT_SECONDS if self.cursor else 0)
                with self.changed:
                    if self.apply(answer) or "screens" in answer or self.problem or not self.seq:
                        self.tell(None)
            except (OSError, ValueError, KeyError) as error:
                with self.changed:
                    said = problem(error)
                    if said != self.problem:
                        self.tell(said)
                time.sleep(RETRY_SECONDS)

    def tell(self, said):
        self.problem, self.seq = said, self.seq + 1
        self.changed.notify_all()

    def close(self):
        with self.changed:
            self.closed = True
            self.changed.notify_all()

    def state(self, since, index):
        """Page [index] as it is now, once something has changed after [since]."""
        self.asked = time.monotonic()
        with self.changed:
            self.changed.wait_for(lambda: self.closed or self.seq > since, WAIT_SECONDS)
            self.asked = time.monotonic()
            state = {"seq": self.seq, "problem": self.problem, "ready": self.packed, "pages": len(self.ids)}
            if not self.ids:
                return state
            index = min(index, len(self.ids) - 1)
            card = self.cards.get(self.ids[index], {})
            state.update(index=index, page=self.ids[index])
            if "design" in card:
                state.update(design=card["design"], values=card.get("values", {}))
            elif "error" in card:
                state["error"] = clean(card["error"])
            else:
                state["ready"] = self.packed and "hidden" in card
            return state

    def rc(self, design):
        with self.changed:
            return next((card for card in self.cards.values() if card.get("design") == design), None)


class Panel:
    """What the page asks for, apart from HTTP."""

    def __init__(self, home, dashboard, view, read_only=False):
        self.home, self.dashboard, self.view = home, dashboard, view
        self.read_only = read_only
        self.feeds, self.layouts, self.lock = {}, {}, threading.Lock()

    def view_index(self, dashboard, view):
        """[view]'s number: it is one already, or a view's path as a link names it."""
        known, at = self.layouts.get(dashboard, (None, 0))
        if known is None or time.monotonic() - at > 60:
            known = self.home.layout(dashboard).get("views", [])
            self.layouts[dashboard] = known, time.monotonic()
        for index, each in enumerate(known):
            if view in (each.get("path"), str(index)):
                return index
        raise ClientError(f"No view {view}")

    def feed(self, query):
        dashboard = query.get("dashboard") or self.dashboard
        view = self.view_index(dashboard, query.get("view") or str(self.view))
        width, height = (min(MAX_SIDE, max(1, int(query[side]))) for side in ("w", "h"))
        light = query.get("light") == "1"
        key = dashboard, view, width, height, light
        with self.lock:
            self.feeds = {k: feed for k, feed in self.feeds.items() if not feed.closed}
            if key not in self.feeds:
                if len(self.feeds) >= MAX_FEEDS:
                    self.feeds.pop(min(self.feeds, key=lambda k: self.feeds[k].asked)).close()
                self.feeds[key] = Feed(self.home, dashboard, view, width, height, light)
            return self.feeds[key]

    def design(self, sha):
        with self.lock:
            feeds = list(self.feeds.values())
        card = next(filter(None, (feed.rc(sha) for feed in feeds)), None)
        return card and self.home.design(card)

    def picture(self, query):
        """A slot's picture, by the address the wall API makes of these: never one the page gives."""
        if not NAME.fullmatch(query["slot"]):
            raise ValueError("slot")
        path = [query.get("dashboard") or self.dashboard, query["page"], query["slot"]]
        size = urllib.parse.urlencode({"w": min(MAX_SIDE, int(query["w"])), "format": "jpeg"})
        request = urllib.request.Request(
            f"{self.home.url}{API}/pictures/{'/'.join(urllib.parse.quote(p, safe='') for p in path)}?{size}",
            headers=self.home.auth)
        with self.home.opener.open(request, timeout=30) as answer:
            return answer.read()

    def tap(self, body):
        if self.read_only:
            return {"problem": "This panel only shows"}
        return self.home.tap(body.get("dashboard") or self.dashboard, body["page"], body["action"],
                             body.get("ask") is not False)


def handler(panel, key, player):
    files = {"": (PAGE.encode(), "text/html; charset=utf-8"), "panel.js": (SCRIPT.encode(), "text/javascript"),
             "player.js": (player, "text/javascript")}

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"
        timeout = 60

        def answer(self, body, kind="application/json", status=200, cache="no-store"):
            if not isinstance(body, bytes):
                body = json.dumps(body).encode()
            self.send_response(status)
            self.send_header("Content-Type", kind)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", cache)
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Referrer-Policy", "no-referrer")  # the address holds the key
            self.send_header("Content-Security-Policy", CSP)
            self.end_headers()
            self.wfile.write(body)

        def asked(self):
            """The path after the key and the query, or None without the key."""
            url = urllib.parse.urlparse(self.path)
            given, slash, path = url.path.lstrip("/").partition("/")
            if not slash or not hmac.compare_digest(given.encode("utf-8", "replace"), key.encode()):
                return None
            return path, dict(urllib.parse.parse_qsl(url.query))

        def refuse(self, status, text):
            self.close_connection = True
            self.answer({"problem": text}, status=status)

        def guarded(self, work):
            try:
                work()
            except (BrokenPipeError, ConnectionResetError):
                self.close_connection = True
            except (KeyError, TypeError, AttributeError):
                self.refuse(400, "Something is missing from the request")
            except (OSError, ValueError, ClientError) as error:
                self.refuse(502, problem(error))

        def do_GET(self):
            asked = self.asked()
            if asked is None:
                return self.refuse(404, "Not here")
            path, query = asked
            if path in files:
                return self.guarded(lambda: self.answer(*files[path]))
            if path == "state":
                return self.guarded(lambda: self.answer(
                    panel.feed(query).state(int(query["since"]), max(0, int(query["page"])))))
            if path == "picture":
                return self.guarded(lambda: self.answer(panel.picture(query), "image/jpeg"))
            if path.startswith("design/") and SHA.fullmatch(path.removeprefix("design/")):
                return self.guarded(lambda: self.design(path.removeprefix("design/")))
            self.refuse(404, "Not here")

        def design(self, sha):
            bytes_ = panel.design(sha)
            if bytes_ is None:
                return self.refuse(404, "No such design")
            self.answer(bytes_, "application/octet-stream", cache="private, max-age=31536000, immutable")

        def do_POST(self):
            asked = self.asked()
            if asked is None or asked[0] != "tap":
                return self.refuse(404, "Not here")
            size = self.headers.get("Content-Length", "")
            if not size.isdigit() or int(size) > MAX_BODY:
                return self.refuse(413, "Too long")
            self.guarded(lambda: self.answer(panel.tap(json.loads(self.rfile.read(int(size))))))

        def log_message(self, *_):
            pass  # a request's line holds the key

    return Handler


PAGE = """<!doctype html>
<html><head><meta charset="utf-8"><title>Terrazzo</title>
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="dark light">
<style>
html,body{margin:0;height:100%;overflow:hidden;background:transparent;font:15px Roboto,system-ui,sans-serif;
  touch-action:none;user-select:none;-webkit-user-select:none}
#cards{position:absolute;inset:0 32px 0 0}
body.one #cards{right:0}
canvas{position:absolute;left:0;top:0;width:100%;height:100%}
#bar{position:absolute;right:0;top:0;bottom:0;width:32px;display:flex;flex-direction:column}
body.one #bar{display:none}
#bar button{flex:1;width:32px;padding:0;border:0;background:none;color:#9aa5b1;font-size:18px}
#bar button[hidden]{display:none}
#bar button:disabled{opacity:.25}
#said{position:absolute;left:50%;bottom:10px;transform:translateX(-50%);max-width:85%;padding:8px 14px;
  border-radius:16px;background:#30353c;color:#f2f5f8}
#said:empty{display:none}
#question{position:absolute;inset:0;display:flex;flex-direction:column;gap:16px;align-items:center;
  justify-content:center;background:#14171be6;color:#f2f5f8;text-align:center;padding:16px}
#question[hidden]{display:none}
#question button{min-width:96px;min-height:48px;margin:0 8px;border:0;border-radius:24px;font:inherit;
  background:#3d4650;color:inherit}
#question #yes{background:#2f6fed}
</style></head><body>
<div id="cards"></div>
<div id="bar"><button id="back" aria-label="Back" hidden>&#8592;</button><button id="up" aria-label="Previous page">&#9650;</button><button id="down" aria-label="Next page">&#9660;</button></div>
<div id="said" role="status"></div>
<div id="question" role="dialog" hidden><div id="text"></div><div><button id="no">No</button><button id="yes">Yes</button></div></div>
<script src="player.js"></script><script src="panel.js"></script>
</body></html>
"""

SCRIPT = r"""'use strict';
const $ = (id) => document.getElementById(id);
const asked = new URLSearchParams(location.search);
// ?page=2 is that page alone, without the buttons: one widget, one page.
const only = asked.has('page') ? Math.max(1, Number(asked.get('page')) || 1) - 1 : null;
const start = { dashboard: asked.get('dashboard') || '', view: asked.get('view') ? String(asked.get('view') - 1) : '', page: only ?? 0 };
const AWAY_MS = 120000;  // a details page left open goes back by itself
let place = start, trail = [], shown = null, state = null, generation = 0, moved = 0, touched = 0;

const wire = (name) => (name.includes(':') ? name : 'USER:' + name);

/** Puts [values] into [player] by name. What isn't a number now (null) is NaN, so an old reading doesn't stay up. */
function put(player, values) {
  const context = player.getRemoteContext();
  for (const [name, value] of Object.entries(values)) {
    const key = wire(name), variable = context.getNamedVariables().get(key);
    if (!variable) continue;
    if (variable.type === 0) context.setNamedStringOverride(key, value === null ? '' : String(value));
    else if (variable.type === 1) context.setNamedFloatOverride(key, value === null ? NaN : Number(value));
    else if (variable.type === 4 && value !== null) context.setNamedIntegerOverride(key, Math.trunc(Number(value)));
  }
}

/**
 * Draws [player] now. A part whose height follows its width has none in the first layout, and the
 * player throws as it draws an empty layer. The next layout knows the height; [resize] also clears
 * what the frame that failed left on the canvas, so after one ([again]) it starts there.
 */
function paint(player, { width, height }, again = false) {
  for (let layout = again ? 1 : 0; ; layout++) {
    try { return layout ? player.resize(width, height) : player.repaint(); } catch (error) {
      if (layout === 4) throw error;
    }
  }
}

const scheme = () => asked.get('light') === '1' ? 'light' : 'dark';

async function draw(next, mine) {
  if (shown && shown.page === next.page && shown.design === next.design) {
    shown.values = next.values;
    put(shown.player, next.values);
    paint(shown.player, shown.canvas);
    return pictures(shown);
  }
  const answer = await fetch('design/' + next.design);
  if (!answer.ok) throw new Error('The design could not be fetched');
  const bytes = await answer.arrayBuffer();
  if (mine !== generation) return;
  // On a canvas of its own, shown once it has its values: the page before stays up until then.
  const canvas = document.createElement('canvas'), dpr = window.devicePixelRatio || 1;
  canvas.style.visibility = 'hidden';
  $('cards').append(canvas);
  canvas.width = Math.round($('cards').clientWidth * dpr);
  canvas.height = Math.round($('cards').clientHeight * dpr);
  const player = new RC.RcdPlayer(canvas);
  try {
    player.setDensity(dpr);
    player.setTheme(scheme());
    player.setBitmaps({});  // pictures come from here: until one has, it draws nothing
    let doc = null, failed = null;
    // Called before the first frame, so that one has this home's values.
    player.setOnLoad((loaded) => { doc = loaded; put(player, next.values); });
    await player.loadFromArrayBuffer(bytes).catch((error) => { failed = error; });
    if (!doc) throw failed;
    if (mine !== generation) { player.destroy(); canvas.remove(); return; }
    paint(player, canvas, failed !== null);
    doc.addActionCallback({ onAction: (name, value) => { if (name === 'ha') tap(String(value ?? '')); } });
  } catch (error) { player.destroy(); canvas.remove(); throw error; }
  clear();
  canvas.style.visibility = '';
  shown = { ...next, player, canvas, images: {}, had: {}, at: 0 };
  pictures(shown);
}

function clear() {
  if (!shown) return;
  shown.player.destroy();
  shown.canvas.remove();
  for (const image of Object.values(shown.images)) image.close?.();
  shown = null;
}

/** Fetches the pictures whose address changed, and all of them once a minute: a camera's still changes behind one. */
async function pictures(card) {
  const again = Date.now() - card.at > 60000;
  if (again) card.at = Date.now();
  await Promise.all(Object.entries(card.values).map(async ([name, url]) => {
    if (!name.endsWith('.picture_url') || !url || (!again && card.had[name] === url)) return;
    card.had[name] = url;
    const slot = name.slice(0, -'.picture_url'.length);
    const query = new URLSearchParams({ dashboard: place.dashboard, page: card.page, slot, w: Math.min(2048, card.canvas.width) });
    try {
      const answer = await fetch('picture?' + query);
      if (!answer.ok) return;
      const image = await createImageBitmap(await answer.blob());
      if (card !== shown) return image.close();
      const key = `rc-slot://${slot}/entity_picture`, old = card.images[key];
      card.images = { ...card.images, [key]: image };
      card.player.setBitmaps(card.images);
      old?.close();
    } catch { card.had[name] = null; }
  }));
}
setInterval(() => { if (shown && !document.hidden) pictures(shown); }, 15000);

let sayTimer = 0, standing = false;  // whether what it says stays until the next state
function say(text, ms = 4000) {
  standing = !!text && !ms;
  clearTimeout(sayTimer);
  $('said').textContent = text || '';
  if (text && ms) sayTimer = setTimeout(() => say(''), ms);
}

function buttons() {
  const pages = state?.pages ?? 0, away = trail.length > 0;
  document.body.classList.toggle('one', only !== null && !away);
  $('back').hidden = !away;
  $('up').disabled = place.page <= 0;
  $('down').disabled = place.page >= pages - 1;
}

function go(next) {
  place = next;
  state = null;
  generation++;
  $('question').hidden = true;
  say('');
  buttons();
  follow(generation);
}
function back() {
  if (trail.length) go(trail.pop());
}
function turn(by) {
  if (only !== null && !trail.length) return;
  const page = place.page + by;
  if (page >= 0 && page < (state?.pages ?? 0)) go({ ...place, page });
}

/** Keeps the page at [place] up to date until another is opened. */
async function follow(mine) {
  let since = 0, retry = 1000;
  while (mine === generation) {
    try {
      const query = new URLSearchParams({
        ...place, since, w: $('cards').clientWidth, h: $('cards').clientHeight, light: asked.get('light') === '1' ? 1 : 0 });
      const answer = await fetch('state?' + query);
      const next = await answer.json();
      if (mine !== generation) return;
      if (!answer.ok) throw new Error(next.problem);
      // A server that started again counts from the beginning.
      const news = next.seq !== since;
      since = next.seq;
      retry = 1000;
      if (!news) continue;
      state = next;
      if (next.pages && next.index < place.page) place = { ...place, page: next.index };
      buttons();
      if (next.design) await draw(next, mine);
      else if (next.ready) clear();
      if (mine !== generation) return;
      if (next.problem) say(next.problem, 0);
      else if (next.error) say(next.error, 0);
      else if (next.ready && !next.design) say('Nothing to show here just now', 0);
      else if (standing) say('');
    } catch (error) {
      if (mine !== generation) return;
      if (state?.design && shown?.page !== state.page) clear();  // not one page's cards under another's problem
      say(error instanceof TypeError ? "Can't reach the computer" : error.message, 0);
      since = 0;
      await new Promise((done) => setTimeout(done, retry));
      retry = Math.min(30000, retry * 2);
    }
  }
}

async function tap(action, ask = true, at = shown?.page) {
  if (Date.now() - moved < 400 || !at) return;
  const from = place;
  let answer;
  try {
    answer = await (await fetch('tap', { method: 'POST', body: JSON.stringify({ dashboard: from.dashboard, page: at, action, ask }) })).json();
  } catch { return say("Can't reach the computer"); }
  if (from !== place) return;
  if (answer.problem) return say(answer.problem);
  const does = answer.action || {};
  if (answer.ran) return;
  if (does.confirmation && ask) {
    $('text').textContent = does.confirmation.text || 'Are you sure?';
    $('question').hidden = false;
    $('no').onclick = () => { $('question').hidden = true; };
    $('yes').onclick = () => { $('question').hidden = true; tap(action, false, at); };
  } else if (does.kind === 'Navigate') {
    const [dashboard, view] = String(does.path || '').split(/[?#]/)[0].split('/').filter(Boolean);
    if (view === 'back' && trail.length) return back();
    open_({ dashboard: dashboard || from.dashboard, view: view || '0', page: 0 });
  } else if (does.kind === 'MoreInfo' && does.dashboard) open_({ dashboard: does.dashboard, view: '0', page: 0 });
  else if (does.kind === 'Url') say("This panel can't open web pages");
}
function open_(next) {
  trail.push(place);
  if (trail.length > 20) trail.splice(1, 1);
  go(next);
}

$('back').onclick = back;
$('up').onclick = () => turn(-1);
$('down').onclick = () => turn(1);

// A swipe up or down turns the page. The card under it must not take it for a tap.
let down = null;
addEventListener('pointerdown', (e) => { touched = Date.now(); down = e.isPrimary ? { x: e.clientX, y: e.clientY } : null; }, true);
addEventListener('pointermove', (e) => {
  if (!down || Math.abs(e.clientY - down.y) < 24 || Math.abs(e.clientY - down.y) < 1.5 * Math.abs(e.clientX - down.x)) return;
  down.swipe = true;
  moved = Date.now();
}, true);
addEventListener('pointerup', (e) => {
  if (down?.swipe && Math.abs(e.clientY - down.y) >= 48 && $('question').hidden) { moved = Date.now(); turn(e.clientY < down.y ? 1 : -1); }
  down = null;
}, true);
addEventListener('pointercancel', () => { down = null; }, true);
let wheeled = 0;
addEventListener('wheel', (e) => { if (Date.now() - wheeled > 300 && e.deltaY) { wheeled = Date.now(); turn(Math.sign(e.deltaY)); } }, { passive: true });

setInterval(() => { if (trail.length && Date.now() - touched > AWAY_MS) { const first = trail[0]; trail = []; go(first); } }, 5000);
let sized = 0;
addEventListener('resize', () => { clearTimeout(sized); sized = setTimeout(() => go(place), 250); });
document.documentElement.style.colorScheme = scheme();
go(start);
"""


def saved_key():
    """This computer's key, made once, so the address stays the same."""
    if given := os.environ.get("TERRAZZO_PANEL_KEY"):
        if not re.fullmatch(r"[0-9A-Za-z_-]{16,}", given):
            raise ClientError("TERRAZZO_PANEL_KEY must be 16 or more letters, digits, - or _")
        return given
    folder = pathlib.Path(os.environ.get("XDG_CONFIG_HOME") or pathlib.Path.home() / ".config") / "terrazzo"
    path = folder / "panel-key"
    if path.exists() and (key := path.read_text().strip()):
        return key
    folder.mkdir(parents=True, exist_ok=True)
    key = secrets.token_urlsafe(18)
    with open(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as file:
        file.write(key)
    return key


def own_address():
    """This computer's address on its network. Nothing is sent: UDP only picks the way out."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as out:
        try:
            out.connect(("192.0.2.1", 9))
            return out.getsockname()[0]
        except OSError:
            return "127.0.0.1"


def fetch_player(file):
    if file:
        return pathlib.Path(file).read_bytes()
    try:
        with urllib.request.urlopen(PLAYER, timeout=30) as answer:
            return answer.read()
    except OSError as error:
        raise ClientError(f"Can't fetch the player from {PLAYER}: {problem(error)}") from error


def arguments(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("dashboard", nargs="?", help="its path in Home Assistant (default: Terrazzo's own choice)")
    parser.add_argument("--view", type=int, default=1, help="which view, from 1")
    parser.add_argument("--port", type=int, default=PORT)
    parser.add_argument("--listen", default="0.0.0.0", help="the address to listen on (default: every one)")
    parser.add_argument("--read-only", action="store_true", help="taps do nothing")
    parser.add_argument("--player", metavar="FILE", help="the RemoteCompose web player, instead of fetching it")
    parser.add_argument("--list", action="store_true", help="list the dashboards")
    args = parser.parse_args(argv)
    if args.view < 1:
        parser.error("--view counts from 1")
    return args


def main():
    args = arguments()
    try:
        home = terrazzo.Home()
        dashboards = home.dashboards()
        if args.list:
            for item in dashboards:
                print(f"{clean(item['url_path'])}\t{clean(item.get('title') or '')}")
            return
        chosen = next((d["url_path"] for d in dashboards if d.get("default")), "lovelace")
        panel = Panel(home, args.dashboard or chosen, args.view - 1, read_only=args.read_only)
        panel.view_index(panel.dashboard, str(panel.view))
        key = saved_key()
        server = http.server.ThreadingHTTPServer((args.listen, args.port), handler(panel, key, fetch_player(args.player)))
        server.daemon_threads = True
        host = own_address() if args.listen in ("0.0.0.0", "") else args.listen
        print(f"http://{host}:{server.server_port}/{key}/", flush=True)
        print("Anyone with this address can see and tap this dashboard as your token's user. Ctrl+C stops it.",
              file=sys.stderr)
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    except (ClientError, OSError, ValueError) as error:
        sys.exit("panel: " + problem(error))


if __name__ == "__main__":
    main()
