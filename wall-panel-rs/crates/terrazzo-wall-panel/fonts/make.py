#!/usr/bin/env python3
"""Makes the packs that `src/fonts.rs` draws from. It needs fonttools.

    make.py                  every *.pack here, from the fonts here
    make.py cut FONT NAME    first cuts NAME.ttf here out of a full font

The fonts here have the pack's characters only, and of the axes only wght from 400 to 700. The
headings' font is `card-fonts/russo-one.ttf`, whose name may not be given to a changed copy. The
full fonts were, with the SHA-256 of each:

    roboto           Roboto 3.015, variable, as Android Studio has it for its previews
                     d5633ff957d2ecb1ce7716e86e11057091c3526042efe16fe1f65dfc06a65551
    roboto-mono-400  Roboto Mono 2.000985, Regular
                     c59ecb6c18e38d4194249b6e1c555eb55c8e809258cf6d9b624d19d9268253bf
    roboto-mono-500  Roboto Mono 2.000985, Medium
                     8e3fc643b30cff29c10e5f57534d2ffcf791f1319dff30c3e37c2b6b5e3d679f

A pack has, in little endian: how many styles as u16; for each its weight and size as u16, and its
ascent and descent; then for each style and each character its advance, or 65535 if the font lacks
it, its left and top from the origin as i8, its width and height as u8, and where in the file its rows
start as u32; then the rows, each from a new byte. Lengths are u16 in 256ths of a pixel. A pixel is
lit if at least half of it is covered: the player can't blend.
"""
import math
import re
import struct
import sys
from pathlib import Path

from fontTools import subset
from fontTools.pens.basePen import BasePen
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

