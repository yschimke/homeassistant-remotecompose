#!/usr/bin/env python3
"""Looks after a wall panel over the network. Python's standard library only.

    panel.py <address> <key file> status
    panel.py <address> <key file> log
    panel.py <address> <key file> report <folder>
    panel.py <address> <key file> snapshot <file.png>
    panel.py <address> <key file> page 1 | page -1 | dashboard <url_path> | tap <x> <y>
    panel.py <address> <key file> restart [safe]
    panel.py <address> <key file> rehearse <image> | update <image>
    panel.py <address> <key file> soak <minutes>
    panel.py <address> <key file> bench
    panel.py <address> <key file> tour <folder>
    panel.py crash <folder>

<address> is the panel's name or address. <key file> is the shell file with PANEL_KEY that the
image was built with. It says what went wrong and fails if anything did.

`report` saves the log, the status and the screen in a new folder inside <folder>. Do that first
when something is wrong: another restart loses the log of the run that failed.

`bench` times how each screen is drawn, on an image built with PANEL_BENCH=yes: all of it, with its
pixels thrown away, and what a changed number or light redraws, each with the player's old arcs and
its new ones. For a number or light, the time is of each frame until it is still again.

`tour` shows every screen of the dashboard once, from the one that is on. It saves each as a PNG in
<folder>, and prints how long it took to draw, the memory left, and what went wrong.

`log` is what the last run and this one printed. `crash` reads that from its standard input, and
says which functions the addresses in it are in. <folder> is where image.sh left the builds' ELF
files. It needs xtensa-esp32s3-elf-addr2line, on the PATH or named by $ADDR2LINE.
"""
import hashlib
import http.client
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import time
import zlib
from pathlib import Path

PORT = 8080
# A start, with Wi-Fi.
START_S = 90
# A build on trial restarts by itself after five minutes.
TRIAL_S = 330


# Timing one screen.
BENCH_S = 180

# More screens than any dashboard has, and how long one may take to show.
TOUR_MAX = 200
SHOWN_S = 20

# How long both of its connections may be taken.
BUSY_S = 20
# What is sent or read at a time.
PIECE = 4096
# Less than this comes too fast to tell of.
LARGE = 100_000


class Failure(Exception):
    """What to tell whoever runs this."""


class Panel:
    def __init__(self, address, key, pause=2):
        host, _, port = address.partition(":")
        self.host, self.port, self.key, self.pause = host, int(port or PORT), key, pause

    def ask(self, method, path, body=None, headers=None, timeout=30):
        """The body of the answer. Raises OSError or HTTPException if there is none."""
        connection = self.connect(timeout)
        try:
            try:
                connection.request(method, path, body, {"X-Panel-Key": self.key, **(headers or {})})
            except (BrokenPipeError, ConnectionResetError):
                pass  # It may have said why before it closed.
            answer = connection.getresponse()
            size = int(answer.headers.get("Content-Length") or 0)
            data = b"".join(progress(iter(lambda: answer.read(PIECE), b""), size))
        finally:
            connection.close()
        if answer.status != 200:
            try:
                why = json.loads(data)["message"]
            except (ValueError, KeyError):
                why = f"{answer.status} {answer.reason}"
            raise Failure(why)
        return data

    def connect(self, timeout):
        """A connection. The panel takes two at a time, so a refused one may just be early."""
        until = time.monotonic() + BUSY_S
        while True:
            connection = http.client.HTTPConnection(self.host, self.port, timeout=timeout)
            try:
                connection.connect()
                return connection
            except ConnectionRefusedError:
                if time.monotonic() > until:
                    raise
                time.sleep(self.pause / 4)

    def status(self):
        return json.loads(self.ask("GET", "/status", timeout=10))

    def tell(self, path):
        return json.loads(self.ask("POST", path, b""))["message"]

    def wait(self, is_there, seconds):
        """The first status that [is_there] likes, or the last one, or None."""
        until, last = time.monotonic() + seconds, None
        while time.monotonic() < until:
            try:
                last = self.status()
                if is_there(last):
                    return last
            except (OSError, http.client.HTTPException, ValueError):
                pass
            time.sleep(self.pause)
        return last

    def snapshot(self):
        """The screen as a PNG."""
        try:
            return png(*unpack(self.ask("GET", "/snapshot.runs")))
        except Failure as failure:
            if "404" not in str(failure):
                raise
        # From before there was that.
        return png(*read_bmp(self.ask("GET", "/snapshot.bmp")))

    def restart(self, mode):
        self.tell("/restart?safe=1" if mode == "safe" else "/restart")
        time.sleep(self.pause)
        status = self.wait(lambda s: s["mode"] == mode, START_S)
        if not status or status["mode"] != mode:
            raise Failure(f"the panel didn't come back in {mode} mode")
        return status

    def send(self, image, rehearse):
        if not self.status().get("takes_packed"):
            return self.post_image(image, "", image, rehearse)
        try:
            return self.post_image(zlib.compress(image, 9), f"&unpacked={len(image)}", image, rehearse)
        except Failure as failure:
            if "memory" not in str(failure):
                raise
            print(failure)
            return self.post_image(image, "", image, rehearse)

    def post_image(self, body, how, image, rehearse):
        digest = hashlib.sha256(image).hexdigest()
        path = f"/update?sha256={digest}{how}" + ("&rehearse=1" if rehearse else "")
        # In pieces, as the timeout is for each: with a weak signal, an image takes minutes.
        pieces = progress((body[at:at + PIECE] for at in range(0, len(body), PIECE)), len(body))
        headers = {"Content-Type": "application/octet-stream", "Content-Length": str(len(body))}
        data = self.ask("POST", path, pieces, headers, 60)
        return json.loads(data)["message"]

    def update(self, image):
        # A look confirms a build that is on trial, and the panel takes no update before that.
        self.status()
        before = self.status()
        if before["on_trial"]:
            raise Failure("the build on the panel is on trial until its screen has worked for three minutes")
        print("rehearsal:", self.send(image, rehearse=True))
        if before["mode"] != "safe":
            self.restart("safe")
        print("update:", self.send(image, rehearse=False))
        time.sleep(self.pause)
        # Each look can confirm it, so the one after tells. That takes three minutes of a screen that works.
        told = None

        def is_confirmed(status):
            nonlocal told
            now = f"{status['version']} answers, on trial: {status['on_trial']}"
            if now != told:
                told = now
                print(now, flush=True)
            return status["mode"] == "normal" and not status["on_trial"]

        after = self.wait(is_confirmed, TRIAL_S + START_S)
        if not after:
            raise Failure("the panel hasn't answered since the update")
        if after["slot"] == before["slot"]:
            raise Failure(f"the panel went back to the build before: {after['last_stop']}")
        if after["on_trial"]:
            raise Failure("the new build runs, but isn't confirmed")
        print(f"confirmed: {after['version']} in slot {after['slot']}")


