#!/usr/bin/env python3
"""Record a session of the phone app, look at it, change it and replay it. Needs only Python 3.

  On the phone, over adb (docs/testing/session-capture.md):
    session-capture.py start [--label garage] [--no-images]
    session-capture.py note "the door is half open now"
    session-capture.py stop [-o garage.hacapture.zip]
    session-capture.py status | pull [ID] [-o FILE]

  Look:
    session-capture.py show CAPTURE        what happened, in order
    session-capture.py timing CAPTURE      how far behind the screen was

  Change (a directory made by unpack; every file in it can also be edited by hand):
    session-capture.py unpack CAPTURE DIR
    session-capture.py set-state DIR ENTITY STATE [--attr current_position=40] [--at 2.5 | --from 1 --to 4]
    session-capture.py drop DIR [--type state] [--entity E] [--slot S] [--from 1] [--to 4]
    session-capture.py retime DIR ENTITY SECONDS
    session-capture.py tap DIR SLOT X Y --at 3
    session-capture.py set-document DIR SLOT FILE.rc [--from 1] [--to 4]
    session-capture.py set-design DIR SLOT FILE.rc

  Replay, on this machine, with no phone and no Home Assistant (a tap is listed, never sent):
    session-capture.py replay CAPTURE [--rows recorded,rebuilt] [--slots S,...] [--every 0.25] [--out DIR]

CAPTURE is a zip or an unpacked directory. Times are seconds from the capture's start.
"""
import argparse, base64, collections, hashlib, json, os, pathlib, re, shlex, subprocess, sys, zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
EVENTS, MANIFEST, FILES, SUFFIX = "events.jsonl", "manifest.json", "files/", ".hacapture.zip"
ZIP = b"PK"


# --- a capture, read and written ---


def read(path):
    """The capture's manifest and its events in time order."""
    path = pathlib.Path(path)
    if path.is_dir():
        manifest, events = (path / MANIFEST).read_text(), (path / EVENTS).read_text()
    else:
        with zipfile.ZipFile(path) as z:
            manifest, events = z.read(MANIFEST).decode(), z.read(EVENTS).decode()
    events = [json.loads(line) for line in events.splitlines() if line.strip()]
    return json.loads(manifest), sorted(events, key=lambda e: e["t"])


def directory(path):
    path = pathlib.Path(path)
    if not (path / EVENTS).is_file():
        sys.exit(f"{path} is not an unpacked capture; run `session-capture.py unpack CAPTURE DIR` first")
    return path


def write_events(path, events):
    events.sort(key=lambda e: e["t"])
    lines = (json.dumps(e, separators=(",", ":"), ensure_ascii=False) for e in events)
    (path / EVENTS).write_text("\n".join(lines) + "\n")


def add_file(path, source):
    data = pathlib.Path(source).read_bytes()
    name = f"{FILES}{hashlib.sha256(data).hexdigest()[:16]}.rc"
    (path / name).parent.mkdir(exist_ok=True)
    (path / name).write_bytes(data)
    return name


def ms(seconds):
    return round(seconds * 1000)


def between(event, args):
    return (args.start is None or event["t"] >= ms(args.start)) and (
        args.to is None or event["t"] <= ms(args.to)
    )


def value(text):
    """JSON when it is, else the text: 40 and true are what they look like, Open is a string."""
    try:
        return json.loads(text)
    except ValueError:
        return text


def slots(events):
    return list(dict.fromkeys(e["slot"] for e in events if e["type"] == "card"))


def check_slot(events, slot):
    if slot not in slots(events):
        sys.exit(f"No card {slot}. This capture has: {', '.join(slots(events)) or 'none'}")


def reading(state, attributes):
    """A state as the app names it in a `shown` event, with the position of what moves."""
    if state is None:
        return "missing"
    position = attributes.get("current_position")
    return state if position is None else f"{state} {position}%"


# --- the phone ---


