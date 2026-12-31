#!/usr/bin/env python3
"""Says what a stretch of the firmware needs of the code cache, from what `sim.py --trace` wrote.

  code.py TRACE FIRMWARE.elf

A stretch is from where the firmware turns the processor's performance counters on until it turns them
off again. The panel's bench does that around a frame. For each: how much code it runs through, what has
to be read again, for which functions, and what another size of cache or some functions in internal memory
would leave of that. Those two come from running the trace through a cache again, not from the board's
time: a line takes about as long to read each time, so compare the lines.
"""

import argparse
import re
import shutil
import struct
import subprocess
import sys
from array import array
from bisect import bisect_right
from collections import Counter, OrderedDict

CODE = 0x42000000
LINE = (1 << 24) - 1
CORE, IN_INTERRUPT, DATA, WRITE, MISS = (1 << bit for bit in range(24, 29))
BEGIN, END = 0x40000000, 0x80000000
TICKS_PER_MS = 240_000


class Functions:
    """The functions of an ELF file that run from flash."""

    def __init__(self, path):
        with open(path, "rb") as file:
            elf = file.read()
        if elf[:6] != b"\x7fELF\x01\x01":
            sys.exit(f"code.py: {path} isn't a 32-bit ELF file")
        at, = struct.unpack_from("<I", elf, 32)
        size, count = struct.unpack_from("<HH", elf, 46)
        sections = [struct.unpack_from("<10I", elf, at + size * i) for i in range(count)]
        found = {}
        for _, kind, _, _, start, length, link, _, _, each in sections:
            if kind != 2:
                continue
            names = sections[link][4]
            for i in range(start, start + length, each):
                name, address, bytes_, info = struct.unpack_from("<IIIB", elf, i)
                if info & 15 == 2 and bytes_ and address >= CODE:
                    end = elf.index(b"\0", names + name)
                    found[address] = (bytes_, elf[names + name:end].decode())
        self.starts = sorted(found)
        self.sizes = [found[start][0] for start in self.starts]
        self.names = self.demangled([found[start][1] for start in self.starts])

    @staticmethod
    def demangled(names):
        tool = next(filter(None, map(shutil.which, ("rustfilt", "c++filt"))), None)
        if tool:
            made = subprocess.run([tool], input="\n".join(names), capture_output=True, text=True)
            lines = made.stdout.splitlines()
            names = lines if len(lines) == len(names) else names
        return [re.sub(r"::h[0-9a-f]{16}$", "", name) for name in names]

    def of_line(self, line, line_bytes):
        """Those with some of the line. Small ones share it."""
        at = CODE + line * line_bytes
        i = max(bisect_right(self.starts, at) - 1, 0)
        while i < len(self.starts) and self.starts[i] < at + line_bytes:
            if self.starts[i] + self.sizes[i] > at:
                yield i
            i += 1


def stretches(path):
    """Each stretch: its ticks, and the words between."""
    words = array("I")
    with open(path, "rb") as file:
        words.frombytes(file.read())
    if sys.byteorder == "big":
        words.byteswap()
    begin = None
    i = 0
    while i < len(words):
        # What follows a mark is a time, which can look like anything.
        if words[i] == BEGIN:
            begin = (i + 2, words[i + 1])
            i += 2
        elif words[i] == END:
            if begin:
                start, since = begin
                yield (words[i + 1] - since) % (1 << 32), words[start:i]
            begin = None
            i += 2
        else:
            i += 1


def without_repeats(lines, sets):
    """Without the uses of a line that was the last one of its set to be used, which change nothing."""
    last = [None] * sets
    kept = array("I")
    for line in lines:
        if last[line % sets] != line:
            last[line % sets] = line
            kept.append(line)
    return kept


