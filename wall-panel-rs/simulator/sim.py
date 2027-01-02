#!/usr/bin/env python3
"""Runs a firmware for the ESP32-S3-Touch-LCD-7 at the board's own pace, on this computer.

  sim.py FIRMWARE                       in a window: the mouse is a finger, and the log comes out here
  sim.py FIRMWARE --do "STEP; STEP"     the steps one after the other, without a window, then the end

FIRMWARE is an ELF file, which needs espflash, or an image of the whole flash. The steps:

  wait SECONDS            of the board's time
  until TEXT              until a line of the log has it
  shot FILE.png           the screen
  tap X Y                 a finger, for a tenth of a second
  swipe X Y X Y [SECONDS] a finger that moves
  drag X Y X Y [SECONDS]  the same, but it stays down
  up                      until it goes up
  glitches                what annoyed on the screen so far, with --glitches
  pace                    how the time went: the board's, this computer's, the caches, the screen

--device is a file, or the name of one in devices/, with what a board has. --set changes how long
something takes or what a cache is like, on top of that: "--set code_cache_kb=64" is a chip that there
isn't. The names and what they are now are in target/xtensa/timing.c of the patch.
"""

import argparse
import json
import os
import re
import shutil
import signal
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import zlib
from pathlib import Path

HERE = Path(__file__).resolve().parent
DEVICE = "esp32s3-touch-lcd-7"


def fail(message):
    sys.exit(f"sim.py: {message}")


class Device:
    """What a board has. The size and pace of its screen are the firmware's to set."""

    KEYS = {"about", "screen", "flash_mb", "psram_mb", "timing"}

    def __init__(self, given):
        path = Path(given) if given.endswith(".json") else HERE / "devices" / f"{given}.json"
        try:
            device = json.loads(path.read_text())
            if odd := set(device) - self.KEYS:
                fail(f"{path}: nothing is called {', '.join(sorted(odd))}")
            self.width, self.height = device["screen"]
            self.flash_mb = device["flash_mb"]
            self.psram_mb = device["psram_mb"]
            self.timing = dict(device.get("timing", {}))
        except OSError as error:
            fail(f"no such device: {error}")
        except (KeyError, TypeError, ValueError) as error:
            fail(f"{path} isn't a device: {error!r}")
        if self.flash_mb not in (2, 4, 8, 16):
            fail(f"{path}: the flash can have 2, 4, 8 or 16 MB")
        if self.psram_mb not in (2, 4, 8, 16, 32):
            fail(f"{path}: the PSRAM can have 2, 4, 8, 16 or 32 MB")

    def set(self, pair):
        name, is_there, value = pair.partition("=")
        # Only this can be less than nothing: a picture that starts sooner than on paper.
        number = value.removeprefix("-") if name == "picture_late_us" else value
        if not is_there or not number.isdigit():
            fail(f"--set {pair}: write it as name=number")
        self.timing[name] = int(value)


def flash_image(firmware, folder, megabytes):
    """A copy of the firmware as the flash it runs from, which the firmware may write to."""
    image = folder / "flash.bin"
    with open(firmware, "rb") as file:
        is_elf = file.read(4) == b"\x7fELF"
    if is_elf:
        espflash = shutil.which("espflash") or fail("an ELF file needs espflash")
        command = [espflash, "save-image", "--chip", "esp32s3", "--flash-size", f"{megabytes}mb",
                   "--merge"]
        made = subprocess.run([*command, str(firmware), str(image)], capture_output=True, text=True)
        if made.returncode:
            fail(made.stderr.strip() or "espflash failed")
    else:
        shutil.copyfile(firmware, image)
    size = image.stat().st_size
    flash = megabytes * 1024 * 1024
    if size > flash:
        fail(f"the image is {size} bytes, and the board's flash {flash}")
    with open(image, "ab") as file:
        file.write(b"\xff" * (flash - size))
    return image


