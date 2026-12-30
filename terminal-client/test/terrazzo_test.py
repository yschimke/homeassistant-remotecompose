"""The terminal client against a stand-in Home Assistant and a stand-in rcli, in a real terminal (a pty)."""
import fcntl
import http.server
import json
import os
import pathlib
import pty
import re
import select
import struct
import subprocess
import sys
import termios
import threading
import time
import unittest
import urllib.error
import urllib.parse
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
CLIENT = HERE.parent / "terrazzo.py"
sys.path.insert(0, str(HERE.parent))
import terrazzo  # noqa: E402

os.environ["RCLI"] = str(HERE / "fake_rcli.py")
WALL = terrazzo.API
BAR = re.compile(r"\x1b\[24;1H\x1b\[0;7m([^\x1b]*)")


class FakeHome:
    """Two pages; toggling the light changes page one's values, after the card's own question."""

    def __init__(self):
        self.taps, self.state, self.seq = [], "Off", 1
        self.next = None  # what the next poll answers instead: its screens and cards
        self.changed = threading.Condition()
        home = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def answer(self, body, status=200, headers=()):
                data = body if isinstance(body, bytes) else json.dumps(body).encode()
                self.send_response(status)
                self.send_header("Content-Length", str(len(data)))
                for header in headers:
                    self.send_header(*header)
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                url = urllib.parse.urlparse(self.path)
                query = dict(urllib.parse.parse_qsl(url.query))
                path = url.path.removeprefix(WALL)
                if path == "/away":
                    return self.answer({}, 302, [("Location", "/stolen")])
                if self.headers.get("Authorization") != "Bearer secret":
                    return self.answer({"message": "no"}, 401)
                if path == "/dashboards":
                    return self.answer({"dashboards": [{"url_path": "wall", "title": "Wall\x1b[2J", "default": True},
                                                       {"url_path": "shed", "title": "Shed"},
                                                       {"url_path": "empty", "title": "Empty"}]})
                if path == "/dashboards/wall":
                    views = [{"title": "Home", "path": "home"}, {"title": "Attic", "path": "attic"}]
                    return self.answer({"title": "Wall", "etag": "e", "views": views})
                if path == "/dashboards/shed":
                    return self.answer({"title": "Shed", "etag": "e", "views": [{"title": "Bench"}]})
                if path == "/dashboards/empty":
                    return self.answer({"title": "Empty", "etag": "e", "views": []})
                if path.startswith("/blobs/"):
                    return self.answer(path.removeprefix("/blobs/").encode())
                if path == "/values/shed":
                    if "since" in query:
                        time.sleep(int(query["wait"]))
                        return self.answer({"cursor": "1", "etag": "e", "cards": {}})
                    return self.answer({"cursor": "1", "etag": "e", "screens": ["v0.p0-0"],
                                        "cards": {"v0.p0-0": home.design("Tools")}})
                if path == "/values/wall":
                    return self.answer(home.values(query))
                return self.answer({"message": "No such page"}, 404)

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                home.taps.append((self.path.removeprefix(WALL), body))
                action = {"kind": "Toggle", "entity_id": "light.kitchen"}
                if body.get("ask"):
                    return self.answer({"ran": None, "action": {**action, "confirmation": {"text": "Really?"}}})
                self.answer({"ran": "homeassistant.toggle", "action": action})
                home.change("On")

            def log_message(self, *_):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.server.daemon_threads = True
        self.url = f"http://127.0.0.1:{self.server.server_port}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def change(self, state):
        with self.changed:
            self.state, self.seq = state, self.seq + 1
            self.changed.notify_all()

    def repack(self, screens, cards):
        with self.changed:
            self.next, self.seq = {"screens": screens, "cards": cards}, self.seq + 1
            self.changed.notify_all()

    def design(self, name):
        return {"design": name, "rc": f"{WALL}/blobs/{name}", "values": {}}

    def values(self, query):
        since = int(query["since"] or 0) if "since" in query else 0
        if since:
            with self.changed:
                self.changed.wait_for(lambda: self.seq > since, int(query["wait"]))
            if self.next and self.seq > since:
                answer, self.next = self.next, None
                return {"cursor": str(self.seq), "etag": "e", **answer}
        view = query["screens"]
        first, second = f"v{view}.p0-1", f"v{view}.p2-3"
        if since:
            cards = {first: {"values": {"light.s0.state": self.state}}} if self.seq > since else {}
        else:
            cards = {
                first: {"design": f"Kitchen{view}", "rc": f"{WALL}/blobs/Kitchen{view}",
                        "values": {"light.s0.state": self.state, "light.s0.name": "Kitchen", "light.s0.is_on": False}},
                second: {"design": "Garden", "rc": f"{WALL}/blobs/Garden", "values": {"HA:sun": 3.5}},
            }
        return {"cursor": str(self.seq), "etag": "e", "screens": [first, second], "cards": cards}

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class Terminal:
    """The client in a pty of its own."""

    def __init__(self, home, *args):
        self.pid, self.fd = pty.fork()
        if self.pid == 0:
            os.environ.update(HA_URL=home.url, HA_TOKEN="secret", TERM="xterm-256color")
            os.execv(sys.executable, [sys.executable, str(CLIENT), *args])
        self.before = termios.tcgetattr(self.fd)
        self.size(24, 80)
        self.seen = ""

    def size(self, rows, cols):
        fcntl.ioctl(self.fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))

    def press(self, keys):
        self.seen = ""
        os.write(self.fd, keys)

    def until(self, text, seconds=15):
        deadline = time.monotonic() + seconds
        while text not in self.seen:
            if time.monotonic() > deadline or not select.select([self.fd], [], [], max(0, deadline - time.monotonic()))[0]:
                raise AssertionError(f"never saw {text!r} in {self.seen!r}")
            self.seen += os.read(self.fd, 65536).decode()
        return self.seen

    def close(self):
        try:
            os.kill(self.pid, 9)
            os.waitpid(self.pid, 0)
        except (ProcessLookupError, ChildProcessError):
            pass
        os.close(self.fd)


