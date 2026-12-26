#!/usr/bin/env python3
"""Fail when a test suite or test class in the sources is missing from the reports of a finished run.

Gradle reports success when a test task finds nothing to run, and when it finds only some of what is
there: without `junit-vintage-engine`, an Android host task runs its JUnit 6 classes, skips every
TestBalloon suite and still goes green. A module whose tests no job names is just as quiet.

Run it after the tests, from the repository's root:

    scripts/assert-suites-ran.py [--all-modules-except NAME[,NAME...]]

Each `<module>/build/test-results/<task>/` is compared with the `val FooTest by testSuite` suites and
the `@Test` classes in the source sets that task compiles. On Android host tests a suite's name is
lost from the report (every suite is listed under TestBalloon's own JUnit 4 class), so there the check
is that the class reported tests. With `--all-modules-except`, a module that has unit tests but no
report at all fails too, unless it is named.
"""

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path

ANDROID_SUITES = "de.infix.testBalloon.framework.shared.internal.entryPoint.TestBalloonJUnit4"

PACKAGE = re.compile(r"^package\s+([\w.]+)", re.M)
SUITE = re.compile(
    r"^(?:internal |public )?val (\w+)(?:\s*:\s*\w+)?\s+by\s+(?:testSuite|robolectricTestSuite)\b", re.M
)
CLASS = re.compile(r"^(?:internal |public )?class (\w+)", re.M)
TEST_ANNOTATION = re.compile(r"^\s+@(?:Test|TestFactory|ParameterizedTest)\b", re.M)


def source_sets(task):
    """The test source sets that a unit test task compiles, or None for a task that is not one."""
    if task == "testAndroidHostTest":
        return {"commonTest", "androidHostTest"}
    if task == "test" or re.fullmatch(r"test\w*UnitTest", task):
        return {"test"}
    if task == "jvmTest":
        return {"commonTest", "jvmTest"}
    return None


def tests_in(text):
    """The suites and the test classes that one source file declares, by qualified name."""
    package = PACKAGE.search(text)
    prefix = package.group(1) + "." if package else ""
    suites = [prefix + name for name in SUITE.findall(text)]
    classes = []
    declarations = list(CLASS.finditer(text))
    for index, declaration in enumerate(declarations):
        end = declarations[index + 1].start() if index + 1 < len(declarations) else len(text)
        if TEST_ANNOTATION.search(text, declaration.end(), end):
            classes.append(prefix + declaration.group(1))
    return suites, classes


def sources(root):
    """Maps each module directory to its test source sets, and those to their (suites, classes)."""
    listed = subprocess.run(
        ["git", "-C", root, "ls-files", "-z", "*.kt"], check=True, capture_output=True, text=True
    )
    modules = {}
    for path in filter(None, listed.stdout.split("\0")):
        match = re.match(r"(.+?)/src/(\w*[tT]est)/", path)
        if not match or match.group(2) == "androidTest":
            continue
        suites, classes = tests_in((root / path).read_text(encoding="utf-8"))
        if suites or classes:
            found = modules.setdefault(match.group(1), {}).setdefault(match.group(2), ([], []))
            found[0].extend(suites)
            found[1].extend(classes)
    return modules


def reported_classes(directory):
    """The class name of every test case in a task's reports, without what a runner adds to it."""
    names = set()
    for report in directory.glob("*.xml"):
        for case in ElementTree.parse(report).getroot().iter("testcase"):
            names.add(re.sub(r"\[.*$", "", case.get("classname", "")).removeprefix("suite_"))
    return names


def missing_from(task, declared, reported):
    suites = [name for source_set in declared for name in declared[source_set][0]]
    classes = [name for source_set in declared for name in declared[source_set][1]]

    def ran(name):
        return any(it == name or it.startswith((name + ".", name + "$")) for it in reported)

    missing = [name for name in classes if not ran(name)]
    if ANDROID_SUITES not in reported:
        missing += [name for name in suites if not ran(name)]
    return sorted(missing)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--reports", type=Path, help="where the modules' build directories are")
    parser.add_argument("--all-modules-except", metavar="NAMES")
    options = parser.parse_args()
    reports = options.reports or options.root

    failures = []
    for module, declared in sorted(sources(options.root).items()):
        checked = 0
        for directory in sorted((reports / module / "build/test-results").glob("*/")):
            compiled = source_sets(directory.name)
            if compiled is None or not any(directory.glob("*.xml")):
                continue
            checked += 1
            in_task = {name: tests for name, tests in declared.items() if name in compiled}
            missing = missing_from(directory.name, in_task, reported_classes(directory))
            total = sum(len(suites) + len(classes) for suites, classes in in_task.values())
            print(f"{module}:{directory.name}: {total - len(missing)} of {total} ran")
            failures += [f"{module}:{directory.name} did not run {name}" for name in missing]
        if checked == 0 and options.all_modules_except is not None:
            if module not in options.all_modules_except.split(","):
                failures.append(f"{module} has unit tests, but no test task of it ran")

    if failures:
        print("\nTests in the sources that this run skipped without saying so:", file=sys.stderr)
        print("\n".join(f"  {failure}" for failure in failures), file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()