class Log:
    """The firmware's USB serial port, a line at a time."""

    def __init__(self, stream, is_quiet, save):
        self.lines = []
        self.changed = threading.Condition()
        self.is_over = False
        self.looked = 0
        self.glitches = []
        self.reader = threading.Thread(target=self.read, args=(stream, is_quiet, save), daemon=True)
        self.reader.start()

    def read(self, stream, is_quiet, save):
        for raw in stream:
            line = re.sub(r"\x1b\[[0-9;]*m", "", raw.decode(errors="replace")).rstrip()
            if not is_quiet:
                print(line, flush=True)
            if save:
                save.write(line + "\n")
                save.flush()
            with self.changed:
                self.lines.append(line)
                if "glitch: " in line:
                    self.glitches.append(line.partition("glitch: ")[2])
                self.changed.notify_all()
        with self.changed:
            self.is_over = True
            self.changed.notify_all()

    def found(self):
        """Whether the firmware looks for glitches, and those so far."""
        with self.changed:
            return any("glitches: looking for them" in line for line in self.lines), list(self.glitches)

    def until(self, text, seconds):
        end = time.monotonic() + seconds
        with self.changed:
            while True:
                for index in range(self.looked, len(self.lines)):
                    if text in self.lines[index]:
                        self.looked = index + 1
                        return
                if self.is_over:
                    fail(f"the simulator ended before {text!r}")
                if not self.changed.wait(max(0, end - time.monotonic())):
                    fail(f"no {text!r} in {seconds} s")


class Board:
    def __init__(self, path, is_fast, device):
        self.is_fast = is_fast
        self.device = device
        self.last = 0, 0
        self.socket = socket.socket(socket.AF_UNIX)
        for _ in range(100):
            try:
                self.socket.connect(str(path))
                break
            except OSError:
                time.sleep(0.05)
        else:
            fail("the simulator didn't start")
        self.file = self.socket.makefile("rw")
        self.file.readline()
        self.ask("qmp_capabilities")

    def ask(self, command, **arguments):
        self.file.write(json.dumps({"execute": command, "arguments": arguments}) + "\n")
        self.file.flush()
        while line := self.file.readline():
            answer = json.loads(line)
            if "error" in answer:
                fail(answer["error"]["desc"])
            if "return" in answer:
                return answer["return"]
        fail("the simulator is gone")

    def pace(self):
        return self.ask("human-monitor-command", **{"command-line": "info pace"}).strip()

    def seconds(self):
        return float(re.search(r"board ([\d.]+) s", self.pace()).group(1))

    def wait(self, seconds):
        """The board's seconds. They are longer than this computer's when it can't keep up, and
        shorter with --fast, so that needs to look often to not miss the end by much."""
        end = self.seconds() + seconds
        while (left := end - self.seconds()) > 0:
            time.sleep(max(left / 20, 0.0005) if self.is_fast else max(left, 0.002))

    def finger(self, x, y, is_down=None):
        def axis(name, value, size):
            at = round((min(max(value, 0), size - 1) + 0.5) * 32767 / size)
            return {"type": "abs", "data": {"axis": name, "value": at}}

        events = [axis("x", x, self.device.width), axis("y", y, self.device.height)]
        if is_down is not None:
            events.append({"type": "btn", "data": {"button": "left", "down": is_down}})
        self.ask("input-send-event", events=events)

    def drag(self, x, y, to_x, to_y, seconds):
        steps = max(1, round(seconds / 0.01))
        self.finger(x, y, True)
        for step in range(1, steps + 1):
            self.wait(seconds / steps)
            self.finger(x + (to_x - x) * step / steps, y + (to_y - y) * step / steps)
        self.last = to_x, to_y

    def up(self):
        self.finger(*self.last, False)
        self.wait(0.03)

    def swipe(self, x, y, to_x, to_y, seconds):
        self.drag(x, y, to_x, to_y, seconds)
        self.up()

    def shot(self, path):
        self.ask("screendump", filename=str(Path(path).resolve()), format="png")


