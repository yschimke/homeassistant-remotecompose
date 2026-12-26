#!/usr/bin/env python3
"""Tests of assert-suites-ran.py: each way a run can lose tests, on a small made-up repository."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("assert-suites-ran.py")
BALLOON = "de.infix.testBalloon.framework.shared.internal.entryPoint.TestBalloonJUnit4"

SUITE = 'package a.b\n\nval FooTest by testSuite {\n  test("works") {}\n}\n'
JUNIT = "package a.b\n\nclass BarTest {\n  @Test\n  fun works() {}\n}\n\nclass Helper {}\n"


class AssertSuitesRanTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        subprocess.run(["git", "init", "-q", self.root], check=True)

    def source(self, path, text):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text)
        subprocess.run(["git", "-C", self.root, "add", path], check=True)

    def report(self, task, *classes, module="lib"):
        directory = self.root / module / "build/test-results" / task
        directory.mkdir(parents=True, exist_ok=True)
        for name in classes:
            (directory / f"TEST-{name}.xml").write_text(
                f'<testsuite tests="1"><testcase name="works" classname="{name}"/></testsuite>'
            )

    def check(self, *arguments):
        return subprocess.run(
            [sys.executable, SCRIPT, "--root", self.root, *arguments], capture_output=True, text=True
        )

    def assertMissing(self, text, *arguments):
        result = self.check(*arguments)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn(text, result.stderr)

    def assertComplete(self, *arguments):
        result = self.check(*arguments)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_everything_ran_on_the_jvm(self):
        self.source("lib/src/commonTest/kotlin/FooTest.kt", SUITE)
        self.source("lib/src/jvmTest/kotlin/BarTest.kt", JUNIT)
        self.report("jvmTest", "suite_a.b.FooTest", "a.b.BarTest[jvm]")
        self.assertComplete()

    def test_a_suite_is_missing_on_the_jvm(self):
        self.source("lib/src/commonTest/kotlin/FooTest.kt", SUITE)
        self.source("lib/src/jvmTest/kotlin/BarTest.kt", JUNIT)
        self.report("jvmTest", "a.b.BarTest")
        self.assertMissing("lib:jvmTest did not run a.b.FooTest")

    def test_a_suite_reported_by_the_names_of_the_suites_in_it(self):
        nested = SUITE.replace("testSuite {", 'testSuite {\n  testSuite("each $kind of it") {', 1)
        self.assertNotEqual(nested, SUITE)
        self.source("lib/src/commonTest/kotlin/FooTest.kt", nested)
        self.report("jvmTest", "each of them")
        self.assertMissing("lib:jvmTest did not run a.b.FooTest")
        # TestBalloon writes the spaces as no-break ones.
        self.report("jvmTest", "each odd kind of it[jvm]".replace(" ", "\N{NO-BREAK SPACE}"))
        self.assertComplete()

    def test_android_lists_every_suite_under_one_class(self):
        self.source("lib/src/androidHostTest/kotlin/FooTest.kt", SUITE)
        self.report("testAndroidHostTest", BALLOON)
        self.assertComplete()

    def test_android_skipped_the_suites(self):
        self.source("lib/src/androidHostTest/kotlin/FooTest.kt", SUITE)
        self.source("lib/src/androidHostTest/kotlin/BarTest.kt", JUNIT)
        self.report("testAndroidHostTest", "a.b.BarTest")
        self.assertMissing("lib:testAndroidHostTest did not run a.b.FooTest")

    def test_android_skipped_a_class(self):
        self.source("lib/src/test/kotlin/FooTest.kt", SUITE)
        self.source("lib/src/test/kotlin/BarTest.kt", JUNIT)
        self.report("testDebugUnitTest", BALLOON)
        self.assertMissing("lib:testDebugUnitTest did not run a.b.BarTest")

    def test_a_class_name_that_only_starts_the_same_does_not_count(self):
        self.source("lib/src/test/kotlin/BarTest.kt", JUNIT)
        self.report("test", "a.b.BarTestOther")
        self.assertMissing("lib:test did not run a.b.BarTest")

    def test_a_module_that_nothing_ran(self):
        self.source("lib/src/commonTest/kotlin/FooTest.kt", SUITE)
        self.assertComplete()
        self.assertComplete("--all-modules-except", "other,lib")
        self.assertMissing("lib has unit tests, but no test task", "--all-modules-except", "other")

    def test_a_required_module_that_nothing_ran(self):
        self.source("lib/src/commonTest/kotlin/FooTest.kt", SUITE)
        self.assertMissing("lib has unit tests, but no test task", "--require", "lib")
        self.assertMissing("gone has no unit tests", "--require", "gone")
        self.report("jvmTest", "a.b.FooTest")
        self.assertComplete("--require", "lib")


if __name__ == "__main__":
    unittest.main()
