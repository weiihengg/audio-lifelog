#!/usr/bin/env python3
"""Validate every artifact of the v0.0.3 acceptance run and print coverage + device-only steps.

Invoked by scripts/acceptance-v003.sh after all stages finish. Reads real artifacts written
during the run (JUnit XML, unittest output, JSON traces, exported event log, staged upload
bundle, receiver receipt, Whisper transcript, synthetic update bytes, and assembled debug APK)
and fails if any check fails or any integrated v0.0.3 behaviour is missing.

No device, emulator, live LAN socket, router, GitHub download or OS installer runs here.
Boot-time auto-restore (BOOT_COMPLETED / PR #29) is verified to be excluded as an explicit
non-goal per BuildPlan/INTENT.md.
"""

from __future__ import annotations

import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_ARTIFACTS = ROOT / ".scratch" / "audio-lifelog-v003" / "evidence" / "acceptance"
ARTIFACTS = Path(os.environ.get("LIFELOG_ACCEPTANCE_V003_DIR", str(DEFAULT_ARTIFACTS)))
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


def marker_present(kind: str, value: str) -> bool:
    path = REPO_DIR / value
    if kind == "file":
        return path.is_file()
    if kind == "contains":
        needle, relative = value.split(" :: ", 1)
        target = REPO_DIR / relative
        return target.is_file() and needle in target.read_text(encoding="utf-8", errors="replace")
    if kind == "absent":
        needle, relative = value.split(" :: ", 1)
        target = REPO_DIR / relative
        return target.is_file() and needle not in target.read_text(encoding="utf-8", errors="replace")
    raise AssertionError(kind)


BEHAVIOURS = [
    {
        "name": "settings defaults (v0.0.3)",
        "markers": [
            ("contains", "ChunkDuration.DEFAULT :: app/src/main/java/com/audio/lifelog/settings/Settings.java"),
            ("contains", "wifiAutoArmOnRejoin :: app/src/main/java/com/audio/lifelog/settings/Settings.java"),
            ("contains", "autoCheckUpdatesOnLaunch :: app/src/main/java/com/audio/lifelog/settings/Settings.java"),
        ],
        "owner": "integration/v0.0.1 (PR #22, PR #32, PR #36)",
    },
    {
        "name": "long-session chunking",
        "markers": [
            ("file", "app/src/main/java/com/audio/lifelog/settings/ChunkDuration.java"),
            ("file", "app/src/main/java/com/audio/lifelog/audiocapture/ChunkRotationSink.java"),
        ],
        "owner": "integration/v0.0.1 (PR #25)",
    },
    {
        "name": "audio focus pause/resume",
        "markers": [
            ("file", "app/src/main/java/com/audio/lifelog/focus/AudioFocusManager.java"),
            ("file", "app/src/main/java/com/audio/lifelog/debounce/AudioFocusEvent.java"),
        ],
        "owner": "integration/v0.0.1 (PR #26)",
    },
    {
        "name": "call interruption handling",
        "markers": [("file", "app/src/main/java/com/audio/lifelog/call/CallStateManager.java")],
        "owner": "integration/v0.0.1 (PR #27)",
    },
    {
        "name": "service restart armed-state restore",
        "markers": [
            ("file", "app/src/main/java/com/audio/lifelog/ArmedStateRestorer.java"),
            ("file", "app/src/main/java/com/audio/lifelog/ArmedStateStore.java"),
        ],
        "owner": "integration/v0.0.1 (PR #28)",
    },
    {
        "name": "persistent event log and export",
        "markers": [
            ("file", "app/src/main/java/com/audio/lifelog/events/TriggerEventStore.java"),
            ("file", "app/src/main/java/com/audio/lifelog/eventlog/EventLogActivity.java"),
            ("file", "app/src/main/java/com/audio/lifelog/eventlog/EventLogExportWriter.java"),
        ],
        "owner": "integration/v0.0.1 (PR #23, PR #24)",
    },
    {
        "name": "Wi-Fi rejoin auto-arm",
        "markers": [("file", "app/src/main/java/com/audio/lifelog/WifiRejoinAutoArmer.java")],
        "owner": "integration/v0.0.1 (PR #32)",
    },
    {
        "name": "receiver-side dual SHA-256 verification and SYNCED gating",
        "markers": [
            ("contains", "metadata_digest_header :: ingestion_server.py"),
            ("contains", "metadataSha256() :: app/src/main/java/com/audio/lifelog/sync/SyncCoordinator.java"),
        ],
        "owner": "integration/v0.0.1 (PR #30, PR #31)",
    },
    {
        "name": "manual cleanup button",
        "markers": [("contains", "pruneNow :: app/src/main/java/com/audio/lifelog/retention/RetentionPruner.java")],
        "owner": "integration/v0.0.1 (PR #33)",
    },
    {
        "name": "CI test gating and unified auto-release",
        "markers": [
            ("file", ".github/workflows/release.yml"),
            ("file", "release/release-contract.json"),
            ("file", "release/release_contract.py"),
        ],
        "owner": "integration/v0.0.1 (PR #34, PR #35)",
    },
    {
        "name": "update check and install handoff",
        "markers": [
            ("file", "app/src/main/java/com/audio/lifelog/updates/UpdateChecker.java"),
            ("file", "app/src/main/java/com/audio/lifelog/updates/ApkInstallHandoff.java"),
            ("file", "app/src/main/java/com/audio/lifelog/updates/VerifiedApkContentProvider.java"),
        ],
        "owner": "integration/v0.0.1 (PR #36, PR #37)",
    },
]

