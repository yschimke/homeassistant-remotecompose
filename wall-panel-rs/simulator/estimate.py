#!/usr/bin/env python3
"""Guesses how fast other chips would draw the panel's screens, to choose hardware by. Not exact.

  estimate.py wall-panel.elf --save runs      times the firmware with each chip's memory, then estimates
  estimate.py --runs runs                     estimates again from those, after a change to chips.json

The firmware is one with the feature `bench-at-start`, as for bench.py. It stays ESP32-S3 code: the
simulator runs it with the memory and caches of the other chip. This script then makes what isn't waiting
for memory quicker or slower by the processor, scales what draws pixels to the other screen, and takes off
what graphics hardware could do. `chips.json` has the chips, and says which of its numbers are guesses.

Each time is from the best case to the worst, in ms. The worst has the slower memory of the two that a board
names and the least help from graphics hardware. `memory and CPU` is without any graphics hardware, which is
what the player does today.
"""

import argparse
import concurrent.futures
import json
import pathlib
import statistics
import subprocess
import sys

HERE = pathlib.Path(__file__).parent
S3_MHZ, S3_CORE, S3_PIXELS = 240, 2.77, 800 * 480
# The parts of a frame that take longer on a screen with more pixels.
DRAWS = ("clear", "round", "straight", "paths", "text", "bitmaps")
# Setting graphics hardware up for less than this isn't worth it.
FEW_PIXELS = 5000
KINDS = {"whole screen": "whole/", "one reading": "reading/", "moving": ""}
MOVING = ("spinner", "spinner-in-cards", "progress", "number", "clock", "slider", "type-in-document")


def estimate(frame: dict, gain: float, scale: float, saves: dict) -> float:
    """The time of a frame in microseconds: `frame` is from bench.py, with the chip's memory."""
    waits = frame["code"] + frame["data"]
    took = (frame["us"] - waits) / gain + waits
    drawing = sum(frame[part] for part in DRAWS) / frame["us"]
    saved = 0.0
    if frame["pixels"] >= FEW_PIXELS:
        saved = sum(frame[part] * saves.get(part, 0) for part in DRAWS) / frame["us"]
    # A changed reading is as large a part of any screen.
    return took * (1 - drawing + (drawing - saved) * scale)


def typical(cases: dict, kind: str, *how) -> float:
    """The mean over the cases of a kind, in milliseconds."""
    begins = KINDS[kind]
    names = [name for name in cases if name.startswith(begins)] if begins else MOVING
    return statistics.mean(estimate(cases[name]["again"], *how) for name in names) / 1000


def board(chips: dict, runs: dict, about: dict) -> dict:
    """The best and worst time of each kind, and the same without graphics hardware."""
    gain = about["mhz"] * about["core"] / (S3_MHZ * S3_CORE)
    scale = about["screen"][0] * about["screen"][1] / S3_PIXELS
    hardware = chips["graphics"][about["graphics"]]
    slow, fast = about["memory"]
    found = {}
    for kind in KINDS:
        ends = {}
        for end, memory, which in (("best", fast, 1), ("worst", slow, 0)):
            saves = {part: share[which] for part, share in hardware.items()}
            ends[end] = typical(runs[memory], kind, gain, scale, saves)
            ends[end + " plain"] = typical(runs[memory], kind, gain, scale, {})
        found[kind] = ends
    return found


def span(ends: dict, more: str = "") -> str:
    best, worst = round(ends["best" + more]), round(ends["worst" + more])
    return f"{best}" if best == worst else f"{best}-{worst}"


def table(chips: dict, runs: dict) -> str:
    rows = [["board", "MHz", "graphics", "whole screen", "memory and CPU", "one reading", "moving"]]
    for about in chips["boards"]:
        found = board(chips, runs, about)
        whole = found["whole screen"]
        rows.append([about["name"], str(about["mhz"]), about["graphics"], span(whole), span(whole, " plain"),
                     span(found["one reading"]), span(found["moving"])])
    widths = [max(len(row[i]) for row in rows) for i in range(len(rows[0]))]
    return "\n".join("  ".join(cell.ljust(width) for cell, width in zip(row, widths)).rstrip() for row in rows)


def measure(firmware: str, memory: dict, file: pathlib.Path):
    """Times all cases with a memory, into `file`."""
    command = [sys.executable, "-B", HERE / "bench.py", firmware, "--save", file]
    for name, value in memory["set"].items():
        command += ["--set", f"{name}={value}"]
    done = subprocess.run(command, check=False, capture_output=True, text=True)
    if done.returncode:
        raise RuntimeError(f"{file.stem}: {done.stderr.strip()}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("firmware", nargs="?", help="an ELF file or an image of the flash")
    parser.add_argument("--save", help="the folder for the times, with a firmware")
    parser.add_argument("--runs", help="use the times in this folder, and simulate nothing")
    parser.add_argument("--chips", default=HERE / "chips.json", help="the chips, if not chips.json")
    parser.add_argument("--jobs", type=int, default=2, help="how many simulators run at a time")
    args = parser.parse_args()
    if bool(args.firmware) == bool(args.runs) or bool(args.firmware) != bool(args.save):
        parser.error("either a firmware with --save, or --runs")
    chips = json.loads(pathlib.Path(args.chips).read_text())
    folder = pathlib.Path(args.save or args.runs)
    if args.firmware:
        folder.mkdir(parents=True, exist_ok=True)
        with concurrent.futures.ThreadPoolExecutor(args.jobs) as pool:
            jobs = [pool.submit(measure, args.firmware, memory, folder / f"{name}.json")
                    for name, memory in chips["memories"].items()]
            try:
                for job in jobs:
                    job.result()
            except RuntimeError as error:
                sys.exit(f"estimate.py: {error}")
    runs = {}
    for name in chips["memories"]:
        file = folder / f"{name}.json"
        if not file.exists():
            sys.exit(f"estimate.py: there is no {file}. Give the firmware to make it.")
        runs[name] = json.loads(file.read_text())
    print(table(chips, runs))


if __name__ == "__main__":
    main()
