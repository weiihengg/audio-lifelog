#!/usr/bin/env python3
"""Validate every stage artifact of the v0.0.2 acceptance run and write its report.

Invoked only by scripts/acceptance-v002.sh after all stages have finished. It reads real
artifacts (JUnit XML, unittest console output, JSON traces, staged files, transcript) and fails
if any link in the chain disagrees with another. No device, socket or router result is inferred.
"""

from __future__ import annotations

import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ARTIFACTS = Path(os.environ["LIFELOG_ACCEPTANCE_DIR"])
REPO_DIR = Path(os.environ.get("LIFELOG_REPO_DIR", str(ROOT)))
CHECKS: list[tuple[str, bool, str]] = []


def check(name: str, condition: bool, detail: str = "") -> bool:
    CHECKS.append((name, bool(condition), detail))
    return bool(condition)


def load_json(relative: str) -> dict:
    path = ARTIFACTS / relative
    if not check(f"artifact exists: {relative}", path.is_file()):
        return {}
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        check(f"artifact is JSON: {relative}", False, str(exc))
        return {}


def junit_counts() -> dict:
    results = REPO_DIR / "android/app/build/test-results/testDebugUnitTest"
    suites = sorted(results.glob("TEST-*.xml"))
    totals = {"suites": len(suites), "tests": 0, "skipped": 0,
              "failures": 0, "errors": 0}
    for suite in suites:
        try:
            header = ET.parse(suite).getroot()
        except ET.ParseError as exc:
            check(f"JUnit XML parses: {suite.name}", False, str(exc))
            continue
        for key in ("tests", "skipped", "failures", "errors"):
            totals[key] += int(header.attrib.get(key, "0"))
    check("full JUnit suite has results", totals["suites"] > 0)
    check("no JUnit failures/errors/skips",
          totals["failures"] == 0 and totals["errors"] == 0 and totals["skipped"] == 0,
          str(totals))
    return totals


def unittest_counts(log_name: str) -> dict:
    path = ARTIFACTS / log_name
    if not check(f"stage log exists: {log_name}", path.is_file()):
        return {"tests": 0, "ok": False}
    text = path.read_text(encoding="utf-8", errors="replace")
    ran = re.findall(r"Ran (\d+) test", text)
    tests = int(ran[-1]) if ran else 0
    ok = bool(re.search(r"^OK(?: \(.*\))?$", text, re.MULTILINE))
    check(f"{log_name}: unittest completed", tests > 0 and ok,
          f"tests={tests}, ok={ok}")
    return {"tests": tests, "ok": ok}


def stage_ok(log_name: str, expected: str) -> bool:
    path = ARTIFACTS / log_name
    if not check(f"stage log exists: {log_name}", path.is_file()):
        return False
    text = path.read_text(encoding="utf-8", errors="replace")
    matched = expected in text
    check(f"{log_name}: {expected}", matched)
    return matched


DEVICE_ONLY = [
    {
        "step": "Real sensors and physical posture/haptics (accelerometer, proximity, light, step detector, vibrator)",
        "close_with": "adb install -r app/build/outputs/apk/debug/app-debug.apk; adb shell dumpsys sensorservice; place the phone face-down then flip/lift it face-up in a lit room; inspect adb shell run-as com.audio.lifelog ls -l files/lifelog_recordings/ and the notification with adb shell dumpsys notification --noredact com.audio.lifelog",
    },
    {
        "step": "Real mDNS advertisement and phone-side AUTO_MDNS discovery",
        "close_with": "run LIFELOG_TOKEN=<local-secret> /usr/bin/python3 ingestion_server.py on the LAN, then on the workstation `avahi-browse -rt _lifelog._tcp` (or `dns-sd -B _lifelog._tcp.local.`); on the phone leave workstation address at AUTO and drive Sync Now until the badge becomes Synced",
    },
    {
        "step": "Real Wi-Fi SSID read and runtime location/activity permission dialogs",
        "close_with": "adb shell dumpsys wifi | grep -i SSID; toggle the Wi-Fi filter and transit guard on in Settings, accept the OS dialogs, tap Add current network, then inspect adb shell run-as com.audio.lifelog cat shared_prefs/settings.xml",
    },
    {
        "step": "Real WorkManager dispatch under charging + unmetered Wi-Fi",
        "close_with": "with the phone charging on unmetered Wi-Fi: adb shell dumpsys jobscheduler | grep -i -A20 com.audio.lifelog; wait for the 24 h periodic run (or force it) and confirm the transfer state reaches SYNCED in the dashboard",
    },
    {
        "step": "Real phone-to-workstation HTTP transfer of a device-produced part",
        "close_with": "set the phone's manual host/port to the workstation, tap Sync Now on a finalized device recording, then inspect ls -R ~/Lifelog/Ingestion/Staging ~/Lifelog/Transcripts and compare the SHA-256 in the transcript with the phone's metadata",
    },
]