def write_png(path, pixels, width):
    """The glass, RGB565, as a picture that anything can show."""
    rows = []
    for start in range(0, len(pixels), width * 2):
        row = bytearray(1)
        for low, high in zip(pixels[start:start + width * 2:2], pixels[start + 1:start + width * 2:2]):
            red, green, blue = high >> 3, (high & 7) << 3 | low >> 5, low & 31
            row += bytes((red << 3 | red >> 2, green << 2 | green >> 4, blue << 3 | blue >> 2))
        rows.append(bytes(row))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    size = struct.pack(">IIBBBBB", width, len(rows), 8, 2, 0, 0, 0)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", size)
                     + chunk(b"IDAT", zlib.compress(b"".join(rows))) + chunk(b"IEND", b""))


class Glitches:
    """What the simulator saw on the glass, and what the firmware says of its own pictures."""

    def __init__(self, folder, log, width):
        self.folder = folder
        self.log = log
        self.width = width

    def on_glass(self):
        try:
            lines = (self.folder / "glass.txt").read_text().splitlines()
        except FileNotFoundError:
            return None
        found = []
        for line in lines:
            ms, first, last, rows, down = line.split()
            what = f"{abs(int(down))} rows too {'low' if int(down) > 0 else 'high'}"
            what = what if int(down) else "something else"
            found.append(f"for one refresh, {rows} rows from {first} to {last} were {what}, until {ms} ms")
        return found

    def say(self):
        """Prints all there were so far, and returns how many."""
        glass = self.on_glass()
        if glass is None:
            print("the glass: nothing to see, as the screen never ran or the simulator is from before "
                  "this: run build.sh", flush=True)
        else:
            print(f"the glass: {len(glass)} glitches", flush=True)
            for glitch in glass:
                print(f"  {glitch}", flush=True)
        looks, drawn = self.log.found()
        if looks:
            print(f"the pictures: {len(drawn)} glitches", flush=True)
            for glitch in drawn:
                print(f"  {glitch}", flush=True)
        else:
            print("the pictures: this firmware doesn't look for glitches in them, as it was built without "
                  "--features glitches", flush=True)
        return len(glass or []) + len(drawn)

    def save(self, to):
        """The glass before and during the first of those on it."""
        to.mkdir(parents=True, exist_ok=True)
        for picture in sorted(self.folder.glob("glass-*.rgb565")):
            write_png(to / f"{picture.stem}.png", picture.read_bytes(), self.width)


def do(board, log, glitches, steps, patience):
    for step in filter(None, (step.strip() for step in steps.split(";"))):
        name, _, rest = step.partition(" ")
        words = rest.split()
        try:
            if name == "wait":
                board.wait(float(rest))
            elif name == "until":
                log.until(rest.strip(), patience)
            elif name == "shot":
                board.shot(rest.strip())
            elif name == "tap":
                x, y = map(float, words)
                board.swipe(x, y, x, y, 0.1)
            elif name in ("swipe", "drag"):
                x, y, to_x, to_y, *seconds = map(float, words)
                move = board.swipe if name == "swipe" else board.drag
                move(x, y, to_x, to_y, *(seconds or [0.3]))
            elif name == "up":
                board.up()
            elif name == "glitches":
                if not glitches:
                    fail("the step glitches needs --glitches")
                glitches.say()
            elif name == "pace":
                print(board.pace(), flush=True)
            else:
                fail(f"no step is called {name!r}")
        except ValueError:
            fail(f"{step!r} isn't how that step is written")


