"""panel.py against a stand-in for the panel: `python3 -m unittest panel_test`."""
import contextlib
import hashlib
import io
import json
import struct
import threading
import time
import unittest
import unittest.mock
import zlib
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlsplit

import panel

KEY = "k" * 32


class Fake(BaseHTTPRequestHandler):
    """Two slots, a trial, safe mode and three screens."""

    def log_message(self, *_):
        pass

    def answer(self, status, body, kind="application/json"):
        body = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def handle_one(self):
        home, url = self.server, urlsplit(self.path)
        query = {name: values[0] for name, values in parse_qs(url.query).items()}
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if self.headers.get("X-Panel-Key") != KEY:
            return self.answer(401, b"")
        match url.path:
            case "/status":
                home.uptime += 1000
                self.answer(200, home.status())
                home.on_trial = False
            case "/snapshot.bmp":
                home.snapshots += 1
                self.answer(200, home.picture, "image/bmp")
            case "/page":
                home.screen = (home.screen + int(query["by"])) % 3
                home.leaked += home.leak
                home.uptime = -1000 if home.crashes_at == home.screen else home.uptime
                self.answer(200, {"ok": True, "message": "done"})
            case "/restart":
                home.mode = "safe" if "safe" in query else "normal"
                self.answer(200, {"ok": True, "message": "restarting"})
            case "/update":
                rehearse = "rehearse" in query
                if hashlib.sha256(body).hexdigest() != query["sha256"]:
                    self.answer(409, {"ok": False, "message": "it doesn't have that hash"})
                elif not rehearse and home.mode != "safe":
                    self.answer(409, {"ok": False, "message": "restart the panel with safe=1 first"})
                else:
                    home.done.append("rehearse" if rehearse else "update")
                    if not rehearse:
                        home.mode, home.on_trial = "normal", not home.is_bad
                        home.slot = home.slot if home.is_bad else 1 - home.slot
                    self.answer(200, {"ok": True, "message": "ok"})

    do_GET = do_POST = handle_one


class Home(HTTPServer):
    def __init__(self):
        super().__init__(("127.0.0.1", 0), Fake)
        self.mode, self.slot, self.on_trial, self.is_bad = "normal", 0, False, False
        self.screen = self.uptime = self.leak = self.leaked = self.snapshots = 0
        self.crashes_at, self.torn, self.done = None, 0, []
        pixels = struct.pack("<4H", 0xF800, 0x07E0, 0x001F, 0xFFFF)
        self.picture = (b"BM" + struct.pack("<IHHI", 74, 0, 0, 66)
                        + struct.pack("<IiiHHIIiiII", 40, 2, -2, 1, 16, 3, 8, 0, 0, 0, 0)
                        + struct.pack("<3I", 0xF800, 0x07E0, 0x001F) + pixels)

    def status(self):
        free = 100_000 - self.leaked
        return {
            "mode": self.mode, "slot": self.slot, "on_trial": self.on_trial, "version": "v",
            "uptime_ms": self.uptime, "last_stop": "boom", "last_steps": ["drawing"], "errors": [],
            "line": "", "dashboard": "d", "screen": f"s{self.screen}", "signal": -50, "links_lost": 0,
            "slowest_draw_ms": 40, "is_snapshot_torn": self.snapshots <= self.torn,
            "memory": dict.fromkeys(("internal", "internal_largest", "psram", "psram_largest"), free),
        }


def quick(host, port, timeout):
    """A connection that waits a fifth of a second at most."""
    return HTTPConnection(host, port, timeout=0.2)


class PanelTest(unittest.TestCase):
    def setUp(self):
        self.home = Home()
        threading.Thread(target=self.home.serve_forever, args=(0.01,), daemon=True).start()
        self.addCleanup(self.home.server_close)
        self.addCleanup(self.home.shutdown)
        self.panel = panel.Panel(f"127.0.0.1:{self.home.server_port}", KEY, pause=0.01)
        self.said = io.StringIO()
        quiet = contextlib.redirect_stdout(self.said)
        quiet.__enter__()
        self.addCleanup(quiet.__exit__, None, None, None)

    def test_an_update_goes_through_safe_mode_and_is_confirmed(self):
        self.panel.update(b"image")
        self.assertEqual(self.home.done, ["rehearse", "update"])
        self.assertEqual((self.home.slot, self.home.mode, self.home.on_trial), (1, "normal", False))

    def test_a_slow_update_outlasts_the_timeout_and_tells_how_far_it_is(self):
        image, told = bytes(150_000), io.StringIO()
        pieces = panel.progress

        def slow(*arguments):
            for piece in pieces(*arguments):
                time.sleep(0.01)
                yield piece

        # 37 pieces take longer than one may.
        with contextlib.redirect_stderr(told), unittest.mock.patch("panel.progress", slow), \
                unittest.mock.patch("panel.http.client.HTTPConnection", wraps=quick):
            self.panel.send(image, rehearse=True)
        self.assertEqual(self.home.done, ["rehearse"])
        self.assertIn("100% of 150 KB", told.getvalue())

    def test_a_build_that_went_back_is_a_failure(self):
        self.home.is_bad = True
        with self.assertRaisesRegex(panel.Failure, "went back.*boom"):
            self.panel.update(b"image")

    def test_the_wrong_key_is_said(self):
        self.panel.key = "x"
        with self.assertRaisesRegex(panel.Failure, "401"):
            self.panel.status()

    def test_a_torn_snapshot_is_taken_again(self):
        self.home.torn = 2
        picture, is_whole = self.panel.snapshot()
        self.assertTrue(is_whole)
        self.assertEqual(self.home.snapshots, 3)
        data = zlib.decompress(picture[picture.index(b"IDAT") + 4:-16])
        self.assertEqual(data, b"\0\xff\0\0\0\xff\0" + b"\0\0\0\xff\xff\xff\xff")

    def test_a_soak_tells_of_leaks_and_restarts(self):
        self.assertEqual(panel.soak(self.panel, 0.005, pause=0.001), [])
        self.assertIn("screens: 3", self.said.getvalue())
        self.assertIn("internal: least 100000, change +0", self.said.getvalue())
        self.home.leak = 10
        panel.soak(self.panel, 0.005, pause=0.001)
        self.assertRegex(self.said.getvalue(), r"internal: least \d+, change -\d+")
        self.home.crashes_at = 1
        problems = panel.soak(self.panel, 0.005, pause=0.001)
        self.assertRegex(problems[0], "restarts")
        self.assertIn("restarted: boom", self.said.getvalue())


if __name__ == "__main__":
    unittest.main()