def progress(pieces, size):
    """The pieces, telling every five seconds how far a large lot of them has got."""
    began = told = time.monotonic()
    done = 0
    for piece in pieces:
        yield piece
        done += len(piece)
        now = time.monotonic()
        if size > LARGE and (now - told > 5 or done == size):
            told = now
            speed = done / max(now - began, 0.001)
            left = (size - done) / speed
            print(f"{done * 100 // size}% of {size // 1000} KB, {speed / 1000:.1f} KB/s,"
                  f" {left:.0f} s left", file=sys.stderr, flush=True)


def unpack(runs):
    """The width, height and RGB565 pixels of what the panel packed."""
    if runs[:4] != b"RUNS":
        raise Failure("that isn't a packed frame")
    width, height = struct.unpack_from("<HH", runs, 4)
    words = struct.unpack_from(f"<{(len(runs) - 8) // 2}H", runs, 8)
    pixels, at = [], 0
    while at < len(words):
        count = words[at] & 0x7FFF
        if words[at] & 0x8000:
            pixels += words[at + 1:at + 2] * count
            at += 2
        else:
            pixels += words[at + 1:at + 1 + count]
            at += 1 + count
    if len(pixels) != width * height:
        raise Failure("the packed frame has the wrong size")
    return width, height, pixels


def read_bmp(bmp):
    """The same of its top-down RGB565 BMP."""
    if bmp[:2] != b"BM":
        raise Failure("that isn't a BMP")
    start, = struct.unpack_from("<I", bmp, 10)
    width, height = struct.unpack_from("<ii", bmp, 18)
    return width, -height, struct.unpack_from(f"<{width * -height}H", bmp, start)


