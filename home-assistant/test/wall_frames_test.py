"""A wall panel's screen as it comes from the panel (wall_frames.py), driven with plain data."""
import importlib.util
import io
from pathlib import Path
import struct
import unittest
import zlib

spec = importlib.util.spec_from_file_location(
    'terrazzo_wall_frames',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/wall_frames.py')
frames = importlib.util.module_from_spec(spec)
spec.loader.exec_module(frames)

WIDTH = 4
HEIGHT = 3


def run(pixel, count):
    return struct.pack('<HH', count | 0x8000, pixel)


def plain(*pixels):
    return struct.pack(f'<H{len(pixels)}H', len(pixels), *pixels)


def frame(number, base, spans, runs, finger=(0xFFFF, 0xFFFF), size=(WIDTH, HEIGHT)):
    head = struct.pack('<4sHHIIHHH', b'ROWS', *size, number, base, *finger, len(spans))
    return head + b''.join(struct.pack('<HH', *span) for span in spans) + zlib.compress(runs, 1)


def whole(pixel=7):
    return frame(1, 0, [(0, HEIGHT)], run(pixel, WIDTH * HEIGHT))


def pixels(glass):
    return list(struct.unpack(f'<{len(glass.pixels) // 2}H', glass.pixels))


class GlassTest(unittest.TestCase):
    def setUp(self):
        self.glass = frames.Glass()
        self.glass.take(whole())

    def test_a_change_keeps_the_other_rows(self):
        spans = self.glass.take(frame(2, 1, [(0, 1), (2, 1)], plain(1, 2) + run(3, 6), finger=(2, 1)))
        self.assertEqual([(0, 1), (2, 1)], spans)
        self.assertEqual([1, 2, 3, 3, 7, 7, 7, 7, 3, 3, 3, 3], pixels(self.glass))
        self.assertEqual((2, 1), self.glass.finger)
        self.assertEqual((0, 3), frames.span_of(spans))

    def test_a_finger_alone_changes_no_row(self):
        self.assertEqual([], self.glass.take(frame(2, 1, [], b'', finger=(900, 1))))
        self.assertEqual((3, 1), self.glass.finger)
        self.assertIsNone(frames.span_of([]))

    def test_a_change_to_a_frame_that_isnt_here_asks_for_a_whole_one(self):
        for body in (frame(5, 4, [(0, 1)], run(1, WIDTH)),
                     frame(2, 1, [(0, 1)], run(1, 5), size=(5, HEIGHT))):
            with self.assertRaises(frames.OtherBase):
                self.glass.take(body)
        self.glass.take(whole(9))
        self.assertEqual([9] * 12, pixels(self.glass))

    def test_a_screen_can_come_in_parts(self):
        self.glass.take(frame(2, 0, [(0, 1)], run(1, WIDTH)))
        self.assertEqual([1] * 4 + [0] * 8, pixels(self.glass))
        self.glass.take(frame(3, 2, [(1, 2)], run(3, WIDTH * 2)))
        self.assertEqual([1] * 4 + [3] * 8, pixels(self.glass))

    def test_it_is_whole_once_every_row_came(self):
        glass = frames.Glass()
        self.assertFalse(glass.is_whole)
        glass.take(frame(1, 0, [(0, 2)], run(1, WIDTH * 2)))
        self.assertFalse(glass.is_whole)
        glass.take(frame(2, 1, [(1, 2)], run(1, WIDTH * 2)))
        self.assertTrue(glass.is_whole)

    def test_damaged_frames_are_refused_and_change_nothing(self):
        good = frame(2, 1, [(0, 1)], run(1, WIDTH))
        bad = {
            'nothing': b'',
            'cut in its head': good[:10],
            'cut in its pixels': good[:-3],
            'another file': b'PNG!' + good[4:],
            'too few pixels': frame(2, 1, [(0, 1)], run(1, WIDTH - 1)),
            'too many pixels': frame(2, 1, [(0, 1)], run(1, WIDTH + 1)),
            'far too many pixels': frame(2, 1, [(0, 1)], run(1, 32767) * 100000),
            'rows past the end': frame(2, 1, [(2, 2)], run(1, WIDTH * 2)),
            'rows twice': frame(2, 1, [(1, 1), (1, 1)], run(1, WIDTH * 2)),
            'no width': frame(2, 0, [], b'', size=(0, HEIGHT)),
            'not packed': good[:frames.HEAD.size + 4] + b'nonsense',
        }
        for name, body in bad.items():
            with self.subTest(name), self.assertRaises(frames.BadFrame):
                self.glass.take(body)
        self.assertEqual([7] * 12, pixels(self.glass))
        self.assertEqual(1, self.glass.number)


class PngTest(unittest.TestCase):
    def test_each_colour_is_the_panels(self):
        try:
            from PIL import Image
        except ImportError:
            self.skipTest('no Pillow here; Home Assistant has it')
        glass = frames.Glass()
        glass.take(frame(1, 0, [(0, 1)], plain(0xF800, 0x07E0, 0x001F, 0xFFFF), size=(4, 1)))
        image = Image.open(io.BytesIO(frames.png(glass.rows(0, 1), 4, 1)))
        self.assertEqual([(255, 0, 0), (0, 255, 0), (0, 0, 255), (255, 255, 255)],
                         [image.getpixel((x, 0)) for x in range(4)])


if __name__ == '__main__':
    unittest.main()
