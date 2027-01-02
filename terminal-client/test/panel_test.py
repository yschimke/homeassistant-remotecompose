"""The web panel against the terminal client's stand-in Home Assistant, over HTTP as a browser asks."""
import contextlib
import http.server
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent)]
import panel  # noqa: E402
import terrazzo  # noqa: E402
from terrazzo_test import FakeHome  # noqa: E402

KEY = "a-key-of-this-test"
SIZE = "w=480&h=360"


class PanelTest(unittest.TestCase):
    def setUp(self):
        self.home = FakeHome()
        self.addCleanup(self.home.close)
        self.start()

    def start(self, **options):
        self.panel = panel.Panel(terrazzo.Home(self.home.url, "secret"), "wall", 0, **options)
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), panel.handler(self.panel, KEY, b"the player"))
        server.daemon_threads = True
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.addCleanup(lambda: [feed.close() for feed in self.panel.feeds.values()])
        self.root = f"http://127.0.0.1:{server.server_port}"

    def get(self, path, key=KEY, **kwargs):
        with urllib.request.urlopen(urllib.request.Request(f"{self.root}/{key}/{path}", **kwargs), timeout=15) as answer:
            return answer.read(), answer.headers

    def state(self, since=0, page=0, more=""):
        return json.loads(self.get(f"state?since={since}&page={page}&{SIZE}{more}")[0])

    def tap(self, **body):
        return json.loads(self.get("tap", data=json.dumps({"page": "v0.p0-1", "action": "{}", **body}).encode())[0])

    def refused(self, *args, **kwargs):
        with self.assertRaises(urllib.error.HTTPError) as refused:
            self.get(*args, **kwargs)
        refused.exception.close()
        return refused.exception.code

    def test_nothing_is_there_without_the_key(self):
        for path in ("", "panel.js", "player.js", f"state?since=0&page=0&{SIZE}", "design/Kitchen0", "tap"):
            for key in ("wrong", "", KEY + "x", "%C3%A9"):
                with self.subTest(path=path, key=key):
                    self.assertEqual(404, self.refused(path, key=key))
        self.assertEqual(404, self.refused("tap", key="wrong", data=b"{}"))
        self.assertEqual([], self.home.taps)

    def test_the_page_keeps_its_address_to_itself(self):
        body, headers = self.get("")
        self.assertIn(b"player.js", body)
        self.assertEqual("no-referrer", headers["Referrer-Policy"])
        self.assertIn("default-src 'none'", headers["Content-Security-Policy"])
        self.assertNotIn("X-Frame-Options", headers)  # PhoneBox shows it in a frame
        for path in ("", "panel.js"):
            self.assertNotIn(b"secret", self.get(path)[0])

    def test_a_page_has_its_design_and_values(self):
        state = self.state()
        self.assertEqual(("v0.p0-1", 0, 2, "Kitchen0", None),
                         tuple(state[k] for k in ("page", "index", "pages", "design", "problem")))
        self.assertEqual("Off", state["values"]["light.s0.state"])
        body, headers = self.get("design/Kitchen0")
        self.assertEqual(b"Kitchen0", body)
        self.assertIn("immutable", headers["Cache-Control"])
        self.assertEqual("Garden", self.state(page=1)["design"])
        self.assertEqual(1, self.state(page=9)["index"])

    def test_a_change_ends_the_wait_with_every_value(self):
        before = self.state()
        threading.Timer(0.3, self.home.change, ["On"]).start()
        started = time.monotonic()
        after = self.state(since=before["seq"])
        self.assertLess(time.monotonic() - started, 5)
        self.assertEqual({"light.s0.state": "On", "light.s0.name": "Kitchen", "light.s0.is_on": False}, after["values"])

    def test_a_hidden_page_and_a_view_without_pages(self):
        seq = self.state()["seq"]
        self.home.repack(["v0.p0-1"], {"v0.p0-1": {"hidden": True}})
        state = self.state(since=seq)
        self.assertTrue(state["ready"])
        self.assertNotIn("design", state)
        self.home.repack([], {})
        state = self.state(since=state["seq"])
        self.assertEqual((True, 0), (state["ready"], state["pages"]))

    def test_a_tap_puts_the_cards_question_and_then_runs(self):
        seq = self.state()["seq"]
        self.assertEqual("Really?", self.tap()["action"]["confirmation"]["text"])
        self.assertEqual("homeassistant.toggle", self.tap(ask=False)["ran"])
        self.assertEqual([True, None], [body.get("ask") for _, body in self.home.taps])
        self.assertEqual("/actions/wall/v0.p0-1", self.home.taps[0][0])
        self.assertEqual("On", self.state(since=seq)["values"]["light.s0.state"])

    def test_only_a_plain_false_skips_the_question(self):
        for ask in (None, 0, "", "false"):
            self.tap(ask=ask)
        self.assertEqual([True] * 4, [body.get("ask") for _, body in self.home.taps])

    def test_a_read_only_panel_runs_nothing(self):
        self.start(read_only=True)
        self.assertEqual("This panel only shows", self.tap(ask=False)["problem"])
        self.assertEqual([], self.home.taps)

    def test_views_and_dashboards_by_path(self):
        self.assertEqual("Kitchen1", self.state(more="&view=attic")["design"])
        self.assertEqual("Tools", self.state(more="&dashboard=shed&view=0")["design"])
        self.assertEqual(502, self.refused(f"state?since=0&page=0&{SIZE}&view=cellar"))
        self.assertEqual(502, self.refused(f"state?since=0&page=0&{SIZE}&dashboard=nowhere"))

    def test_bad_requests_are_refused(self):
        for path in ("state", "state?since=x&page=0&w=1&h=1", "picture?page=v0.p0-1&slot=../../x&w=9", "design/..%2f", "other"):
            with self.subTest(path):
                self.assertGreaterEqual(self.refused(path), 400)
        self.assertEqual(400, self.refused("tap", data=b"[]"))
        self.assertEqual(413, self.refused("tap", data=b" " * (panel.MAX_BODY + 1)))
        self.assertEqual([], self.home.taps)

    def test_requests_share_a_view_and_old_ones_go(self):
        self.state()
        self.state(page=1)
        self.assertEqual(1, len(self.panel.feeds))
        for width in range(panel.MAX_FEEDS + 3):
            self.panel.feed({"w": 100 + width, "h": 100})
        self.assertEqual(panel.MAX_FEEDS, len(self.panel.feeds))

    def test_a_home_that_goes_away_is_said_and_comes_back(self):
        seq = self.state()["seq"]
        feed = next(iter(self.panel.feeds.values()))
        poll, retry = feed.poll, panel.RETRY_SECONDS
        self.addCleanup(setattr, panel, "RETRY_SECONDS", retry)
        panel.RETRY_SECONDS = 0.1

        def away(_):
            raise urllib.error.URLError("no route")

        feed.poll = away
        self.home.change("On")  # ends the poll under way
        states = [self.state(since=seq)]
        while not states[-1]["problem"]:
            states.append(self.state(since=states[-1]["seq"]))
        self.assertEqual("Can't reach Home Assistant: no route", states[-1]["problem"])
        self.assertEqual("Kitchen0", states[-1]["design"])
        feed.poll = poll
        self.home.change("Off")
        self.assertIsNone(self.state(since=states[-1]["seq"])["problem"])