def adb(args, *command, binary=False):
    prefix = ["adb"] + (["-s", args.serial] if args.serial else [])
    try:
        done = subprocess.run(prefix + list(command), capture_output=True)
    except FileNotFoundError:
        sys.exit("adb isn't on the PATH")
    if done.returncode:
        sys.exit((done.stderr or done.stdout).decode(errors="replace").strip())
    return done if binary else done.stdout.decode(errors="replace") + done.stderr.decode(errors="replace")


def uri(args, path=""):
    return f"content://{args.package}.capture{path}"


def content(args, verb, path="", *more):
    """One of `adb shell content`'s verbs on the app's captures; returns what it printed."""
    command = ["content", verb, "--uri", uri(args, path), *more]
    # adb hands the line to a shell on the phone, so every word is quoted.
    out = adb(args, "shell", " ".join(map(shlex.quote, command)))
    # `content` exits 0 whatever happened; the provider's own words are in what it prints.
    if "Could not find provider" in out:
        sys.exit(f"{args.package} isn't installed, or is too old to record sessions")
    why = re.search(r"\w+(?:Exception|Error): .*", out)
    if why:
        sys.exit(why.group(0))
    return out


def rows(text):
    """A query's rows, from a phone's `Row: 0 a=1, b=2` or android-simulator's JSON."""
    if text.lstrip().startswith("{"):
        table = json.loads(text)
        return [r if isinstance(r, dict) else dict(zip(table["columns"], r)) for r in table["rows"]]
    lines = re.findall(r"^Row: \d+ (.*)$", text, re.M)
    return [dict(pair.split("=", 1) for pair in line.split(", ")) for line in lines]


def running(args):
    found = rows(content(args, "query", "/running"))
    return found[0] if found else None


def saved(args):
    return [r["_display_name"] for r in rows(content(args, "query"))]


def status(args):
    now = running(args)
    print(f"Recording for {int(now['elapsed_ms']) / 1000:.0f} s, {now['events']} events" if now else "Not recording")
    for name in saved(args):
        print(f"Saved: {name.removesuffix(SUFFIX)}")


def start(args):
    if running(args):
        sys.exit("A capture is already running; stop it first")
    content(args, "insert", "", "--bind", f"label:s:{args.label}", "--bind", f"images:b:{str(args.images).lower()}")
    if not running(args):
        sys.exit("The app didn't start recording")
    print("Recording. The phone says so on its screen; `stop` ends it, or 15 minutes do")


def note(args):
    if not running(args):
        sys.exit("No capture is running")
    content(args, "update", "/running", "--bind", f"note:s:{args.text}")


def stop(args):
    if not running(args):
        sys.exit("No capture is running")
    content(args, "delete", "/running")
    capture = saved(args)[0]
    print(f"Saved {capture.removesuffix(SUFFIX)} on the phone")
    if args.output:
        args.id = capture
        pull(args)


def pull(args):
    have = saved(args)
    wanted = args.id.removesuffix(SUFFIX) + SUFFIX
    name = next(iter(have), None) if args.id == "latest" else wanted if wanted in have else None
    if not name:
        sys.exit(f"The phone has no capture {args.id}. It has: {', '.join(have) or 'none'}")
    data = adb(args, "exec-out", f"content read --uri {shlex.quote(uri(args, '/' + name))}", binary=True).stdout
    if not data.startswith(ZIP):
        # android-simulator's adb has no `content read`. It answers `cat` in JSON, for debug builds.
        file = f"no_backup/session-captures/{name}"
        data = adb(args, "exec-out", f"run-as {args.package} cat {file}", binary=True).stdout
        if data.startswith(b"{"):
            data = base64.b64decode(json.loads(data).get("base64", ""))
    if not data.startswith(ZIP):
        sys.exit(f"Couldn't read {name}: {data[:200].decode(errors='replace')}")
    target = pathlib.Path(args.output or name)
    # What is on screen in someone's home: for the person who asked, not everyone on this machine.
    with open(target, "wb", opener=lambda path, flags: os.open(path, flags, 0o600)) as f:
        f.write(data)
    print(f"{target}: {len(data)} bytes")


