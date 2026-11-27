#!/usr/bin/env bash
# One reproducible v0.0.3 acceptance run over the behaviours actually in this base.
#
# Usage:  ./scripts/acceptance-v003.sh
#
# Stages: zero-bloat defaults -> joined JVM scenario (guards, bundle, release check, install
#         handoff) -> real receiver + transcript + APK digest -> receiver receipt, badge and
#         manual cleanup -> full Gradle gate -> full Python suite -> artifact report and gaps.
#
# Every stage writes a real artifact under .scratch/audio-lifelog-v003/evidence/acceptance/.
# No device, live socket, router, GitHub download, mDNS responder, cloud account or installer is
# used or claimed. Missing v003 behaviours are printed with their owning branch/PR and closing
# command by the final report stage.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
ARTIFACTS="$REPO_DIR/.scratch/audio-lifelog-v003/evidence/acceptance"

export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
export QEMU_LD_PREFIX="$HOME/.local/share/aapt2-amd64-sysroot"
export ANDROID_HOME=/home/ubuntu/Android/Sdk
export LIFELOG_REPO_DIR="$REPO_DIR"
export LIFELOG_ACCEPTANCE_DIR="$ARTIFACTS"
export HF_HUB_OFFLINE=1
export LIFELOG_MODEL=tiny

cd "$REPO_DIR"

# Guard the recursive clear so no other directory can ever be targeted.
case "$ARTIFACTS" in
    */.scratch/audio-lifelog-v003/evidence/acceptance) ;;
    *) echo "refusing to clear unexpected artifact path: $ARTIFACTS" >&2; exit 1 ;;
esac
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
    --tests 'com.audio.lifelog.acceptance.AcceptanceZeroBloatTest'
stage 01-joined gradle testDebugUnitTest \
    --tests 'com.audio.lifelog.acceptance.AcceptanceJoinedScenarioTest'
stage 02-receiver /usr/bin/python3 tests/acceptance_chain_v003.py
stage 03-cleanup gradle testDebugUnitTest \
    --tests 'com.audio.lifelog.acceptance.AcceptanceCleanupAndHandoffTest'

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
/usr/bin/python3 tests/acceptance_v003.py
