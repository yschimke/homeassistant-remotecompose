"""What is on a wall panel's glass, for someone who watches it in the app: the panel sends its own
pixels, all of them at first and then only the rows that changed, and a watcher gets the same as PNGs.

The format is `wall-panel-rs/crates/terrazzo-wall-frames`'s. This imports nothing from Home
Assistant; `home-assistant/test/wall_frames_test.py` tests it. `wall_manage.py` has the requests.
"""
import io
import struct
import zlib

MAGIC = b"ROWS"
HEAD = struct.Struct("<4sHHIIHHH")
SPAN = struct.Struct("<HH")
NOWHERE = 0xFFFF
RUN = 0x8000
MAX_SIDE = 2048
# Runs take at most this for each pixel, as single pixels between runs do, and a little.
MAX_BODY = 4 * 1024 * 1024


class BadFrame(Exception):
    """It can't be read."""


class OtherBase(Exception):
    """It changes a frame that isn't here: the panel has to send its whole screen."""


class Glass:
    """One panel's screen as it is now. Its pixels are RGB565 in little-endian, as they came."""

    def __init__(self):
        self.width = 0
        self.height = 0
        self.pixels = bytearray()
        self.number = 0
        self.finger = None
        # The rows that are still to come of a screen that is being sent for the first time.
        self.missing = set()

    @property
    def is_whole(self):
        """Whether all of the screen is here."""
        return bool(self.number) and not self.missing

    def take(self, body):
        """Takes a frame in, and returns its changed rows as [(first, count)]. Raises BadFrame or
        OtherBase, and is then as it was."""
        if len(body) < HEAD.size:
            raise BadFrame("it is too short")
        magic, width, height, number, base, x, y, count = HEAD.unpack_from(body)
        if magic != MAGIC or not 0 < width <= MAX_SIDE or not 0 < height <= MAX_SIDE or not number:
            raise BadFrame("it isn't a frame")
        if base and (base != self.number or (width, height) != (self.width, self.height)):
            raise OtherBase
        at = HEAD.size + count * SPAN.size
        if len(body) < at:
            raise BadFrame("it is too short")
        spans = [SPAN.unpack_from(body, HEAD.size + i * SPAN.size) for i in range(count)]
        end = 0
        for first, rows in spans:
            if first < end or not rows or first + rows > height:
                raise BadFrame("its rows are out of place")
            end = first + rows
        rows = sum(rows for _, rows in spans)
        row = width * 2
        pixels = unpack(body[at:], rows * row)
        if not base:
            self.pixels = bytearray(height * row)
            self.missing = set(range(height))
        taken = 0
        for first, rows in spans:
            size = rows * row
            self.pixels[first * row : first * row + size] = pixels[taken : taken + size]
            taken += size
            self.missing.difference_update(range(first, first + rows))
        self.width, self.height, self.number = width, height, number
        self.finger = None if NOWHERE in (x, y) else (min(x, width - 1), min(y, height - 1))
        return spans

    def rows(self, first, count):
        """Those rows' pixels, as they are now."""
        row = self.width * 2
        return bytes(self.pixels[first * row : (first + count) * row])


def unpack(packed, size):
    """The [size] bytes of pixels in [packed]. Raises BadFrame if it has any other number."""
    inflate = zlib.decompressobj()
    # Each pixel on its own takes a count more, at most.
    most = size * 2 + 4
    try:
        runs = inflate.decompress(packed, most)
    except zlib.error:
        raise BadFrame("it isn't packed right") from None
    if not inflate.eof:
        raise BadFrame("it has too many pixels, or too few")
    out = bytearray()
    at = 0
    while at + 2 <= len(runs) and len(out) <= size:
        head = runs[at] | runs[at + 1] << 8
        at += 2
        count = head & ~RUN
        if head & RUN:
            out += runs[at : at + 2] * count
            at += 2
        else:
            out += runs[at : at + count * 2]
            at += count * 2
    if len(out) != size:
        raise BadFrame("it has too many pixels, or too few")
    return out


def span_of(spans):
    """The rows from the first changed one to the last, as (first, count), or None for none."""
    if not spans:
        return None
    first = spans[0][0]
    return first, spans[-1][0] + spans[-1][1] - first


def png(pixels, width, height):
    """RGB565 [pixels] as a PNG. Each colour is the one that the panel's 16 bits stand for."""
    from PIL import Image

    image = Image.frombytes("RGB", (width, height), pixels, "raw", "BGR;16")
    out = io.BytesIO()
    image.save(out, "PNG", compress_level=3)
    return out.getvalue()
