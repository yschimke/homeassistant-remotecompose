"""panel.py against a stand-in for the panel: `python3 -m unittest panel_test`."""
import contextlib
import hashlib
import io
import json
import struct
import tempfile
import threading
import time
import unittest
import unittest.mock
import zlib
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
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
            case "/log" if not home.is_old:
                self.answer(200, f"=== last run, build test\n=== this run, build test\n{home.log}".encode())
            case "/bench":
                line = f"{home.uptime}.0 bench: "
                home.log += f"{line}begin s{home.screen}, times in ms\n{line}all of it: n 9\n{line}end\n"
                self.answer(200, {"ok": True, "message": "done"})
            case "/snapshot.bmp":
                self.answer(200, home.picture, "image/bmp")
            case "/snapshot.runs" if not home.is_old:
                self.answer(200, b"RUNS" + struct.pack("<3H", 2, 2, 4) + home.picture[66:])
            case "/page":
                home.screen = (home.screen + int(query["by"])) % 3
                home.leaked += home.leak
                home.pages += 1
                home.uptime = -1000 if home.crashes_at == home.screen else home.uptime
                self.answer(200, {"ok": True, "message": "done"})
            case "/restart":
                home.mode = "safe" if "safe" in query else "normal"
                self.answer(200, {"ok": True, "message": "restarting"})
            case "/update":
                rehearse = "rehearse" in query
                home.packed.append("unpacked" in query)
                if "unpacked" in query:
                    if home.short_of_memory:
                        return self.answer(409, {"ok": False, "message": "too little memory"})
                    body = zlib.decompress(body)
                    assert len(body) == int(query["unpacked"])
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
            case _:
                self.answer(404, b"")

    do_GET = do_POST = handle_one