HERE = Path(__file__).resolve().parent
HEADINGS = HERE.parents[3] / "card-fonts/russo-one.ttf"
# The sizes and weights that the cards of a style have, each (size, weight).
HOME_ASSISTANT = [
    (10, 400), (12, 400), (13, 400), (15, 400), (28, 400),
    (13, 500), (15, 500), (16, 500), (17, 500), (22, 500),
    (17, 600),
]
RUGGED = [(18, 700), (28, 700)]
TRINITRON = [
    (10, 400), (12, 400), (13, 400), (15, 400), (16, 400), (28, 400),
    (13, 500), (15, 500), (17, 500),
]
PACKS = {
    "roboto": ("roboto", HOME_ASSISTANT),
    # For a panel that draws at a scale. A size has to be whole, and a smaller one still has room.
    "roboto-1.5x": ("roboto", [(size * 3 // 2, weight) for size, weight in HOME_ASSISTANT]),
    # For a scale of 1.5 with text at 4/3. The design server grows large text less, as Android does, so
    # these are the sizes that its designs then have.
    "roboto-1.5x-text-2x": ("roboto", [
        (20, 400), (24, 400), (26, 400), (30, 400), (43, 400),
        (26, 500), (30, 500), (31, 500), (32, 500), (38, 500),
        (32, 600),
    ]),
    "roboto-2x": ("roboto", [(size * 2, weight) for size, weight in HOME_ASSISTANT]),
    "roboto-bold": ("roboto", RUGGED),
    "headings": (HEADINGS, [(22, 500)]),
    "roboto-mono": ("roboto-mono", TRINITRON),
}
# How many lines are drawn through each row of pixels, to see how much of them is covered.
LINES = 32


def characters():
    listed = re.search(r"CHARACTERS: .*?= \[(.*?)\n\];", (HERE / "../src/fonts.rs").read_text(), re.S)[1]
    found = re.findall(r"'(?:\\u\{(\w+)\}|\\?(.))'", listed)
    return [chr(int(code, 16)) if code else c for code, c in found]


def cut(path, name):
    font = TTFont(path)
    options = subset.Options(layout_features=[], hinting=False, name_IDs=[0, 5, 13, 14])
    options.drop_tables += ["STAT", "MVAR", "GDEF", "FFTM"]
    cutter = subset.Subsetter(options)
    cutter.populate(unicodes=map(ord, characters()))
    cutter.subset(font)
    if "fvar" in font:
        limits = {axis.axisTag: axis.defaultValue for axis in font["fvar"].axes}
        font = instancer.instantiateVariableFont(font, limits | {"wght": (400, 700)})
    font["head"].modified = font["head"].created
    font.recalcTimestamp = False
    font.save(HERE / f"{name}.ttf")


def of_weight(name, weight):
    """The font at a weight, from one file for all, or one for each, or whatever there is."""
    each = HERE / f"{name}-{weight}.ttf"
    font = TTFont(HEADINGS if name == HEADINGS else each if each.exists() else HERE / f"{name}.ttf")
    if "fvar" in font:
        font = instancer.instantiateVariableFont(font, {"wght": weight})
    return font


class Edges(BasePen):
    """An outline's edges as (x, y, x, y) in pixels, y down. A curve is 16 of them."""

    def __init__(self, glyphs, scale):
        super().__init__(glyphs)
        self.scale, self.edges = scale, []

    def _moveTo(self, to):
        self.start = to

    def _lineTo(self, to):
        self.add(self._getCurrentPoint(), to)

    def _qCurveToOne(self, by, to):
        begin = last = self._getCurrentPoint()
        for i in range(1, 17):
            t = i / 16
            weights = (1 - t) ** 2, 2 * t * (1 - t), t**2
            point = tuple(sum(w * p[k] for w, p in zip(weights, (begin, by, to))) for k in (0, 1))
            self.add(last, point)
            last = point

    def _closePath(self):
        self.add(self._getCurrentPoint(), self.start)

    def add(self, a, b):
        if a[1] != b[1]:
            self.edges.append((a[0] * self.scale, -a[1] * self.scale, b[0] * self.scale, -b[1] * self.scale))


def coverage(edges):
    """How much of each pixel is inside, by (x, y). Strokes may overlap."""
    covered, lines = {}, {}
    for x0, y0, x1, y1 in edges:
        # The lines it crosses go through the middles of their strips.
        first, end = (math.ceil(y * LINES - 0.5) for y in sorted((y0, y1)))
        for i in range(first, end):
            x = x0 + ((i + 0.5) / LINES - y0) * (x1 - x0) / (y1 - y0)
            lines.setdefault(i, []).append((x, 1 if y1 > y0 else -1))
    for i, crossings in lines.items():
        crossings.sort()
        winding = 0
        for (x, turn), (end, _) in zip(crossings, crossings[1:]):
            winding += turn
            if winding:
                for column in range(math.floor(x), math.ceil(end)):
                    part = min(end, column + 1) - max(x, column)
                    at = column, i // LINES
                    covered[at] = covered.get(at, 0) + part / LINES
    return covered


def glyph(font, c, size):
    """The left, top, width, height and rows of a character."""
    glyphs = font.getGlyphSet()
    pen = Edges(glyphs, size / font["head"].unitsPerEm)
    glyphs[font.getBestCmap()[ord(c)]].draw(pen)
    lit = {at for at, part in coverage(pen.edges).items() if part >= 0.5} if pen.edges else ()
    if not lit:
        return 0, 0, 0, 0, b""
    (left, right), (top, bottom) = ((min(of), max(of) + 1) for of in zip(*lit))
    rows = b""
    for y in range(top, bottom):
        row = "".join("01"[(x, y) in lit] for x in range(left, right))
        row = row.ljust(-len(row) // 8 * -8, "0")
        rows += int(row, 2).to_bytes(len(row) // 8, "big")
    return left, top, right - left, bottom - top, rows


def pack(name, styles):
    listed = characters()
    head, glyphs, rows = struct.pack("<H", len(styles)), b"", b""
    first = len(head) + 8 * len(styles) + 10 * len(styles) * len(listed)
    for size, weight in styles:
        font = of_weight(name, weight)
        has, em = font.getBestCmap(), font["head"].unitsPerEm
        length = lambda units: round(units * size * 256 / em)
        up, down = font["hhea"].ascent, -font["hhea"].descent
        head += struct.pack("<4H", weight, size, length(up), length(down))
        for c in listed:
            if ord(c) not in has:
                glyphs += struct.pack("<HbbBBI", 0xFFFF, 0, 0, 0, 0, 0)
                continue
            *place, bits = glyph(font, c, size)
            advance = length(font["hmtx"][has[ord(c)]][0])
            glyphs += struct.pack("<HbbBBI", advance, *place, first + len(rows))
            rows += bits
    return head + glyphs + rows


if __name__ == "__main__":
    if sys.argv[1:2] == ["cut"]:
        cut(*sys.argv[2:4])
    else:
        for name, (font, styles) in PACKS.items():
            made = pack(font, styles)
            (HERE / f"{name}.pack").write_bytes(made)
            print(f"{name}.pack: {len(made)} bytes, {len(styles)} styles")
