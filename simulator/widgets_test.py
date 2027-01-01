"""A dashboard card as a home screen widget, on Android 16 and 17, against a real Home Assistant.

A launcher plays a widget with the Remote Compose player in its own version of Android, not with the
app's, so what shows is checked on the simulator's home screen, in the platform's player. Home
Assistant runs with its demo devices (`demo:`), so a tap acts on something real but harmless.

1. A long press on a card, "Add to home screen", "Add widget" and the launcher's own confirmation
   place the widget, and it looks like the preview the launcher asked with.
2. A tap on it switches the light in Home Assistant, and the widget shows it.
3. After the light was switched elsewhere with the app in the background, a tap leaves the widget
   showing what the light is, not the opposite.
4. A camera's widget shows its picture.

What each card looks like in the platform's players at every size is
`LauncherPlayerParityTest` (rc-converter), which needs no simulator.

Run: `python3 simulator/widgets_test.py` (see simulator/README.md).
"""
from __future__ import annotations

import os
import shutil
import sys
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import png  # noqa: E402
from ha_instance import HomeAssistant  # noqa: E402
from terrazzo import APK, Simulator, launch, sign_in  # noqa: E402

OUT = Path(os.environ.get("HARC_SIMULATOR_OUT", Path(__file__).resolve().parent / "build"))
LIGHT = "light.kitchen_lights"
LIGHT_NAME = "Kitchen Lights"
CAMERA = "camera.demo_camera"
CAMERA_NAME = "Demo camera"
CARDS = [{"type": "button", "entity": LIGHT}, {"type": "picture-entity", "entity": CAMERA}]
# The most of a widget, 0 to 1, that differs between two pictures of it showing the same.
SAME = 0.02
# What is behind the widget shows at its rounded corners.
CORNER = 14
PHOTO_COLOURS = 1000
# The demo camera moves: its next frame has the same scene.
NEXT_FRAME = 0.25
PHONE = "w411dp-h891dp-xhdpi"


class WidgetsOnAndroid:
    """The tests, for each version of Android with a player of its own."""

    SDK = ""
    ha: HomeAssistant
    sim: Simulator
    out: Path

    @classmethod
    def setUpClass(cls) -> None:
        if not APK.is_file():
            raise unittest.SkipTest(f"no app APK at {APK}: ./gradlew :app:assembleDebug")
        cls.out = OUT / f"widgets-{cls.SDK}"
        shutil.rmtree(cls.out, ignore_errors=True)
        cls.out.mkdir(parents=True)
        cls.ha = HomeAssistant(
            serve_client_id=os.environ.get("HA_SERVE_CLIENT_ID") == "1",
            config="\ndemo:\n",
            cards=CARDS,
        )
        cls.addClassCleanup(cls._stop_home_assistant)
        cls.ha.start()
        args = ("--sdk", cls.SDK, "--launcher", "--qualifiers", PHONE)
        cls.sim = launch(cls.out / "simulator.log", args=args).__enter__()
        cls.addClassCleanup(cls.sim.close)
        cls.sim.permissions(policy="grant")
        sign_in(cls.sim, cls.ha, shown=LIGHT_NAME)

    @classmethod
    def _stop_home_assistant(cls) -> None:
        (cls.out / "home-assistant.log").write_text(cls.ha.logs())
        cls.ha.stop()

    def tearDown(self) -> None:
        for widget in self.sim.cmd("widgets")["widgets"]:
            self.sim.cmd("widget", action="remove", widgetId=widget["widgetId"])
        # As a person goes back: the launch command could start the app's other icon, Home chat.
        self.sim.cmd("home")
        self.sim.tap("Terrazzo")

    def _screen(self, name: str) -> png.Picture:
        path = self.out / f"{self._testMethodName}-{name}.png"
        self.sim.screenshot(str(path))
        return png.read(path)

    def _add(self, card: str) -> tuple[png.Picture, png.Bounds]:
        """Adds [card]'s widget, as a person does. Returns how the launcher's question showed it,
        and where it is on the home screen, which then shows."""
        self.sim.wait_for(card, timeout=60)
        self.sim.cmd("longPress", textContains=card)
        self.sim.wait_for("Add to home screen")
        self.sim.tap("Add to home screen")
        self.sim.wait_for("Add widget")
        # The button works once the preview is drawn.
        self.sim.wait_for(f"{card} preview", timeout=60)
        self.sim.tap("Add widget")
        self.sim.wait_for("Add to home screen?", timeout=60)
        asked = self._screen("asked").crop(self._widget())
        self.sim.cmd("widget", action="pin", answer="accept")
        self.sim.cmd("home")
        self._wait("the widget is drawn", lambda: self._placed()["updates"] > 0)
        return asked, self._widget()

    def _placed(self) -> dict:
        placed = self.sim.cmd("widgets")["widgets"]
        self.assertEqual(1, len(placed), "one widget is on the home screen")
        return placed[0]

    def _widget(self) -> png.Bounds:
        """Where the widget is on the screen: the platform player's view, the only plain one the
        launcher shows besides the system's bars. Android 16's holds a plain view per action."""
        views = self.sim.find(cls="android.view.View")
        found = [tuple(view["bounds"]) for view in views if "resourceId" not in view]
        self.assertTrue(found, f"no widget is on the screen: {views}")
        left, top, right, bottom = max(found, key=lambda at: (at[2] - at[0]) * (at[3] - at[1]))
        return left + CORNER, top + CORNER, right - CORNER, bottom - CORNER

    def _wait(self, what: str, true, timeout: float = 30) -> None:
        deadline = time.time() + timeout
        while not true():
            self.assertLess(time.time(), deadline, f"never came: {what}")
            time.sleep(0.5)

    def _tap(self, bounds: png.Bounds) -> None:
        left, top, right, bottom = bounds
        self.sim.cmd("tap", x=(left + right) // 2, y=(top + bottom) // 2)

    def test_a_light(self) -> None:
        self.assertEqual("on", self.ha.state(LIGHT))
        asked, bounds = self._add(LIGHT_NAME)
        lit = self._screen("1-on").crop(bounds)
        self.assertLess(asked.difference(lit), SAME, "the widget looks like its preview")

        self._tap(bounds)
        self._wait("the light is off", lambda: self.ha.state(LIGHT) == "off")
        self._wait(
            "the widget shows it",
            lambda: self._screen("2-off").crop(bounds).difference(lit) > SAME,
        )
        unlit = self._screen("2-off").crop(bounds)

        # The app is in the background, so the widget doesn't know the light is on again.
        self.ha.call("light", "turn_on", LIGHT)
        self._tap(bounds)
        self._wait("the tap switches it off", lambda: self.ha.state(LIGHT) == "off")
        # At first the widget shows what a tap should do: past that, what the light is.
        time.sleep(2)
        self._wait(
            "the widget shows it is off",
            lambda: self._screen("3-off").crop(bounds).difference(unlit) < SAME,
        )

    def test_a_camera(self) -> None:
        asked, bounds = self._add(CAMERA_NAME)
        self.assertGreater(asked.colours(), PHOTO_COLOURS, "the preview shows the picture")
        self._wait(
            "the widget shows the picture",
            lambda: self._screen("placed").crop(bounds).difference(asked) < NEXT_FRAME,
        )


class WidgetsOnAndroid16Test(WidgetsOnAndroid, unittest.TestCase):
    SDK = "36"


class WidgetsOnAndroid17Test(WidgetsOnAndroid, unittest.TestCase):
    SDK = "37"


if __name__ == "__main__":
    unittest.main(verbosity=2)