class Home(HTTPServer):
    def __init__(self):
        super().__init__(("127.0.0.1", 0), Fake)
        self.mode, self.slot, self.on_trial, self.is_bad = "normal", 0, False, False
        self.screen = self.uptime = self.leak = self.leaked = self.pages = 0
        self.crashes_at, self.done, self.packed = None, [], []
        self.log = ""
        self.is_old = self.short_of_memory = False
        pixels = struct.pack("<4H", 0xF800, 0x07E0, 0x001F, 0xFFFF)
        self.picture = (b"BM" + struct.pack("<IHHI", 74, 0, 0, 66)
                        + struct.pack("<IiiHHIIiiII", 40, 2, -2, 1, 16, 3, 8, 0, 0, 0, 0)
                        + struct.pack("<3I", 0xF800, 0x07E0, 0x001F) + pixels)

    def status(self):
        free = 100_000 - self.leaked
        return {
            "mode": self.mode, "slot": self.slot, "on_trial": self.on_trial, "version": "v",
            "uptime_ms": self.uptime, "last_stop": "boom", "last_steps": ["drawing"], "errors": [],
            "line": "", "dashboard": "d", "screen": f"s{self.screen}", "position": [self.screen, 3], "signal": -50, "links_lost": 0,
            "slowest_draw_ms": 40, "last_draw_ms": 30, "frames": self.pages, **({} if self.is_old else {"takes_packed": True}),
            "memory": dict.fromkeys(("internal", "internal_largest", "psram", "psram_largest"), free),
            "drawing_stack": {"size": 65536, "most_used": 20000},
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
        self.home.is_old = True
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

    def test_a_snapshot_is_the_same_from_either_file(self):
        data = b"\0\xff\0\0\0\xff\0" + b"\0\0\0\xff\xff\xff\xff"
        for is_old in (False, True):
            self.home.is_old = is_old
            picture = self.panel.snapshot()
            self.assertEqual(zlib.decompress(picture[picture.index(b"IDAT") + 4:-16]), data)

    def test_a_frame_is_unpacked(self):
        runs = b"RUNS" + struct.pack("<7H", 3, 2, 0x8004, 9, 2, 5, 6)
        self.assertEqual(panel.unpack(runs), (3, 2, [9, 9, 9, 9, 5, 6]))
        with self.assertRaisesRegex(panel.Failure, "size"):
            panel.unpack(runs[:-4])

    def test_an_update_is_packed_if_the_panel_can_unpack_it(self):
        image = bytes(200_000)
        for is_old, short_of_memory, packed in ((False, False, [True]), (True, False, [False]),
                                                (False, True, [True, False])):
            self.home.is_old, self.home.short_of_memory = is_old, short_of_memory
            self.home.packed = []
            self.panel.send(image, rehearse=True)
            self.assertEqual(self.home.packed, packed)

    def test_a_connection_that_is_refused_is_tried_again(self):
        connect, refused = HTTPConnection.connect, [True, True, False]

        def busy(connection):
            if refused.pop(0):
                raise ConnectionRefusedError
            connect(connection)

        with unittest.mock.patch.object(HTTPConnection, "connect", busy):
            self.assertEqual(self.panel.status()["mode"], "normal")
        self.assertEqual(refused, [])

    def test_a_report_has_what_can_be_had(self):
        for is_old, names in ((False, ["panel.log", "screen.png", "status.json"]),
                              (True, ["screen.png", "status.json"])):
            self.home.is_old = is_old
            with tempfile.TemporaryDirectory() as folder:
                place, missing = panel.report(self.panel, folder)
                self.assertEqual(sorted(path.name for path in place.iterdir()), names)
                self.assertEqual(len(missing), 3 - len(names))

    def test_addresses_are_found_in_a_log(self):
        line = "1.2 called from: 0x42012345 0x40378000 at 0x3fc90000"
        self.assertEqual(list(panel.addresses(line)), [0x42012345, 0x40378000])
        line = "1.2 stopped: Context { PC: 1107623968, PS: 7, A0: 2181365776, A1: 1070169904 }"
        self.assertEqual(list(panel.addresses(line)), [0x42050020, 0x4205000D])

    def test_a_bench_times_each_screen(self):
        panel.bench(self.panel, pause=0.001)
        said = self.said.getvalue()
        self.assertEqual(said.split("\n\n"), [f"s{i}, times in ms\nall of it: n 9" for i in range(3)] + [""])

    def test_a_tour_saves_each_screen_once(self):
        with tempfile.TemporaryDirectory() as folder:
            self.assertEqual(panel.tour(self.panel, folder, pause=0.001), [])
            files = sorted(Path(folder).iterdir())
            self.assertEqual([f.name for f in files], ["01.png", "02.png", "03.png"])
            self.assertEqual(files[0].read_bytes()[:4], b"\x89PNG")
        self.assertIn("02 s1: drawn in 30 ms, internal 100000", self.said.getvalue())
        self.assertIn("3 screens", self.said.getvalue())

    def test_a_bench_that_has_not_ended_does_not_count(self):
        log = "=== last run, build v\n1.0 bench: begin a\n1.1 bench: end\n=== this run, build v\n"
        self.assertEqual(panel.timed(log), [])
        self.assertEqual(panel.timed(log + "2.0 bench: begin b\n2.1 bench: x\n"), [])
        # Its beginning is gone from the log.
        self.assertEqual(panel.timed(log + "2.1 bench: x\n2.2 bench: end\n"), [])

    def test_a_soak_tells_of_leaks_and_restarts(self):
        self.assertEqual(panel.soak(self.panel, 0.005, pause=0.001), [])
        self.assertIn("screens: 3", self.said.getvalue())
        self.assertIn("internal: least 100000, change +0", self.said.getvalue())
        self.assertIn("drawing stack: used 20000 of 65536", self.said.getvalue())
        self.home.leak = 10
        panel.soak(self.panel, 0.005, pause=0.001)
        self.assertRegex(self.said.getvalue(), r"internal: least \d+, change -\d+")
        self.home.crashes_at = 1
        problems = panel.soak(self.panel, 0.005, pause=0.001)
        self.assertRegex(problems[0], "restarts")
        self.assertIn("restarted: boom", self.said.getvalue())


if __name__ == "__main__":
    unittest.main()