NON_GOALS = [
    {
        "item": "Boot-time auto-restore / re-arm after reboot or force-stop",
        "policy": "Explicit non-goal per BuildPlan/INTENT.md (PR #29 closed; Android 14+ forbids BOOT_COMPLETED microphone foreground service launch).",
        "markers": [
            ("contains", "NO Boot-Time Auto-Restore :: .docs/build-plan/INTENT.md"),
            ("absent", "BOOT_COMPLETED :: app/src/main/AndroidManifest.xml"),
        ],
    }
]

DEVICE_ONLY = [
    {
        "step": "Real microphone, MediaRecorder muxing and all-day multi-hour chunk rotation",
        "close_with": "adb install -r app/build/outputs/apk/debug/app-debug.apk; grant RECORD_AUDIO and POST_NOTIFICATIONS; leave face-down across chunk limits; inspect adb shell run-as com.audio.lifelog ls -lR files/lifelog_recordings/",
    },
    {
        "step": "Real sensors, posture flips, haptic cues and notification drawer",
        "close_with": "adb shell dumpsys sensorservice; flip/lift the phone in a lit room; inspect vibration and adb shell dumpsys notification --noredact com.audio.lifelog",
    },
    {
        "step": "Real incoming phone call / audio focus interruption and on-device event log",
        "close_with": "place a real phone call or play conflicting audio during capture, then open Event Log and inspect exported timeline",
    },
    {
        "step": "Real in-session service kill restoration (after explicit manual arming)",
        "close_with": "adb shell am kill com.audio.lifelog while armed and confirm service restarts armed; after reboot/force-stop the app stays dormant until user launch by design (INTENT.md)",
    },
    {
        "step": "Real Wi-Fi rejoin auto-arm and runtime permission dialogs",
        "close_with": "adb shell dumpsys wifi | grep -i SSID; enable whitelist + rejoin auto-arm in Settings, leave and rejoin whitelisted SSID",
    },
    {
        "step": "Live phone-to-workstation transfer with dual digests and mDNS discovery",
        "close_with": "run LIFELOG_TOKEN=<local-secret> /usr/bin/python3 ingestion_server.py on the LAN, tap Sync Now on phone, and verify ~/Lifelog/Transcripts and the dashboard badge",
    },
    {
        "step": "Real GitHub release download, unknown-app-sources permission grant and in-place install",
        "close_with": "install a signed release build with lower versionCode, launch with autoCheckUpdatesOnLaunch on, accept update and approve OS install permission",
    },
    {
        "step": "CI publish of a signed APK and unified v* release on push to main",
        "close_with": "push to main and verify Actions test-gate then release job assets (lifelog-release.apk + version.json)",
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
          and defaults.get("preSharedTokenEmpty") is True
          and defaults.get("chunkMinutes") == 30
          and defaults.get("wifiAutoArmOnRejoin") is False
          and defaults.get("wifiAutoArmEffective") is False
          and defaults.get("autoCheckUpdatesOnLaunch") is True)
    check("dependency set has no cloud/telemetry/proprietary entry",
          dependencies.get("bannedMatches") == "")

    guard = load_json("01-guards/face-down.json")
    check("guards produced START, PAUSE, STOP with one metadata write",
          guard.get("commands") == ["START", "PAUSE", "STOP"]
          and guard.get("metadataWrites") == 1
          and guard.get("recordedSeconds") == 4)

    lifecycle = load_json("01-guards/v003-lifecycle.json")
    exported_path = Path(str(lifecycle.get("exportedPath", "")))
    check("v0.0.3 joined lifecycle exercised chunking, focus, call, restart, Wi-Fi auto-arm and export",
          lifecycle.get("stage") == "01-v003-lifecycle"
          and lifecycle.get("rotatedPartCount") == 2
          and lifecycle.get("chunkRotatedEvents") == 1
          and lifecycle.get("interruptionEvents") == 4
          and lifecycle.get("serviceRestartOutcome") == "RESTORED"
          and lifecycle.get("wifiDefaultOutcome") == "NO_ATTEMPT"
          and lifecycle.get("wifiOptInOutcome") == "ARMED"
          and exported_path.is_file())

    offload = load_json("02-offload.json")
    request = load_json("02-upload-bundle/request.json")
    receiver = load_json("03-receiver/verified.json")
    badge = load_json("04-badge.json")
    cleanup = load_json("04-cleanup-result.json")
    update = load_json("05-update.json")
    check("offload attempted exactly one unsynced part",
          offload.get("attempted") == 1 and offload.get("synced") == 0
          and offload.get("failed") == 1
          and offload.get("recordedStatus") == "FAILED")
    audio_digest = request.get("audioSha256", "")
    metadata_digest = request.get("metadataSha256", "")
    check("offload and upload bundle carry the same audio digest",
          bool(audio_digest) and offload.get("audioSha256") == audio_digest)
    check("offload and upload bundle carry the same metadata digest",
          bool(metadata_digest) and offload.get("metadataSha256") == metadata_digest)
    check("receiver verified BOTH audio and metadata digests over HTTP headers",
          receiver.get("status") == "verified"
          and receiver.get("sha256") == audio_digest
          and receiver.get("metadataSha256") == metadata_digest
          and receiver.get("metadataDigestVerifiedOnReceiver") is True
          and receiver.get("metadataBadDigestStatusCode") == 400)
    transcript = Path(str(receiver.get("transcript", "")))
    check("timestamped transcript document exists", transcript.is_file(), str(transcript))
    if transcript.is_file():
        document = json.loads(transcript.read_text(encoding="utf-8"))
        text = str(document.get("report", {}).get("segments", [{}])[0].get("text", ""))
        check("transcript contains real spoken words", bool(text.strip()), text)
        check("receiver transcript is bound to the verified digest",
              document.get("sha256") == audio_digest)
    check("dashboard badge transition Pending -> Synced observed from dual-digest SyncCoordinator receipt",
          badge.get("badgeBefore") == "Pending" and badge.get("badgeAfter") == "Synced"
          and badge.get("transitionObservedFromReceipt") is True
          and badge.get("metadataMismatchRejected") is True
          and badge.get("receiverSha256") == audio_digest
          and badge.get("receiverMetadataSha256") == metadata_digest)
    check("manual cleanup removed only the SYNCED part once",
          cleanup.get("automaticRemoved") == 0
          and cleanup.get("onDemandRemoved") == 1
          and cleanup.get("syncedAudioDeleted") is True
          and cleanup.get("pendingAudioRetained") is True
          and cleanup.get("failedAudioRetained") is True
          and cleanup.get("companionRetained") is True
          and cleanup.get("companionAudioPruned") == "true"
          and cleanup.get("badgeAfterCleanup") == "Audio pruned"
          and cleanup.get("repeatedTapRemoved") == 0)
    check("update check offered only a digest-verified newer version",
          update.get("checkStatus") == "UPDATE_AVAILABLE"
          and update.get("remoteVersionCode") == 42
          and update.get("digestMismatchRejected") is True
          and update.get("handoffOutcome") == "HANDED_OFF")
    check("install permission was untouched until the accept",
          update.get("permissionChecksBeforeAccept") == 0
          and update.get("permissionChecksAtHandoff") == 1
          and update.get("permissionRequests") == 0
          and update.get("installAction") == "android.intent.action.INSTALL_PACKAGE")
    check("synthetic update-bytes digest agrees across checker, fixture bytes and Python receipt",
          bool(update.get("apkSha256"))
          and "synthetic" in update.get("bytesKind", "")
          and receiver.get("apkSha256") == update.get("apkSha256")
          and receiver.get("apkDigestVerified") is True)

    for log, expected in (
        ("00-defaults.log", "BUILD SUCCESSFUL"),
        ("01-joined.log", "BUILD SUCCESSFUL"),
        ("03-cleanup.log", "BUILD SUCCESSFUL"),
        ("full-gradle.log", "BUILD SUCCESSFUL"),
    ):
        stage_ok(log, expected)
    chain_log = stage_ok("02-receiver.log", "OK")
    receiver_text = (ARTIFACTS / "02-receiver.log").read_text(encoding="utf-8", errors="replace")
    unittest_ok = bool(re.search(r"^OK(?: \(.*\))?$", receiver_text, re.MULTILINE))
    check("receiver stage unittest completed with an anchored OK line", unittest_ok)
    check("receiver stage consumed the JVM bundle", chain_log and unittest_ok
          and "verified " + audio_digest in receiver_text)
    stage_ok("full-python.log", "OK")

    junit = junit_counts()
    python_suite = unittest_counts("full-python.log")
    apk = REPO_DIR / "android/app/build/outputs/apk/debug/app-debug.apk"
    check("debug APK was assembled", apk.is_file(), str(apk))
    apk_bytes = apk.stat().st_size if apk.is_file() else 0

    present, gaps = [], []
    for behaviour in BEHAVIOURS:
        covered = all(marker_present(kind, value) for kind, value in behaviour["markers"])
        (present if covered else gaps).append({
            "behaviour": behaviour["name"],
            "owner": behaviour["owner"],
        })
    check("all integrated v0.0.3 behaviours are present with zero gaps",
          len(gaps) == 0, f"missing={[g['behaviour'] for g in gaps]}")

    for rule in NON_GOALS:
        ok = all(marker_present(kind, value) for kind, value in rule["markers"])
        check(f"non-goal enforced: {rule['item']}", ok, rule["policy"])

    report = {
        "ticket": "17-v003-acceptance-harness",
        "command": "./scripts/acceptance/acceptance-v003.sh",
        "pass": all(ok for _, ok, _ in CHECKS),
        "base": "integration/v0.0.1 (including PRs #22-#28, #30-#37; PR #29 closed as non-goal)",
        "stages": [
            "00 zero-bloat defaults and dependency set",
            "01 joined JVM scenario (guards, chunking, focus, call, restart, Wi-Fi auto-arm, event log/export, bundle, release check, install handoff)",
            "02 real dual-digest receiver verification, transcript and APK digest cross-check",
            "03 receiver receipt -> SyncCoordinator -> DashboardController badge -> manual cleanup",
            "full Gradle gate (clean test + APK)",
            "full Python unittest suite",
        ],
        "counts": {
            "junit": junit,
            "python_unittest": python_suite["tests"],
            "artifactChecks": len(CHECKS),
            "behavioursPresent": len(present),
            "behavioursMissing": len(gaps),
            "apk_bytes": apk_bytes,
        },
        "artifacts": {
            "defaults": "00-defaults.json",
            "dependencies": "00-dependencies.json",
            "guardTrace": "01-guards/face-down.json",
            "v003LifecycleTrace": "01-guards/v003-lifecycle.json",
            "uploadBundle": "02-upload-bundle/{part01.opus,part01.json,request.json}",
            "receiverReceipt": "03-receiver/verified.json",
            "transcript": str(transcript),
            "badge": "04-badge.json",
            "cleanup": "04-cleanup-result.json",
            "update": "05-update.json",
        },
        "fingerprints": {
            "audioSha256": audio_digest,
            "metadataSha256": metadata_digest,
            "apkSha256": update.get("apkSha256", ""),
            "crossCheckedAt": ["sender bundle", "in-process receiver", "transcript", "SyncCoordinator", "Python APK check"],
        },
        "evidenceBoundary": ("JVM/Robolectric observations and an in-process ASGI receiver with "
                             "real whisper inference over a committed fixture; no device, live "
                             "socket, router, GitHub download or installer was used."),
        "present": present,
        "gaps": gaps,
        "nonGoals": [{"item": n["item"], "policy": n["policy"]} for n in NON_GOALS],
        "deviceOnly": DEVICE_ONLY,
        "checks": [{"name": name, "passed": ok, "detail": detail}
                   for name, ok, detail in CHECKS],
    }
    target = ARTIFACTS / "acceptance-report.json"
    target.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    verdict = "PASS" if report["pass"] else "FAIL"
    print(f"v0.0.3 acceptance: {verdict} ({len(CHECKS)} artifact checks)")
    print(f"  junit:  {junit['suites']} suites / {junit['tests']} tests / "
          f"{junit['failures']} failures / {junit['errors']} errors / {junit['skipped']} skipped")
    print(f"  python: {python_suite['tests']} tests")
    print(f"  chain:  bundle {audio_digest[:12]}... + {metadata_digest[:12]}... -> receiver -> "
          f"transcript -> SyncCoordinator -> badge Synced -> cleanup -> Audio pruned -> install handoff")
    print(f"  apk:    {apk_bytes} bytes")
    print(f"  report: {target}")
    print(f"PRESENT IN THIS BASE ({len(present)}/{len(BEHAVIOURS)}):")
    for item in present:
        print(f"  + {item['behaviour']} [{item['owner']}]")
    print(f"GAPS ({len(gaps)}):")
    for item in gaps:
        print(f"  - {item['behaviour']} [{item['owner']}]")
    print("EXPLICIT NON-GOALS (BuildPlan/INTENT.md):")
    for item in NON_GOALS:
        print(f"  * {item['item']}: {item['policy']}")
    print("DEVICE-ONLY (never fabricated here):")
    for gap in DEVICE_ONLY:
        print(f"  - {gap['step']}")
        print(f"    close with: {gap['close_with']}")
    for name, ok, detail in CHECKS:
        if not ok:
            print(f"FAILED CHECK: {name}: {detail}", file=sys.stderr)
    return 0 if report["pass"] else 1


if __name__ == "__main__":
    sys.exit(main())
