"""Reads the pixels of the simulator's screenshots. Standard library only: 8-bit RGB or RGBA PNGs."""
from __future__ import annotations

import struct
import zlib
from pathlib import Path

Pixel = tuple[int, int, int]
Bounds = tuple[int, int, int, int]


class Picture:
    """A picture's pixels, as rows of (red, green, blue)."""

    def __init__(self, rows: list[list[Pixel]]):
        self.rows = rows

    def crop(self, bounds: Bounds) -> "Picture":
        left, top, right, bottom = bounds
        return Picture([row[left:right] for row in self.rows[top:bottom]])

    def colours(self) -> int:
        """How many different colours are in it: one or two for a blank area, hundreds for a photo."""
        return len({pixel for row in self.rows for pixel in row})

    def difference(self, other: "Picture", tolerance: int = 12) -> float:
        """The share of pixels, 0 to 1, that differ from [other]'s by more than [tolerance]."""
        if (len(self.rows), len(self.rows[0])) != (len(other.rows), len(other.rows[0])):
            return 1.0
        pairs = [pair for rows in zip(self.rows, other.rows) for pair in zip(*rows)]
        return sum(
            any(abs(a - b) > tolerance for a, b in zip(one, two)) for one, two in pairs
        ) / len(pairs)


def read(path: Path) -> Picture:
    data = path.read_bytes()
    at, compressed, size = 8, b"", (0, 0, 0, 0)
    while at < len(data):
        length, kind = struct.unpack(">I4s", data[at : at + 8])
        body = data[at + 8 : at + 8 + length]
        if kind == b"IHDR":
            size = struct.unpack(">IIBB", body[:10])
        elif kind == b"IDAT":
            compressed += body
        at += 12 + length
    width, height, depth, colour = size
    if depth != 8 or colour not in (2, 6):
        raise ValueError(f"{path}: not an 8-bit RGB or RGBA PNG")
    step = 3 if colour == 2 else 4
    raw, stride = zlib.decompress(compressed), width * step
    above, rows = bytearray(stride), []
    for y in range(height):
        start = y * (stride + 1)
        line = _unfilter(raw[start], bytearray(raw[start + 1 : start + 1 + stride]), above, step)
        rows.append(list(zip(line[0::step], line[1::step], line[2::step])))
        above = line
    return Picture(rows)


def _unfilter(kind: int, line: bytearray, above: bytearray, step: int) -> bytearray:
    """Undoes a PNG row's filter (its specification, chapter 9)."""
    if kind == 2:
        return bytearray((a + b) & 0xFF for a, b in zip(line, above))
    for i in range(len(line)) if kind else ():
        left = line[i - step] if i >= step else 0
        up = above[i]
        if kind == 1:
            add = left
        elif kind == 3:
            add = (left + up) // 2
        else:
            corner = above[i - step] if i >= step else 0
            guess = left + up - corner
            add = min((left, up, corner), key=lambda value: abs(guess - value))
        line[i] = (line[i] + add) & 0xFF
    return line