class LiveTest(unittest.TestCase):
    def setUp(self):
        self.home = FakeHome()
        self.addCleanup(self.home.close)

    def open(self, *args):
        terminal = Terminal(self.home, *args)
        self.addCleanup(terminal.close)
        terminal.until("Kitchen0 [light.s0.is_on=0 light.s0.name=Kitchen light.s0.state=Off]")
        terminal.until("page 1/2")
        return terminal

    def test_a_change_at_home_is_drawn(self):
        terminal = self.open()
        self.home.change("On")
        terminal.until("light.s0.name=Kitchen light.s0.state=On]")

    def test_a_number_that_goes_away_isnt_left_up(self):
        terminal = self.open()
        self.home.repack(["v0.p0-1", "v0.p2-3"], {"v0.p0-1": {"values": {"light.s0.is_on": None}}})
        terminal.until("Kitchen0 [light.s0.name=Kitchen light.s0.state=Off]")

    def test_a_clock_keeps_going(self):
        terminal = self.open()
        self.home.repack(["v0.p0-1"], {"v0.p0-1": self.home.design("Clock")})
        terminal.until("Clock [ tick 3]")
        self.home.repack(["v0.p0-1"], {"v0.p0-1": {"hidden": True}})
        terminal.until("Nothing to show here just now")
        terminal.press(b"\x1b[<0;5;1M\x1b[<0;5;1m")
        while select.select([terminal.fd], [], [], 1.5)[0]:
            terminal.seen += os.read(terminal.fd, 65536).decode()
        self.assertNotIn("Clock", terminal.seen)
        self.assertNotIn("y/n", terminal.seen)

    def test_a_page_has_none_of_the_last_ones_values(self):
        terminal = self.open()
        terminal.press(b"n")
        terminal.until("Garden [HA:sun=3.5]")
        self.home.change("On")  # while it's off screen
        time.sleep(0.5)
        terminal.press(b"p")
        terminal.until("Kitchen0 [light.s0.is_on=0 light.s0.name=Kitchen light.s0.state=On]")

    def test_a_tap_asks_then_puts_the_cards_question_then_runs(self):
        terminal = self.open()
        terminal.press(b"\x1b[<0;5;1M\x1b[<0;5;1m")
        terminal.until("Toggle Kitchen?  y/n")
        self.assertEqual([], self.home.taps)
        terminal.press(b"y")
        terminal.until("Really?  y/n")
        terminal.press(b"y")
        terminal.until("Done: homeassistant.toggle")
        terminal.until("light.s0.state=On]")
        self.assertEqual(["/actions/wall/v0.p0-1"] * 2, [path for path, _ in self.home.taps])
        self.assertEqual([True, None], [body.get("ask") for _, body in self.home.taps])
        self.assertEqual("light.s0", json.loads(self.home.taps[1][1]["action"])["entityId"])

    def test_any_other_key_is_a_no(self):
        terminal = self.open()
        terminal.press(b"\x1b[<0;5;1M\x1b[<0;5;1m")
        terminal.until("Toggle Kitchen?")
        terminal.press(b"n")
        terminal.until("page 1/2")
        self.assertEqual([], self.home.taps)

    def test_no_ask_still_puts_the_cards_question(self):
        terminal = self.open("--no-ask")
        terminal.press(b"\x1b[<0;5;1M\x1b[<0;5;1m")
        terminal.until("Really?  y/n")
        self.assertEqual([True], [body.get("ask") for _, body in self.home.taps])

    def test_a_page_that_is_hidden_or_repacked_is_replaced(self):
        terminal = self.open()
        self.home.repack(["v0.p0-1", "v0.p2-3"], {"v0.p0-1": {"hidden": True}})
        terminal.until("\x1b[2J Nothing to show here just now")
        terminal.seen = ""
        self.home.repack(["v0.p0-5"], {"v0.p0-5": self.home.design("Porch")})
        terminal.until("Porch []")
        terminal.until("page 1/1")

    def test_a_view_can_lose_all_its_pages(self):
        terminal = self.open()
        self.home.repack([], {})
        terminal.until("\x1b[2J Nothing to show here just now")
        terminal.until("no pages")
        terminal.press(b"n\x1b[<0;5;1M\x1b[<0;5;1m")
        while select.select([terminal.fd], [], [], 1)[0]:
            terminal.seen += os.read(terminal.fd, 65536).decode()
        self.assertNotIn("Garden", terminal.seen)
        self.assertNotIn("y/n", terminal.seen)
        self.home.repack(["v0.p0-5"], {"v0.p0-5": self.home.design("Porch")})
        terminal.until("Porch []")

    def click(self, terminal, text):
        """A click on [text] in the bar, on the last of 24 rows."""
        col = terrazzo.clean(BAR.findall(terminal.seen)[-1]).index(text) + 2
        terminal.press(f"\x1b[<0;{col};24M\x1b[<0;{col};24m".encode())

    def test_the_buttons_change_page_without_tapping_the_card(self):
        terminal = self.open()
        self.click(terminal, "[▼]")
        terminal.until("Garden [HA:sun=3.5]")
        terminal.until("page 2/2")
        self.click(terminal, "[▲]")
        terminal.until("Kitchen0 [")
        terminal.until("page 1/2")
        while select.select([terminal.fd], [], [], 1)[0]:
            terminal.seen += os.read(terminal.fd, 65536).decode()
        self.assertNotIn("y/n", terminal.seen)

    def test_the_list_opens_views_and_dashboards(self):
        terminal = self.open()
        self.click(terminal, "[≡]")
        terminal.until("Esc back")
        self.assertIn("\x1b[2;1H\x1b[7m    Home ", terminal.seen)
        self.assertIn("\x1b[4;1H\x1b[0m Shed ", terminal.seen)
        self.home.change("On")  # doesn't draw over the list
        terminal.press(b"\x1b[<0;3;3M\x1b[<0;3;3m")
        self.assertNotIn("Kitchen0", terminal.until("Kitchen1 ["))
        terminal.until("Wall > Attic  page 1/2")
        self.click(terminal, "[≡]")
        terminal.until("Esc back")
        terminal.press(b"n\r")
        terminal.until("Tools []")
        terminal.until("Shed > Bench  page 1/1")

    def test_the_list_can_be_left(self):
        terminal = self.open()
        for leave in (b"\x1b", b"d"):
            terminal.press(b"d")
            terminal.until("Esc back")
            terminal.press(leave)
            terminal.until("Kitchen0 [")
            terminal.until("page 1/2")

    def test_a_dashboard_without_views_isnt_opened(self):
        terminal = self.open()
        terminal.press(b"d")
        terminal.until("Esc back")
        terminal.press(b"nnnn\r")
        terminal.until("No view 0")
        terminal.press(b"d")
        terminal.until("Kitchen0 [")

    def test_changing_view_and_size(self):
        terminal = self.open()
        terminal.press(b"2")
        terminal.until("Kitchen1 [")
        terminal.until("Wall > Attic  page 1/2")
        terminal.size(30, 60)
        terminal.until("\x1b[30;1H")

    def test_quitting_puts_the_terminal_back(self):
        terminal = self.open()
        terminal.press(b"q")
        seen = terminal.until("\x1b[?1049l")
        for mode in ("\x1b[?1000l", "\x1b[?1002l", "\x1b[?1006l", "\x1b[?25h"):
            self.assertIn(mode, seen)
        self.assertEqual(0, os.waitpid(self.pid(terminal), 0)[1])
        self.assertEqual(terminal.before[3], termios.tcgetattr(terminal.fd)[3])

    @staticmethod
    def pid(terminal):
        return terminal.pid