def read_again(lines, kb, ways, line_bytes, internal=frozenset(), policy="first"):
    """How many lines a cache of this size reads, after it has seen it all once: as in each frame but the
    first. The line that goes is the one that came first, or that wasn't used for the longest."""
    sets = [OrderedDict() for _ in range(kb * 1024 // line_bytes // ways)]
    count = 0
    lines = without_repeats((line for line in lines if line not in internal), len(sets))
    for is_counted in (False, True):
        for line in lines:
            one = sets[line % len(sets)]
            if line in one:
                if policy == "unused":
                    one.move_to_end(line)
                continue
            count += is_counted
            if len(one) == ways:
                one.popitem(last=False)
            one[line] = True
    return count


def report(number, ticks, words, functions, options):
    size = options.line
    code = array("I", (word & LINE for word in words if not word & DATA))
    missed = Counter(word & LINE for word in words if word & MISS and not word & DATA)
    data = Counter(bool(word & WRITE) for word in words if word & MISS and word & DATA)
    used = set(code)
    print(f"stretch {number}: {ticks / TICKS_PER_MS:.1f} ms")
    if not used:
        print("  no code from flash")
        return
    print(f"  runs through {len(used) * size / 1024:.0f} KB of code, in {len(used)} lines")
    print(f"  reads {missed.total()} lines of code and {data.total()} of data")

    by_function = Counter()
    kb_of = Counter()
    for line in used:
        users = list(functions.of_line(line, size)) or [None]
        for i in users:
            by_function[i] += missed[line] / len(users)
            kb_of[i] += size / 1024 / len(users)
    print(f"  {'lines read':>10} {'KB it runs':>10} {'KB it has':>9}  function")
    for i, count in by_function.most_common(options.top):
        name, whole = ("?", 0) if i is None else (functions.names[i], functions.sizes[i])
        print(f"  {count:10.0f} {kb_of[i]:10.1f} {whole / 1024:9.1f}  {name[:110]}")

    def again(kb, internal=frozenset()):
        return read_again(code, kb, options.ways, size, internal, options.policy)

    now = again(options.kb)
    print(f"  over and over: {now} lines with {options.kb} KB")
    for kb in options.what_if:
        if kb > options.kb:
            print(f"    with a cache of {kb} KB: {again(kb)}")
    order = [i for i, count in sorted(by_function.items(), key=lambda of: -of[1] / kb_of[of[0]])
             if i is not None and count]
    for kb in options.internal:
        left, moved = kb * 1024, set()
        for i in order:
            if functions.sizes[i] <= left:
                left -= functions.sizes[i]
                moved.add(i)
        lines_moved = {line for line in used
                       if (users := set(functions.of_line(line, size))) and users <= moved}
        print(f"    with {len(moved)} functions, {kb - left / 1024:.0f} KB, in internal memory:"
              f" {again(options.kb, lines_moved)}")


def main():
    def numbers(text):
        return [int(number) for number in text.split(",") if number]

    about = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    about.add_argument("trace")
    about.add_argument("firmware", help="the ELF file that ran")
    about.add_argument("--stretch", type=int, action="append", metavar="N",
                       help="only this one, from 1 or, from the end, from -1")
    about.add_argument("--top", type=int, default=20, metavar="N", help="functions (%(default)s)")
    about.add_argument("--kb", type=int, default=32, help="the code cache (%(default)s)")
    about.add_argument("--ways", type=int, default=8, help="its ways (%(default)s)")
    about.add_argument("--line", type=int, default=32, help="the bytes of its lines (%(default)s)")
    about.add_argument("--policy", choices=["first", "unused"], default="first",
                       help="which line goes: the one that came first, or that was unused for longest")
    about.add_argument("--what-if", type=numbers, default=[64, 128], metavar="KB,KB",
                       help="other sizes of cache")
    about.add_argument("--internal", type=numbers, default=[8, 16, 32], metavar="KB,KB",
                       help="how much internal memory for functions")
    options = about.parse_args()
    functions = Functions(options.firmware)
    found = list(stretches(options.trace))
    wanted = {n if n > 0 else len(found) + 1 + n for n in options.stretch or range(1, len(found) + 1)}
    for number, (ticks, words) in enumerate(found, 1):
        if number in wanted:
            report(number, ticks, words, functions, options)


if __name__ == "__main__":
    main()
