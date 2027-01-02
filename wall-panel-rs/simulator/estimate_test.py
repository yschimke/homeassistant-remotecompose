"""The sums of estimate.py, with made-up times. Nothing is simulated."""

import json
import unittest

import estimate

FRAME = {"us": 1000, "code": 200, "data": 200, "pixels": 384000, "clear": 300, "round": 100, "straight": 100,
         "paths": 0, "text": 0, "bitmaps": 0}


class Estimate(unittest.TestCase):
    def test_the_same_chip_takes_as_long(self):
        self.assertAlmostEqual(estimate.estimate(FRAME, 1, 1, {}), 1000)

    def test_a_faster_processor_waits_as_long_for_memory(self):
        self.assertAlmostEqual(estimate.estimate(FRAME, 2, 1, {}), 700)

    def test_only_drawing_grows_with_the_screen(self):
        self.assertAlmostEqual(estimate.estimate(FRAME, 1, 2, {}), 1500)

    def test_graphics_hardware_takes_its_share_of_a_part(self):
        self.assertAlmostEqual(estimate.estimate(FRAME, 1, 1, {"clear": 0.5}), 850)

    def test_graphics_hardware_is_left_out_for_a_few_pixels(self):
        small = FRAME | {"pixels": 300}
        self.assertAlmostEqual(estimate.estimate(small, 1, 1, {"clear": 0.5}), 1000)

    def test_every_board_has_what_it_names(self):
        chips = json.loads((estimate.HERE / "chips.json").read_text())
        frames = {name: {"again": FRAME} for name in ("whole/1", "reading/1", *estimate.MOVING)}
        runs = {name: frames for name in chips["memories"]}
        for about in chips["boards"]:
            with self.subTest(about["name"]):
                found = estimate.board(chips, runs, about)["whole screen"]
                self.assertLessEqual(found["best"], found["worst"])


if __name__ == "__main__":
    unittest.main()
