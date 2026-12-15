#!/usr/bin/env bash
# AUD-001-09 -- generate the deterministic, speech-bearing verification fixture.
#
# Synthesizes a short spoken phrase with ffmpeg's flite filter at 16 kHz mono,
# then encodes it as 32 kbps Opus in Ogg -- the v0.0.1 capture container/codec.
# No microphone, no Android, no API key is involved.
#
# WHAT THIS PROVES: a real, decodable 16 kHz mono Ogg-Opus artifact with known
# spoken content exists on this host for verify_audio.py to transcribe.
# WHAT IT DOES NOT PROVE: that Android MediaRecorder produced such a stream.

set -eu

FFMPEG="${FFMPEG:-ffmpeg}"
FFPROBE="${FFPROBE:-ffprobe}"
PHRASE="${LIFELOG_FIXTURE_PHRASE:-the quick brown fox jumps over the lazy dog}"
OUT="${1:-verification-fixture.opus}"

if ! command -v "$FFMPEG" >/dev/null 2>&1; then
    echo "make-verification-fixture.sh: ffmpeg not found (set FFMPEG=/path/to/ffmpeg)" >&2
    exit 1
fi

"$FFMPEG" -hide_banner -loglevel error -y \
    -f lavfi -i "flite=text='${PHRASE}':voice=slt" \
    -ar 16000 -ac 1 -c:a libopus -b:a 32k -f ogg "$OUT"

echo "# fixture: $OUT"
echo "# phrase: $PHRASE"
echo "# ffmpeg: $("$FFMPEG" -version | head -n 1)"
echo "# generate: $FFMPEG -f lavfi -i \"flite=text='${PHRASE}':voice=slt\" \\"
echo "#   -ar 16000 -ac 1 -c:a libopus -b:a 32k -f ogg $OUT"
if command -v "$FFPROBE" >/dev/null 2>&1; then
    echo "# ffprobe:"
    "$FFPROBE" -v error \
        -show_entries stream=codec_name,sample_rate,channels:format=format_name,duration \
        -of default=noprint_wrappers=1 "$OUT"
fi
echo "# NOTES: ffprobe reports Opus at 48 kHz by RFC 7845; the 16 kHz input rate"
echo "# lives in OpusHead bytes 12-15 and is parsed by verify_audio.py."
