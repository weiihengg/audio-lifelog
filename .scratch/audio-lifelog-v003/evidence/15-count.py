#!/usr/bin/env python3
"""Sum the JUnit XML attributes and report the assembled APK size."""
import glob
import os
import re

os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
xmls = glob.glob("app/build/test-results/testDebugUnitTest/TEST-*.xml")
suites = tests = failures = errors = skipped = 0
for path in xmls:
    with open(path, encoding="utf-8") as handle:
        head = handle.read(900)
    match = re.search(
        r'<testsuite[^>]*tests="(\d+)"[^>]*skipped="(\d+)"[^>]*failures="(\d+)"[^>]*errors="(\d+)"',
        head,
    )
    if match:
        suites += 1
        tests += int(match.group(1))
        skipped += int(match.group(2))
        failures += int(match.group(3))
        errors += int(match.group(4))
print(f"suites={suites} tests={tests} failures={failures} errors={errors} skipped={skipped}")
print("update suites:", [os.path.basename(p) for p in xmls if "updates" in p])
print("apk_bytes=", os.path.getsize("app/build/outputs/apk/debug/app-debug.apk"))