def png(width, height, pixels):
    """RGB565 pixels as a PNG."""
    wide = [bytes(((p >> 11) * 255 // 31, (p >> 5 & 63) * 255 // 63, (p & 31) * 255 // 31))
            for p in range(1 << 16)]
    rows = b"".join(b"\0" + b"".join(wide[p] for p in pixels[y * width:(y + 1) * width])
                    for y in range(height))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    head = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", head) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


def soak(panel, minutes, pause=2):
    """Pages round for a while, and returns what was wrong."""
    first = panel.status()
    if first["mode"] != "normal":
        raise Failure("the panel is in safe mode")
    wrong, seen, unanswered, restarts = {}, [], 0, 0
    uptime, until = first["uptime_ms"], time.monotonic() + minutes * 60
    while time.monotonic() < until:
        try:
            panel.tell("/page?by=1")
            time.sleep(pause)
            now = panel.status()
        except (OSError, http.client.HTTPException, ValueError) as failure:
            unanswered += 1
            print(f"no answer: {failure}")
            time.sleep(pause)
            continue
        if now["uptime_ms"] < uptime:
            restarts += 1
            print(f"restarted: {now['last_stop'] or 'no reason kept'} {now['last_steps']}")
        uptime = now["uptime_ms"]
        for error in now["errors"]:
            wrong[f"{error['screen']}: {error['error']}"] = True
        if now["line"]:
            wrong[now["line"]] = True
        seen.append(now)
    if not seen:
        raise Failure("the panel never answered")

    # What is kept for a screen comes with its first showing, so compare from the second quarter.
    late = seen[len(seen) // 4:]
    for name in ("internal", "internal_largest", "psram", "psram_largest"):
        amounts = [s["memory"][name] for s in late if s["memory"][name] is not None] or [0]
        middle = len(amounts) // 2 or 1
        was, is_now = min(amounts[:middle]), min(amounts[middle:] or amounts)
        print(f"{name}: least {min(amounts)}, change {is_now - was:+}")
    if lowest := [s["memory"].get("internal_lowest") for s in seen if s["memory"].get("internal_lowest")]:
        print(f"internal, least at any moment: {min(lowest)}")
    if taken := seen[-1]["memory"].get("internal_taken"):
        print(f"internal, taken at once by the first core: {taken}")
    if stack := seen[-1].get("drawing_stack"):
        print(f"drawing stack: used {stack['most_used']} of {stack['size']}")
    for card in seen[-1].get("left_out", []):
        print(f"left out, for want of a design: {card['kind']} card {card['card']}")
    if home := seen[-1].get("home"):
        print(f"home: {home['step']}, {home['answers']} answers on {home['connections']} connections,"
              f" {home['failures']} failures{home['last_error'] and ', the last: ' + home['last_error']}")
    signals = [s["signal"] for s in seen if s["signal"] is not None]
    print(f"screens: {len({(s['dashboard'], s['screen']) for s in seen})}, turned {len(seen)} times")
    print(f"slowest frame: {max(s['slowest_draw_ms'] for s in seen)} ms")
    print(f"signal: {min(signals, default=None)} to {max(signals, default=None)} dBm,"
          f" links lost: {seen[-1]['links_lost'] - (0 if restarts else first['links_lost'])}")
    print(f"restarts: {restarts}, unanswered: {unanswered}")
    problems = list(wrong)
    if restarts:
        problems.append(f"{restarts} restarts")
    if unanswered:
        problems.append(f"{unanswered} requests without an answer")
    return problems


def timed(log):
    """The benches that ended in a log of this run: the lines of each."""
    found, lines = [], None
    for line in log.split("=== this run")[-1].splitlines():
        _, is_bench, line = line.partition("bench: ")
        if not is_bench:
            continue
        if line.startswith("begin "):
            lines = [line[len("begin "):]]
        elif lines is None:
            continue
        elif line == "end":
            found.append(lines)
            lines = None
        else:
            lines.append(line)
    return found


def bench(panel, pause=2):
    """Times every screen, and prints each when it's done."""
    seen = panel.status()
    for _ in range(seen["position"][1]):
        last = timed(panel.ask("GET", "/log").decode(errors="replace"))
        panel.tell("/bench")
        until = time.monotonic() + BENCH_S
        while True:
            time.sleep(pause)
            now = timed(panel.ask("GET", "/log").decode(errors="replace"))
            if now and now[-1:] != last[-1:]:
                break
            if time.monotonic() > until:
                raise Failure("the panel didn't finish in time")
        print("\n".join(now[-1]), end="\n\n")
        panel.tell("/page?by=1")
        time.sleep(pause)


def tour(panel, folder, pause=3):
    """Saves every screen, tells of each, and returns what was wrong."""
    place = Path(folder)
    place.mkdir(parents=True, exist_ok=True)
    problems, seen = [], set()
    now = panel.status()
    while now["screen"] not in seen and len(seen) < TOUR_MAX:
        screen = now["screen"]
        seen.add(screen)
        (place / f"{len(seen):02}.png").write_bytes(panel.snapshot())
        memory = now["memory"]
        print(f"{len(seen):02} {screen}: drawn in {now['last_draw_ms']} ms,"
              f" internal {memory['internal']}, least {memory.get('internal_lowest')},"
              f" psram {memory['psram']}", flush=True)
        wrong = [error["error"] for error in now["errors"] if error["screen"] == screen]
        problems += [f"{screen}: {error}" for error in wrong + [now["line"]] if error]
        frames = now["frames"]
        panel.tell("/page?by=1")
        time.sleep(pause)
        now = panel.wait(lambda s: s["screen"] not in ("", None, screen) and s["frames"] != frames, SHOWN_S)
        if not now or now["screen"] == screen:
            break
    print(f"{len(seen)} screens")
    return problems


def report(panel, folder):
    """Saves what the panel can say about itself, and returns where, and what it couldn't say."""
    place = Path(folder) / time.strftime("panel-%Y%m%d-%H%M%S")
    place.mkdir(parents=True)
    missing = []
    # The log first: it is what a restart takes away.
    for name, get in (("panel.log", lambda: panel.ask("GET", "/log")),
                      ("status.json", lambda: json.dumps(panel.status(), indent=1).encode()),
                      ("screen.png", panel.snapshot)):
        try:
            (place / name).write_bytes(get())
        except (Failure, OSError, http.client.HTTPException, ValueError) as failure:
            missing.append(f"{name}: {failure}")
    return place, missing


def addresses(line):
    """Of code, in a line of the log: from the stack, and from the registers of an exception."""
    for name, number in re.findall(r"\b(?:(PC|A0): (?=\d)|(?=0x4))(0x4[0-3][0-9a-f]{6}|\d+)", line):
        address = int(number, 0)
        if name == "A0":
            # The call before it, without how far the registers moved.
            address = (address & 0x3FFFFFFF | 0x40000000) - 3
        if 0x40000000 < address < 0x44000000:
            yield address


def explain(text, folder):
    """The log's lines, each with the functions of the addresses in it."""
    tool = os.environ.get("ADDR2LINE") or shutil.which("xtensa-esp32s3-elf-addr2line")
    elf = None
    for line in text.splitlines():
        yield line
        if found := re.match(r"=== \w+ run, build ([\w.+-]+)$", line):
            elf = Path(folder) / f"wall-panel-{found[1]}.elf"
            if not elf.exists():
                yield f"    ({elf.name} isn't in {folder})"
        elif elf and elf.exists() and (found := [hex(a) for a in addresses(line)]):
            if not tool:
                raise Failure("xtensa-esp32s3-elf-addr2line isn't on the PATH: set ADDR2LINE")
            names = subprocess.run([tool, "-pfiaCe", elf, *found], capture_output=True, text=True)
            if names.returncode:
                raise Failure(names.stderr.strip())
            yield from (f"    {name}" for name in names.stdout.splitlines())


def read_key(path):
    found = re.search(r"""^\s*(?:export\s+)?PANEL_KEY=["']?([^"'\s]+)""", Path(path).read_text(), re.M)
    if not found:
        raise Failure(f"{path} has no PANEL_KEY")
    return found[1]


def main(arguments):
    match arguments:
        case ["crash", folder]:
            print("\n".join(explain(sys.stdin.read(), folder)))
            return
        case [address, key_file, *command] if command:
            panel = Panel(address, read_key(key_file))
        case _:
            raise Failure(__doc__.strip())
    match command:
        case ["status"]:
            print(json.dumps(panel.status(), indent=1, ensure_ascii=False))
        case ["log"]:
            print(panel.ask("GET", "/log").decode(errors="replace"), end="")
        case ["report", folder]:
            place, missing = report(panel, folder)
            print(place)
            if missing:
                raise Failure("\n".join(missing))
        case ["snapshot", path]:
            Path(path).write_bytes(panel.snapshot())
        case ["page", ("1" | "-1") as by]:
            print(panel.tell(f"/page?by={by}"))
        case ["dashboard", path] if re.fullmatch(r"[\w-]+", path):
            print(panel.tell(f"/dashboard?path={path}"))
        case ["tap", x, y]:
            print(panel.tell(f"/tap?x={int(x)}&y={int(y)}"))
        case ["restart"]:
            print("up again, mode:", panel.restart("normal")["mode"])
        case ["restart", "safe"]:
            print("up again, mode:", panel.restart("safe")["mode"])
        case ["rehearse", image]:
            print(panel.send(Path(image).read_bytes(), rehearse=True))
        case ["update", image]:
            panel.update(Path(image).read_bytes())
        case ["bench"]:
            bench(panel)
        case ["tour", folder]:
            if problems := tour(panel, folder):
                raise Failure("\n".join(problems))
        case ["soak", minutes]:
            if problems := soak(panel, float(minutes)):
                raise Failure("\n".join(problems))
        case _:
            raise Failure(__doc__.strip())


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except Failure as failure:
        sys.exit(str(failure))
    except (OSError, http.client.HTTPException) as failure:
        sys.exit(f"the panel doesn't answer: {failure}")
