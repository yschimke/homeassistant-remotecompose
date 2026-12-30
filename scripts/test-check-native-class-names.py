#!/usr/bin/env python3
"""Tests check-native-class-names.py."""

import importlib.util
import tempfile
import unittest
import zipfile
from pathlib import Path

SPEC = importlib.util.spec_from_file_location(
    "check", Path(__file__).with_name("check-native-class-names.py")
)
check = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(check)


class NativeClassNamesTest(unittest.TestCase):
    def test_reads_names_however_they_are_written(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "app.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr(
                    "lib/arm64-v8a/libvideo.so",
                    b"\0org.jni_zero.JniZero\0()Lorg/webrtc/VideoFrame$Buffer;\0"
                    b"org/webrtc/EglBase\0../src/jni_zero/jni_zero.cc\0",
                )
            self.assertEqual(
                {
                    "org.jni_zero.JniZero": "libvideo.so",
                    "org.webrtc.VideoFrame$Buffer": "libvideo.so",
                    "org.webrtc.EglBase": "libvideo.so",
                },
                check.native_names(apk),
            )

    def test_reports_removed_and_renamed_classes_only(self):
        removed = check.removed_classes("a.Gone\na.Trimmed:\n    void unused()\n")
        renamed = check.renamed_classes("a.Renamed -> b.c:\n    int x -> y\na.Kept -> a.Kept:\n")
        names = dict.fromkeys(["a.Gone", "a.Trimmed", "a.Renamed", "a.Kept", "a.NotOurs"], "l.so")
        self.assertEqual(
            [
                "a.Gone, which l.so looks up, was removed",
                "a.Renamed, which l.so looks up, was renamed to b.c",
            ],
            check.problems(names, removed, renamed),
        )


if __name__ == "__main__":
    unittest.main()