class CommandTest(unittest.TestCase):
    def test_it_prints_an_address_that_stays_the_same(self):
        home = FakeHome()
        self.addCleanup(home.close)
        with tempfile.TemporaryDirectory() as folder:
            player = pathlib.Path(folder) / "player.js"
            player.write_bytes(b"the player")
            env = {**os.environ, "HA_URL": home.url, "HA_TOKEN": "secret", "XDG_CONFIG_HOME": folder}
            env.pop("TERRAZZO_PANEL_KEY", None)
            keys = []
            for _ in range(2):
                process = subprocess.Popen(
                    [sys.executable, str(HERE.parent / "panel.py"), "--listen", "127.0.0.1", "--port", "0",
                     "--player", str(player)], env=env, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
                with contextlib.closing(process.stdout):
                    address = process.stdout.readline().strip()
                    with urllib.request.urlopen(address + "player.js", timeout=10) as answer:
                        self.assertEqual(b"the player", answer.read())
                    process.kill()
                    process.wait()
                keys.append(address.split("/")[3])
            self.assertEqual(keys[0], keys[1])
            self.assertGreaterEqual(len(keys[0]), 20)
            self.assertEqual(0o600, (pathlib.Path(folder) / "terrazzo/panel-key").stat().st_mode & 0o777)


if __name__ == "__main__":
    unittest.main()