# --- looking ---


def describe(e):
    kind = e["type"]
    if kind == "state":
        return f"{e['entity']} = {reading(e.get('state'), e.get('attributes', {}))} ({e.get('via', 'socket')})"
    if kind == "card":
        what = [e["source"], e["document"]]
        if e.get("designId"):
            what.append(f"design {e['designId']}")
        if e.get("fallback"):
            what.append(f"instead of its design: {e['fallback']}")
        return f"{e['slot']} plays {', '.join(what)}"
    if kind == "data":
        return f"{e['slot']} draws the history, statistics and forecasts in {e['file']}"
    if kind == "shown":
        return f"{e['slot']} shows " + ", ".join(f"{k} = {v}" for k, v in e["states"].items())
    if kind == "touch":
        return f"{e['slot']} {e['phase']} at {e['x']:.0f}, {e['y']:.0f} dp"
    if kind == "action":
        return f"{e.get('slot', e['surface'])} asked for {json.dumps(e['action'])}: {e['outcome']}"
    if kind == "call":
        return f"#{e['id']} {e['domain']}.{e['service']} {e.get('entity', '')}"
    if kind == "result":
        return f"#{e['id']} {e.get('error', 'ok')}"
    if kind == "image":
        return f"{e['url']} in {e['file']}"
    return e.get("text") or e.get("status") or e.get("path") or ""


def show(args):
    manifest, events = read(args.capture)
    print(
        f"{manifest.get('label') or 'Session'}: app {manifest.get('appVersion', '?')}, Android SDK "
        f"{manifest.get('androidSdk', '?')}, {manifest.get('durationMs', 0) / 1000:.1f} s"
        + (f", ended by its {manifest['stoppedBy']}" if manifest.get("stoppedBy") else "")
    )
    for e in events:
        if args.type and e["type"] not in args.type.split(","):
            continue
        if args.slot and e.get("slot") != args.slot:
            continue
        print(f"{e['t'] / 1000:9.3f}  {e['type']:<10} {describe(e)}")


def timings(manifest, events):
    """For each state that arrived: when the home had it, when each card using it showed it."""
    using = collections.defaultdict(set)
    for e in events:
        if e["type"] == "shown":
            for entity in e["states"]:
                using[entity].add(e["slot"])
    out = []
    for i, e in enumerate(events):
        if e["type"] != "state":
            continue
        want = reading(e.get("state"), e.get("attributes", {}))
        shown = {}
        for slot in sorted(using[e["entity"]]):
            shown[slot] = next(
                (s["t"] for s in events[i:] if s["type"] == "shown" and s["slot"] == slot
                 and s["states"].get(e["entity"]) == want), None)
        updated = e.get("updatedAtMs")
        out.append({"entity": e["entity"], "reading": want, "via": e.get("via", "socket"), "arrived": e["t"],
                    "home": updated - manifest["startedAtMs"] if updated else None, "shown": shown})
    return out


def timing(args):
    manifest, events = read(args.capture)
    states = [r for r in timings(manifest, events) if not args.entity or r["entity"] == args.entity]
    print(f"{'arrived':>9} {'behind home':>12}  {'shown after':>12}  state")
    for r in states:
        # A state from before the capture says nothing about how fast it came.
        behind = r["arrived"] - r["home"] if r["home"] is not None and r["home"] > 0 and r["via"] == "socket" else None
        behind = "-" if behind is None else f"{behind} ms"
        what = f"{r['entity']} = {r['reading']}"
        for slot, t in (r["shown"] or {"": None}).items():
            after = "not shown" if t is None else f"{t - r['arrived']} ms"
            print(f"{r['arrived'] / 1000:9.3f} {behind:>12}  {after:>12}  {what}  {slot}")
    calls = {e["id"]: e for e in events if e["type"] == "call"}
    for e in events:
        if e["type"] == "result" and e["id"] in calls:
            c = calls[e["id"]]
            print(f"{c['domain']}.{c['service']} answered after {e['t'] - c['t']} ms: {e.get('error', 'ok')}")
    print("\n'behind home' compares two clocks, so it is off by however much the phone's and the home's differ.")