class WithoutAKeyboardTest(unittest.TestCase):
    def setUp(self):
        self.home = FakeHome()
        self.addCleanup(self.home.close)
        self.env = {**os.environ, "HA_URL": self.home.url, "HA_TOKEN": "secret"}

    def run_client(self, *args, **env):
        return subprocess.run([sys.executable, str(CLIENT), *args], env={**self.env, **env}, capture_output=True,
                              text=True, timeout=30, stdin=subprocess.DEVNULL)

    def test_a_pipe_gets_every_page_once(self):
        printed = self.run_client().stdout
        self.assertIn("Kitchen0 [", printed)
        self.assertIn("Garden [HA:sun=3.5]", printed)

    def test_the_list_carries_no_escapes(self):
        self.assertEqual("wall\tWall [2J\nshed\tShed\nempty\tEmpty\n", self.run_client("--list").stdout)

    def test_problems_are_sentences(self):
        for name, args, env, expected in (
            ("token", [], {"HA_TOKEN": "wrong"}, "terrazzo: Home Assistant refused the token (HA_TOKEN)\n"),
            ("rcli", [], {"RCLI": "/nowhere"}, "terrazzo: Can't run /nowhere: No such file or directory\n"),
            ("dashboard", ["garage"], {}, "terrazzo: No such page\n"),
        ):
            with self.subTest(name):
                self.assertEqual(expected, self.run_client(*args, **env).stderr)

    def test_curl(self):
        with http.server.HTTPServer(("127.0.0.1", 0), http.server.BaseHTTPRequestHandler) as free:
            port = free.server_port
        process = subprocess.Popen([sys.executable, str(CLIENT), "--serve", str(port)], env=self.env,
                                   stderr=subprocess.PIPE, text=True)
        self.addCleanup(process.stderr.close)
        self.addCleanup(process.wait)
        self.addCleanup(process.kill)
        process.stderr.readline()
        time.sleep(0.3)
        with urllib.request.urlopen(f"http://localhost:{port}/?cols=80") as answer:
            self.assertIn("Garden [HA:sun=3.5]", answer.read().decode())
        with urllib.request.urlopen(f"http://localhost:{port}/?watch=1") as answer:
            seen = b""
            while b"state=Off]" not in seen:
                seen += answer.read1()
            self.home.change("On")
            while b"state=On]" not in seen:
                seen += answer.read1()
            self.home.repack(["v0.p0-1", "v0.p2-3"], {"v0.p0-1": {"hidden": True}})
            while b"\x1b[2J\x1b[HNothing to show here just now" not in seen:
                seen += answer.read1()
            self.home.repack(["v0.p0-5"], {"v0.p0-5": self.home.design("Porch")})
            while b"Porch []" not in seen:
                seen += answer.read1()
            self.home.repack([], {})
            while seen.count(b"Nothing to show here just now") < 2:
                seen += answer.read1()
            self.home.repack(["v0.p0-5"], {"v0.p0-5": self.home.design("Clock")})
            while b"Clock [ tick 3]" not in seen:
                seen += answer.read1()
        elsewhere = urllib.request.Request(f"http://localhost:{port}/", headers={"Host": "evil.example"})
        with self.assertRaises(urllib.error.HTTPError) as refused:
            urllib.request.urlopen(elsewhere)
        self.assertEqual(403, refused.exception.code)
        refused.exception.close()

    def test_the_token_goes_nowhere_else(self):
        home = terrazzo.Home(self.home.url, "secret")
        with self.assertRaises(urllib.error.HTTPError) as redirected:
            home.get("/away")
        self.assertEqual(302, redirected.exception.code)
        redirected.exception.close()


class KeysTest(unittest.TestCase):
    def test_keys(self):
        for data, expected, rest in (
            (b"n\x1b[C\x1bOC", [("key", "next")] * 3, b""),
            (b"\x1b[<64;1;1M\x1b[<65;1;1M", [("key", "previous"), ("key", "next")], b""),
            (b"\x1b[<0;3;4M\x1b[<32;5;4M\x1b[<0;5;4m",
             [("mouse", "down", 2, 3), ("mouse", "move", 4, 3), ("mouse", "up", 4, 3)], b""),
            (b"q\x1b[<0;3", [("key", "quit")], b"\x1b[<0;3"),
            (b"d\r", [("key", "menu"), ("key", "enter")], b""),
            (b"\x1b[", [], b"\x1b["),
            (b"\x1b[<2;1;1M", [], b""),
        ):
            with self.subTest(data):
                self.assertEqual((expected, rest), terrazzo.read_keys(data))


if __name__ == "__main__":
    unittest.main()
