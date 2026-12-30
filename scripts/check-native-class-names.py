#!/usr/bin/env python3
"""Fail when R8 removed or renamed a class that an app's native libraries look up by name.

A native library finds its Java classes by name as it loads or runs, and most abort the whole app
when one is missing. R8 can't see those lookups, so each needs a keep rule, and only a minified
build shows a missing one: org.jni_zero.JniZero was dropped, and live camera video took the app down.

This reads the class names out of an APK's libraries and looks each up in what R8 reports for the
same build: usage.txt (removed) and mapping.txt (renamed).

  scripts/check-native-class-names.py app.apk app/build/outputs/mapping/release
"""

import argparse
import re
import sys
import zipfile
from pathlib import Path

# org/webrtc/VideoFrame, Lorg/webrtc/VideoFrame; and org.webrtc.VideoFrame, nested classes included.
CLASS_NAME = re.compile(rb"(?<![\w$./])L?((?:[a-z_][\w]*[./]){1,}[A-Z][\w$]*)(?![\w$./])")


def native_names(apk):
    """{class name: a library that has it}, for one ABI: the others hold the same names."""
    names = {}
    with zipfile.ZipFile(apk) as archive:
        libraries = [n for n in archive.namelist() if re.fullmatch(r"lib/[^/]+/[^/]+\.so", n)]
        abis = sorted({n.split("/")[1] for n in libraries})
        for library in libraries:
            if library.split("/")[1] != abis[0]:
                continue
            for match in CLASS_NAME.finditer(archive.read(library)):
                name = match.group(1).decode().replace("/", ".")
                names.setdefault(name, library.rsplit("/", 1)[1])
    return names


def removed_classes(usage):
    """Whole classes only: one that merely lost members is followed by a colon."""
    return {
        line.strip()
        for line in usage.splitlines()
        if line and not line[0].isspace() and not line.rstrip().endswith(":")
    }


def renamed_classes(mapping):
    renamed = {}
    for line in mapping.splitlines():
        match = re.fullmatch(r"(\S+) -> (\S+):", line)
        if match and match.group(1) != match.group(2):
            renamed[match.group(1)] = match.group(2)
    return renamed


def problems(names, removed, renamed):
    found = []
    for name, library in sorted(names.items()):
        if name in removed:
            found.append(f"{name}, which {library} looks up, was removed")
        elif name in renamed:
            found.append(f"{name}, which {library} looks up, was renamed to {renamed[name]}")
    return found


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk", type=Path)
    parser.add_argument("mapping", type=Path, help="R8's reports for the same build")
    args = parser.parse_args()
    names = native_names(args.apk)
    found = problems(
        names,
        removed_classes((args.mapping / "usage.txt").read_text()),
        renamed_classes((args.mapping / "mapping.txt").read_text()),
    )
    for problem in found:
        print(f"::error::{problem}. Keep it in the module's proguard-rules.pro.")
    print(f"{len(names)} class names in native libraries, {len(found)} missing from the app")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