# --- changing ---


def unpack(args):
    target = pathlib.Path(args.dir)
    if target.exists() and any(target.iterdir()):
        sys.exit(f"{target} isn't empty")
    with zipfile.ZipFile(args.capture) as z:
        z.extractall(target)
    target.chmod(0o700)
    print(f"{target}: edit {EVENTS} or anything under {FILES}, then replay {target}")


def pack(args):
    source = directory(args.dir)
    with zipfile.ZipFile(args.output, "w", zipfile.ZIP_DEFLATED) as z:
        for file in sorted(p for p in source.rglob("*") if p.is_file()):
            z.write(file, file.relative_to(source))
    print(args.output)


def set_state(args):
    path = directory(args.dir)
    _, events = read(path)
    attributes = {k: value(v) for k, v in (a.split("=", 1) for a in args.attr)}
    mine = [e for e in events if e["type"] == "state" and e["entity"] == args.entity]
    if args.at is None:
        changing = [e for e in mine if between(e, args)]
        for e in changing:
            e["state"] = args.state
            e["attributes"] = {**e.get("attributes", {}), **attributes}
        print(f"Changed {len(changing)} of {len(mine)} states of {args.entity}")
        if not changing:
            sys.exit(1)
    else:
        # As it was just before, but for what is asked.
        before = next((e for e in reversed(mine) if e["t"] <= ms(args.at)), mine[0] if mine else {})
        events.append({**{k: v for k, v in before.items() if k not in ("updatedAtMs", "changedAtMs")},
                       "type": "state", "t": ms(args.at), "entity": args.entity, "state": args.state,
                       "attributes": {**before.get("attributes", {}), **attributes}})
        print(f"Added a state of {args.entity} at {args.at} s")
    write_events(path, events)


def drop(args):
    if not (args.type or args.entity or args.slot):
        sys.exit("Say what to drop: --type, --entity or --slot")
    path = directory(args.dir)
    _, events = read(path)
    kept = [e for e in events if not (
        between(e, args)
        and (not args.type or e["type"] == args.type)
        and (not args.entity or e.get("entity") == args.entity)
        and (not args.slot or e.get("slot") == args.slot))]
    write_events(path, kept)
    print(f"Dropped {len(events) - len(kept)} of {len(events)} events")


def retime(args):
    path = directory(args.dir)
    _, events = read(path)
    moved = [e for e in events if e["type"] == "state" and e["entity"] == args.entity and between(e, args)]
    for e in moved:
        e["t"] = max(0, e["t"] + ms(args.seconds))
    write_events(path, events)
    print(f"Moved {len(moved)} states of {args.entity} by {args.seconds} s")


def tap(args):
    path = directory(args.dir)
    _, events = read(path)
    check_slot(events, args.slot)
    first = next(e["t"] for e in events if e["type"] == "card" and e["slot"] == args.slot)
    if ms(args.at) < first:
        sys.exit(f"{args.slot} isn't drawn until {first / 1000} s")
    events.append({"type": "touch", "t": ms(args.at), "slot": args.slot, "phase": "tap", "x": args.x, "y": args.y})
    write_events(path, events)
    print(f"Taps {args.slot} at {args.x:.0f}, {args.y:.0f} dp, {args.at} s in")


def set_document(args):
    path = directory(args.dir)
    _, events = read(path)
    check_slot(events, args.slot)
    name = add_file(path, args.file)
    cards = [e for e in events if e["type"] == "card" and e["slot"] == args.slot and between(e, args)]
    for e in cards:
        e["document"] = name
    write_events(path, events)
    print(f"{len(cards)} documents of {args.slot} are now {name}; see the replay's recorded row")