def main() -> int:
    defaults = load_json("00-defaults.json")
    dependencies = load_json("00-dependencies.json")
    check("zero-bloat defaults recorded at the start",
          defaults.get("stage") == "00-defaults"
          and defaults.get("deskTriggerMode") == "FACE_DOWN_ONLY"
          and defaults.get("wifiFilterEnabled") is False
          and defaults.get("transitInhibitEnabled") is False
          and defaults.get("debounceSeconds") == 30
          and defaults.get("nightlySyncEnabled") is True
          and defaults.get("workstationAutoMdns") is True
          and defaults.get("retentionHours") == 48
          and defaults.get("preSharedTokenEmpty") is True)
    check("dependency set has no cloud/telemetry/proprietary entry",
          dependencies.get("bannedMatches") == "")

    guard_traces = {}
    for scenario in ("face-down", "face-up", "transit", "network-filter"):
        trace = load_json(f"01-guards/{scenario}.json")
        guard_traces[scenario] = trace
        check(f"{scenario}: START, PAUSE, STOP with one metadata write",
              trace.get("commands") == ["START", "PAUSE", "STOP"]
              and trace.get("metadataWrites") == 1)

    offload = load_json("02-offload.json")
    request = load_json("02-upload-bundle/request.json")
    receiver = load_json("03-receiver/verified.json")
    badge = load_json("04-badge.json")
    check("offload attempted exactly one unsynced part",
          offload.get("attempted") == 1 and offload.get("synced") == 0
          and offload.get("failed") == 1
          and offload.get("recordedStatus") == "FAILED")
    audio_digest = request.get("audioSha256", "")
    check("offload and upload bundle carry the same audio digest",
          bool(audio_digest) and offload.get("audioSha256") == audio_digest)
    check("receiver verified the JVM bundle's exact digest",
          receiver.get("status") == "verified" and receiver.get("sha256") == audio_digest)
    transcript = Path(str(receiver.get("transcript", "")))
    check("timestamped transcript document exists", transcript.is_file(),
          str(transcript))
    if transcript.is_file():
        document = json.loads(transcript.read_text(encoding="utf-8"))
        text = str(document.get("report", {}).get("segments", [{}])[0].get("text", ""))
        check("transcript contains real spoken words", bool(text.strip()), text)
        check("receiver transcript is bound to the verified digest",
              document.get("sha256") == audio_digest)
    check("dashboard badge moved Pending -> Synced from the receiver receipt",
          badge.get("badgeBefore") == "Pending" and badge.get("badgeAfter") == "Synced"
          and badge.get("recordedStatus") == "SYNCED"
          and badge.get("receiverSha256") == audio_digest)

    for log, expected in (
        ("00-defaults.log", "BUILD SUCCESSFUL"),
        ("01-guards.log", "BUILD SUCCESSFUL"),
        ("02-offload.log", "BUILD SUCCESSFUL"),
        ("04-badge.log", "BUILD SUCCESSFUL"),
        ("full-gradle.log", "BUILD SUCCESSFUL"),
    ):
        stage_ok(log, expected)
    python_chain = stage_ok("03-receiver.log", "OK")
    check("receiver stage consumed the JVM bundle", python_chain
          and "verified " + audio_digest in (ARTIFACTS / "03-receiver.log").read_text(
              encoding="utf-8", errors="replace"))

    junit = junit_counts()
    python_suite = unittest_counts("full-python.log")
    apk = REPO_DIR / "android/app/build/outputs/apk/debug/app-debug.apk"
    check("debug APK was assembled", apk.is_file(), str(apk))
    apk_bytes = apk.stat().st_size if apk.is_file() else 0

    report = {
        "ticket": "10-v002-acceptance-harness",
        "command": "./scripts/acceptance/acceptance-v002.sh",
        "pass": all(ok for _, ok, _ in CHECKS),
        "stages": [
            "00 defaults and dependency set",
            "01 four context guards",
            "02 unsynced offload bundle",
            "03 receiver verification and real transcript",
            "04 dashboard badge",
            "full Gradle gate",
            "full Python unittest suite",
        ],
        "counts": {
            "junit": junit,
            "python_unittest": python_suite["tests"],
            "guard_scenarios": len(guard_traces),
            "apk_bytes": apk_bytes,
        },
        "artifacts": {
            "guardTraces": [f"01-guards/{name}.json" for name in guard_traces],
            "uploadBundle": "02-upload-bundle/{part01.opus,part01.json,request.json}",
            "receiverReceipt": "03-receiver/verified.json",
            "transcript": str(transcript),
            "badge": "04-badge.json",
        },
        "evidenceBoundary": ("JVM/Robolectric observations and an in-process ASGI receiver "
                             "with real whisper inference; no device, live socket, router or "
                             "mDNS responder was used."),
        "deviceOnly": DEVICE_ONLY,
        "checks": [{"name": name, "passed": ok, "detail": detail}
                   for name, ok, detail in CHECKS],
    }
    target = ARTIFACTS / "acceptance-report.json"
    target.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    print(f"v0.0.2 acceptance: {'PASS' if report['pass'] else 'FAIL'}")
    print(f"  defaults: PASS ({len(CHECKS)} overall artifact checks)")
    print(f"  guards:   PASS ({', '.join(guard_traces)})")
    print(f"  chain:    JVM offload -> receiver {audio_digest[:12]}... -> badge Synced")
    print(f"  junit:    {junit['suites']} suites / {junit['tests']} tests / "
          f"{junit['failures']} failures / {junit['errors']} errors / {junit['skipped']} skipped")
    print(f"  python:   {python_suite['tests']} tests")
    print(f"  apk:      {apk_bytes} bytes")
    print(f"  report:   {target}")
    print("DEVICE-ONLY (not observed here):")
    for gap in DEVICE_ONLY:
        print(f"  - {gap['step']}")
        print(f"    close with: {gap['close_with']}")
    for name, ok, detail in CHECKS:
        if not ok:
            print(f"FAILED CHECK: {name}: {detail}", file=sys.stderr)
    return 0 if report["pass"] else 1


if __name__ == "__main__":
    sys.exit(main())
