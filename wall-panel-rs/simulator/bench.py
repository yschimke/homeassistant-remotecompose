#!/usr/bin/env python3
"""Times a firmware's drawing, case by case, in the simulator.

  bench.py wall-panel.elf --save now.json          a table, and its figures in a file
  bench.py wall-panel.elf --against before.json    the same, next to an earlier run's
  bench.py --log panel.log --against before.json   from a log that is already there

The firmware is one with the feature `bench-at-start`, which draws the cases of `src/cases.rs` and logs a
line for each. `again` is the median frame, `cold` one with no code in the cache, `first` the first.
Times are in ms. `code` is what of it went to waiting for code. A `*` says that other pixels were drawn.
"""

import argparse
import json
import pathlib
import re
import subprocess
import sys
import tempfile

LINE = re.compile(r"\bcase (\S+) (first|cold|again|then) (.*)$")
FIELD = re.compile(r"(\w+)=(\w+)")


def read(log: str) -> dict:
    """The figures of each case, by its name and then the kind of frame."""
    cases = {}
    for line in log.splitlines():
        if not (found := LINE.search(line)):
            continue
        name, kind, rest = found.groups()
        fields = {k: v if k == "sum" else int(v) for k, v in FIELD.findall(rest)}
        cases.setdefault(name, {})[kind] = fields
    return cases


def run(args) -> str:
    """The log of the firmware, up to the end of the cases."""
    here = pathlib.Path(__file__).parent
    with tempfile.TemporaryDirectory() as folder:
        log = pathlib.Path(folder, "log")
        command = [sys.executable, "-B", here / "sim.py", args.firmware, "--quiet", "--log", log]
        command += ["--patience", str(args.patience), "--do", "until cases: end"]
        command += [] if args.clock else ["--fast"]
        for change in args.set:
            command += ["--set", change]
        if args.trace:
            command += ["--trace", args.trace]
        if args.qemu:
            command += ["--qemu", args.qemu]
        done = subprocess.run(command, check=False)
        text = log.read_text(errors="replace") if log.exists() else ""
    if done.returncode or "cases: end" not in text:
        sys.exit("bench.py: the cases didn't end. The log's last lines:\n" + "\n".join(text.splitlines()[-15:]))
    return text


def ms(value) -> str:
    return "" if value is None else f"{value / 1000:.1f}"


def table(cases: dict, before: dict) -> str:
    head = ["case", "again", "code", "data", "area", "cold", "first"]
    if before:
        head += ["was", "change"]
    rows = [head]
    for name, kinds in cases.items():
        again = kinds.get("again") or {}
        shown = again or kinds.get("first") or {}
        get = lambda kind: (kinds.get(kind) or {}).get("us")
        area = shown.get("pixels")
        row = [name, ms(again.get("us")), ms(shown.get("code")), ms(shown.get("data"))]
        row += ["" if area is None else f"{area / 3840:.0f}%", ms(get("cold")), ms(get("first"))]
        if before:
            old = before.get(name) or {}
            old = old.get("again" if again else "first") or {}
            was, now = old.get("us"), shown.get("us")
            row += [ms(was), f"{100 * (now - was) / was:+.0f}%" if was and now is not None else "new"]
            if old and old.get("sum") != shown.get("sum"):
                row[-1] += " *"
        rows.append(row)
    widths = [max(len(row[i]) for row in rows) for i in range(len(head))]
    lines = []
    for row in rows:
        cells = [row[0].ljust(widths[0])] + [c.rjust(w) for c, w in zip(row[1:], widths[1:])]
        lines.append("  ".join(cells).rstrip())
    gone = [name for name in before if name not in cases]
    if gone:
        lines.append("not in this run: " + ", ".join(gone))
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("firmware", nargs="?", help="an ELF file or an image of the flash")
    parser.add_argument("--log", help="read this log, and simulate nothing")
    parser.add_argument("--save", help="write the figures to this file, for a later --against")
    parser.add_argument("--against", help="the file of an earlier run")
    parser.add_argument("--set", action="append", default=[], metavar="NAME=NUMBER", help="as for sim.py")
    parser.add_argument("--trace", help="as for sim.py. Build with BENCH_ONLY=CASE, or it is large")
    parser.add_argument("--qemu", help="the simulator's program")
    parser.add_argument("--clock", action="store_true", help="keep to the clock")
    parser.add_argument("--patience", type=float, default=900, metavar="SECONDS")
    args = parser.parse_args()
    if bool(args.firmware) == bool(args.log):
        parser.error("either a firmware or --log")
    before = json.loads(pathlib.Path(args.against).read_text()) if args.against else {}
    text = pathlib.Path(args.log).read_text(errors="replace") if args.log else run(args)
    cases = read(text)
    if not cases:
        sys.exit("bench.py: no case in the log. Was the firmware built with bench-at-start?")
    if args.save:
        pathlib.Path(args.save).write_text(json.dumps(cases, indent=1) + "\n")
    print(table(cases, before))


if __name__ == "__main__":
    main()