def set_design(args):
    path = directory(args.dir)
    _, events = read(path)
    check_slot(events, args.slot)
    name = add_file(path, args.file)
    changed = 0
    for e in events:
        if e["type"] == "card" and e["slot"] == args.slot:
            for design in e.get("designs", []):
                design["file"] = name
                changed += 1
    if not changed:
        sys.exit(f"{args.slot} names no design; use set-document")
    write_events(path, events)
    print(f"{args.slot}'s design is now {name}; see the replay's rebuilt row")


# --- replaying ---


def replay(args):
    capture = pathlib.Path(args.capture).resolve()
    read(capture)  # a broken edit is said here, not at the end of a build
    out = pathlib.Path(args.out or f"{str(capture).removesuffix('.zip').removesuffix('.hacapture')}-replay").resolve()
    command = [str(ROOT / "gradlew"), "-p", str(ROOT), "-q", ":app:testDebugUnitTest",
               "--tests", "ee.schimke.terrazzo.capture.SessionReplayRun",
               f"-PsessionReplay={capture}", f"-PsessionReplayOut={out}", f"-PsessionReplayRows={args.rows}"]
    if args.slots:
        command.append(f"-PsessionReplaySlots={args.slots}")
    if args.every:
        command.append(f"-PsessionReplayEvery={ms(args.every)}")
    report = out / "report.md"
    report.unlink(missing_ok=True)
    done = subprocess.run(command, capture_output=True, text=True)
    if done.returncode or not report.is_file():
        sys.exit((done.stdout + done.stderr).strip()[-6000:] or "The replay wrote no report")
    print(report.read_text())
    print(f"Frames, contact sheets and report.json: {out}")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--package", default="ee.schimke.harc", help="the installed app (default: %(default)s)")
    p.add_argument("--serial", "-s", help="which device, as adb -s")
    sub = p.add_subparsers(dest="command", required=True, metavar="COMMAND")

    def command(name, run, *positional, span=False):
        c = sub.add_parser(name)
        for a in positional:
            c.add_argument(a)
        if span:
            c.add_argument("--from", dest="start", type=float)
            c.add_argument("--to", type=float)
        c.set_defaults(run=run)
        return c

    c = command("start", start)
    c.add_argument("--label", default="session")
    c.add_argument("--no-images", dest="images", action="store_false")
    c = command("stop", stop)
    c.add_argument("--output", "-o", help="also fetch it, to this file")
    command("note", note, "text")
    command("status", status)
    c = command("pull", pull)
    c.add_argument("id", nargs="?", default="latest")
    c.add_argument("--output", "-o")

    c = command("show", show, "capture")
    c.add_argument("--type", help="only these, comma separated: state,card,data,shown,touch,action,call,result,image,note")
    c.add_argument("--slot")
    command("timing", timing, "capture").add_argument("--entity")

    command("unpack", unpack, "capture", "dir")
    command("pack", pack, "dir", "output")
    c = command("set-state", set_state, "dir", "entity", "state", span=True)
    c.add_argument("--attr", action="append", default=[], metavar="NAME=VALUE")
    c.add_argument("--at", type=float, help="add a state here, instead of changing the ones there are")
    c = command("drop", drop, "dir", span=True)
    for option in ("--type", "--entity", "--slot"):
        c.add_argument(option)
    c = command("retime", retime, "dir", "entity", span=True)
    c.add_argument("seconds", type=float)
    c = command("tap", tap, "dir", "slot")
    c.add_argument("x", type=float)
    c.add_argument("y", type=float)
    c.add_argument("--at", type=float, required=True)
    command("set-document", set_document, "dir", "slot", "file", span=True)
    command("set-design", set_design, "dir", "slot", "file")

    c = command("replay", replay, "capture")
    c.add_argument("--rows", default="recorded,rebuilt")
    c.add_argument("--slots")
    c.add_argument("--every", type=float, help="draw a frame this often, instead of after each event")
    c.add_argument("--out")

    args = p.parse_args()
    args.run(args)


if __name__ == "__main__":
    main()
