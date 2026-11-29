#!/usr/bin/env bash
# One reproducible v0.0.2 acceptance run.
#
# Usage:  ./scripts/acceptance-v002.sh
#
# Stages: zero-bloat defaults -> four context guards -> unsynced offload bundle ->
#         real receiver verification + transcript -> dashboard badge ->
#         full Gradle gate -> full Python suite -> artifact report.
#
# Every stage writes a real artifact under .scratch/audio-lifelog-v002/evidence/acceptance/.
# No device, live socket, router, mDNS responder or cloud account is used or claimed.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
ARTIFACTS="$REPO_DIR/.scratch/audio-lifelog-v002/evidence/acceptance"

export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
export QEMU_LD_PREFIX="$HOME/.local/share/aapt2-amd64-sysroot"
export ANDROID_HOME=/home/ubuntu/Android/Sdk
export LIFELOG_REPO_DIR="$REPO_DIR"
export LIFELOG_ACCEPTANCE_DIR="$ARTIFACTS"
export HF_HUB_OFFLINE=1
export LIFELOG_MODEL=tiny

cd "$REPO_DIR"
rm -rf "$ARTIFACTS"
mkdir -p "$ARTIFACTS"

fail() {
    echo "ACCEPTANCE FAILED: $1" >&2
    echo "Logs and artifacts: $ARTIFACTS" >&2
    exit 1
}

stage() {
    local name="$1"
    shift
    echo "[acceptance] $name ..."
    if ! "$@" > "$ARTIFACTS/$name.log" 2>&1; then
        echo "--- $name.log (tail) ---" >&2
        tail -n 40 "$ARTIFACTS/$name.log" >&2
        fail "$name"
    fi
    echo "[acceptance] $name: PASS"
}

gradle() {
    ./gradlew "$@" --offline --console=plain
}

stage 00-defaults gradle testDebugUnitTest \
    --tests 'com.audio.lifelog.acceptance.AcceptanceZeroBloatDefaultsTest'
stage 01-guards gradle testDebugUnitTest \
    --tests 'com.audio.lifelog.acceptance.AcceptanceGuardChainTest'
stage 02-offload gradle testDebugUnitTest \
    --tests 'com.audio.lifelog.acceptance.AcceptanceOffloadBundleTest'
stage 03-receiver /usr/bin/python3 tests/acceptance_chain.py -v
stage 04-badge gradle testDebugUnitTest \
    --tests 'com.audio.lifelog.dashboard.AcceptanceBadgeTest'

echo "[acceptance] full-gradle (clean test + APK) ..."
if ! gradle clean testDebugUnitTest assembleDebug \
        > "$ARTIFACTS/full-gradle.log" 2>&1; then
    tail -n 40 "$ARTIFACTS/full-gradle.log" >&2
    fail "full Gradle gate"
fi
echo "[acceptance] full-gradle: PASS"

echo "[acceptance] full-python ..."
if ! /usr/bin/python3 -m unittest discover -s tests -v \
        > "$ARTIFACTS/full-python.log" 2>&1; then
    tail -n 40 "$ARTIFACTS/full-python.log" >&2
    fail "full Python suite"
fi
echo "[acceptance] full-python: PASS"

echo "[acceptance] report ..."
/usr/bin/python3 tests/acceptance_report.py