def main():
    about = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    about.add_argument("firmware", type=Path)
    about.add_argument("--do", metavar="STEPS", help="steps, with ; between them")
    about.add_argument("--fast", action="store_true",
                       help="don't wait for the clock: as fast as this computer can, in the same board time")
    about.add_argument("--device", default=DEVICE, help="which board (%(default)s)")
    about.add_argument("--set", action="append", default=[], metavar="NAME=NUMBER",
                       help="another time or cache than the device's")
    about.add_argument("--trace", type=Path, metavar="FILE",
                       help="write what the caches are asked for while the firmware counts, for code.py")
    about.add_argument("--flash", type=Path, metavar="FILE",
                       help="keep the flash in FILE. If it's there, the firmware starts from that,\n"
                            "with what an earlier run wrote; delete it for a new one")
    about.add_argument("--display", help="QEMU's -display (gtk, sdl, vnc=:1...)")
    about.add_argument("--quiet", action="store_true", help="no log")
    about.add_argument("--log", type=argparse.FileType("w"), metavar="FILE", help="save the log")
    about.add_argument("--patience", type=float, default=60, metavar="SECONDS",
                       help="how long `until` waits (%(default)s)")
    about.add_argument("--glitches", action="store_true",
                       help="at the end, say what annoyed on the screen, and fail if anything did")
    about.add_argument("--pictures", type=Path, metavar="FOLDER",
                       help="with --glitches: save the glass before and during the first 20 on it")
    about.add_argument("--net", action="store_true",
                       help="an Ethernet port (OpenCores, at 0x600CD000) on this computer's network")
    about.add_argument("--gdb", action="store_true", help="wait for gdb on port 1234")
    about.add_argument("--qemu", default=os.environ.get("ESP32_QEMU"), help="the simulator's program")
    options = about.parse_args()

    qemu = options.qemu or HERE / "build" / "bin" / "qemu-system-xtensa"
    if not Path(qemu).exists():
        fail(f"{qemu} isn't there: run {HERE / 'build.sh'} first")
    device = Device(options.device)
    for pair in options.set:
        device.set(pair)
    environment = dict(os.environ)
    # What the environment has goes last, so that it wins.
    timing = [f"{name}={value}" for name, value in device.timing.items()]
    timing += filter(None, [environment.get("ESP32_TIMING")])
    if timing:
        environment["ESP32_TIMING"] = ",".join(timing)
    if options.trace:
        environment["ESP32_TRACE"] = str(options.trace.resolve())
    with tempfile.TemporaryDirectory(prefix="esp32-sim-") as folder:
        folder = Path(folder)
        if options.glitches:
            environment["ESP32_GLASS"] = str(folder)
        if options.flash and options.flash.exists():
            image = options.flash.resolve()
        else:
            image = flash_image(options.firmware, folder, device.flash_mb)
            if options.flash:
                image = Path(shutil.move(image, options.flash)).resolve()
        command = [
            str(qemu), "-machine", "esp32s3", "-m", f"{device.psram_mb}M",
            "-global", f"gt911.width={device.width}", "-global", f"gt911.height={device.height}",
            "-icount", "shift=0,cycles=on" + (",pace=off" if options.fast else ""),
            "-drive", f"file={image},if=mtd,format=raw",
            "-D", str(folder / "qemu.log"), "-monitor", "none", "-qmp", f"unix:{folder / 'qmp'},server=on,wait=off",
            "-serial", "null", "-serial", "null", "-serial", "null", "-serial", "file:/dev/stdout",
        ]
        if options.display or options.do:
            command += ["-display", options.display or "none"]
        command += ["-nic", "user,model=open_eth" if options.net else "none"]
        if options.gdb:
            command += ["-s", "-S"]
        qemu_run = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                    env=environment)
        signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))
        try:
            log = Log(qemu_run.stdout, options.quiet, options.log)
            glitches = Glitches(folder, log, device.width) if options.glitches else None
            board = Board(folder / "qmp", options.fast, device)
            if options.do:
                do(board, log, glitches, options.do, options.patience)
                if glitches and log.found()[0]:
                    # The firmware says what was wrong once the screen has come to rest.
                    board.wait(1)
                board.ask("quit")
            else:
                qemu_run.wait()
        except KeyboardInterrupt:
            pass
        finally:
            qemu_run.kill()
            qemu_run.wait()
        if glitches:
            # What it printed last may still be on its way.
            log.reader.join(5)
            if options.pictures:
                glitches.save(options.pictures)
            if glitches.say():
                sys.exit(1)


if __name__ == "__main__":
    main()
