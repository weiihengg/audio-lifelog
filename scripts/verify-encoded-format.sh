#!/usr/bin/env bash
# AUD-001-05 - hermetic Opus-in-Ogg encode probe.
#
# Generates a 2-second, 16 kHz, mono, 32 kbps-target Opus-in-Ogg stream with ffmpeg from a
# synthetic source (no microphone, no Android), then prints what ffprobe reads back from the
# bytes actually written to disk. A 16 kHz PCM WAV intermediate is probed first so the capture
# format is visible directly; the OpusHead of the final Ogg file is dumped to show where the
# 16 kHz input rate is stored (ffprobe reports 48 kHz at the Opus stream level by spec).
#
# WHAT THIS PROVES: the target container/codec parameters (Opus, Ogg, mono, a real 16 kHz
# input rate, ~32 kbps encode) are real and probeable on this host with the installed tools.
# WHAT IT DOES NOT PROVE: that Android's MediaRecorder produced such a stream on a device.
# That remains a device-only check through the production AndroidEncoderCapability path.

set -eu

FFMPEG="${FFMPEG:-ffmpeg}"
FFPROBE="${FFPROBE:-ffprobe}"

if ! command -v "$FFMPEG" >/dev/null 2>&1; then
    echo "verify-encoded-format.sh: ffmpeg not found (set FFMPEG=/path/to/ffmpeg)" >&2
    exit 1
fi
if ! command -v "$FFPROBE" >/dev/null 2>&1; then
    echo "verify-encoded-format.sh: ffprobe not found (set FFPROBE=/path/to/ffprobe)" >&2
    exit 1
fi

workdir="$(mktemp -d)"
trap 'rm -rf "$workdir"' EXIT
wav="$workdir/capture.wav"
ogg="$workdir/part.ogg"

echo "# === AUD-001-05 encoded-format probe (hermetic, on-host) ==="
echo "# host: $(uname -srm)"
echo "# ffmpeg: $("$FFMPEG" -version | head -n 1)"
echo "# ffprobe: $("$FFPROBE" -version | head -n 1)"

echo "# --- 1. source: 2 s of 16 kHz mono PCM (the capture format) ---"
echo "# generate: $FFMPEG -f lavfi -i sine=frequency=440:sample_rate=16000 -t 2 -ac 1 -c:a pcm_s16le capture.wav"
"$FFMPEG" -hide_banner -loglevel error -y \
    -f lavfi -i sine=frequency=440:sample_rate=16000 \
    -t 2 -ac 1 -c:a pcm_s16le "$wav"
echo "# source-probe: $FFPROBE -v error -show_entries stream=codec_name,sample_rate,channels,bit_rate -of default=noprint_wrappers=1 capture.wav"
"$FFPROBE" -v error \
    -show_entries stream=codec_name,sample_rate,channels,bit_rate \
    -of default=noprint_wrappers=1 "$wav"

echo "# --- 2. encode: Opus-in-Ogg targeting 32 kbps, 16 kHz mono input ---"
echo "# generate: $FFMPEG -i capture.wav -t 2 -c:a libopus -b:a 32k -vbr constrained -ar 16000 -ac 1 -f ogg part.ogg"
"$FFMPEG" -hide_banner -loglevel error -y \
    -i "$wav" -t 2 \
    -c:a libopus -b:a 32k -vbr constrained -ar 16000 -ac 1 \
    -f ogg "$ogg"

echo "# --- 3. probe the encoded file (five required fields) ---"
echo "# probe: $FFPROBE -v error -show_entries stream=codec_name,sample_rate,channels:format=format_name,bit_rate -of default=noprint_wrappers=1 part.ogg"
"$FFPROBE" -v error \
    -show_entries stream=codec_name,sample_rate,channels:format=format_name,bit_rate \
    -of default=noprint_wrappers=1 "$ogg"

echo "# --- 4. OpusHead extradata (where the 16 kHz input rate lives) ---"
echo "# dump: $FFPROBE -v error -show_entries stream=extradata -show_data part.ogg"
"$FFPROBE" -v error \
    -show_entries stream=extradata -show_data "$ogg"

echo "# NOTES: RFC 7845 fixes every Opus stream at 48 kHz, so ffprobe reports"
echo "# sample_rate=48000 for Opus regardless of the original capture rate. The 16 kHz"
echo "# input rate is stored in OpusHead bytes 12-15, little endian: 0x3e80 = 16000."
echo "# 32 kbps is the configured encoder target; the measured container bit_rate"
echo "# varies with content (this synthetic tone lands near the target). These bytes"
echo "# were produced by ffmpeg/libopus on this host - NOT by Android MediaRecorder."
