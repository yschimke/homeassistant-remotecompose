"""session-capture.py's own reading and editing, on a small capture. Run: python3 scripts/test-session-capture.py"""
import json, pathlib, subprocess, sys, tempfile, unittest, zipfile

TOOL = pathlib.Path(__file__).with_name("session-capture.py")
DOOR = "cover.garage"


def state(t, state, position):
    return {"type": "state", "t": t, "entity": DOOR, "state": state,
            "attributes": {"current_position": position, "friendly_name": "Garage"}, "updatedAtMs": 1_000_000 + t - 40}


EVENTS = [
    state(100, "closed", 0),
    {"type": "card", "t": 100, "slot": "widget-7", "surface": "widget", "card": {}, "document": "files/a.rc",
     "source": "design", "look": {}, "designId": "user:g", "designs": [{"key": {}, "file": "files/a.rc"}]},
    {"type": "shown", "t": 110, "slot": "widget-7", "states": {DOOR: "closed 0%"}},
    state(1000, "opening", 40),
    {"type": "shown", "t": 1900, "slot": "widget-7", "states": {DOOR: "opening 40%"}},
    state(2000, "open", 100),
]


class SessionCaptureTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = pathlib.Path(temp.name)
        self.zip, self.dir = self.root / "x.hacapture.zip", self.root / "x"
        with zipfile.ZipFile(self.zip, "w") as z:
            z.writestr("manifest.json", json.dumps({"format": 1, "startedAtMs": 1_000_000, "durationMs": 2500}))
            z.writestr("events.jsonl", "\n".join(map(json.dumps, EVENTS)))
            z.writestr("files/a.rc", b"document")
        self.run_tool("unpack", self.zip, self.dir)

    def run_tool(self, *args, ok=True):
        done = subprocess.run([sys.executable, TOOL, *map(str, args)], capture_output=True, text=True)
        self.assertEqual(done.returncode == 0, ok, done.stdout + done.stderr)
        return done.stdout + done.stderr

    def events(self, kind):
        lines = (self.dir / "events.jsonl").read_text().splitlines()
        return [e for e in map(json.loads, lines) if e["type"] == kind]

    def test_timing_says_how_late_and_what_never_showed(self):
        out = self.run_tool("timing", self.zip).splitlines()
        moving = next(line for line in out if "opening 40%" in line)
        self.assertIn("40 ms", moving)
        self.assertIn("900 ms", moving)
        self.assertIn("not shown", next(line for line in out if "open 100%" in line))

    def test_show_lists_in_order(self):
        out = self.run_tool("show", self.dir, "--type", "state")
        self.assertLess(out.index("closed 0%"), out.index("open 100%"))

    def test_states_change_in_place_or_are_added(self):
        self.run_tool("set-state", self.dir, DOOR, "opening", "--attr", "current_position=55", "--from", 0.5, "--to", 1.5)
        self.run_tool("set-state", self.dir, DOOR, "unavailable", "--at", 1.5)
        states = self.events("state")
        self.assertEqual([0, 55, 55, 100], [s["attributes"]["current_position"] for s in states])
        self.assertEqual("unavailable", states[2]["state"])
        self.assertEqual("Garage", states[2]["attributes"]["friendly_name"])
        self.run_tool("set-state", self.dir, "cover.other", "open", ok=False)

    def test_drop_and_retime(self):
        self.run_tool("drop", self.dir, "--type", "state", "--from", 1.5)
        self.run_tool("retime", self.dir, DOOR, 0.5, "--from", 0.5)
        self.assertEqual([100, 1500], [s["t"] for s in self.events("state")])
        self.run_tool("drop", self.dir, ok=False)

    def test_documents_designs_and_taps(self):
        new = self.root / "new.rc"
        new.write_bytes(b"other")
        self.run_tool("set-document", self.dir, "widget-7", new)
        card = self.events("card")[0]
        self.assertEqual(b"other", (self.dir / card["document"]).read_bytes())
        self.assertEqual("files/a.rc", card["designs"][0]["file"])
        self.run_tool("set-design", self.dir, "widget-7", new)
        self.assertEqual(card["document"], self.events("card")[0]["designs"][0]["file"])
        self.run_tool("tap", self.dir, "widget-7", 300, 40, "--at", 1.2)
        self.assertEqual("tap", self.events("touch")[0]["phase"])
        self.assertIn("widget-7", self.run_tool("tap", self.dir, "nope", 1, 1, "--at", 1, ok=False))

    def test_pack_reads_back(self):
        packed = self.root / "again.zip"
        self.run_tool("pack", self.dir, packed)
        self.assertEqual(self.run_tool("show", self.zip), self.run_tool("show", packed))


if __name__ == "__main__":
    unittest.main()
