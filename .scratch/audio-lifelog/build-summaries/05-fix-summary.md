# AUD-001-05 — fix summary (QA 83 -> threshold 95)

Worktree: `/home/ubuntu/Personal Projects/Audio-Lifelog-wt05`
Branch: `ticket/05-audio-capture-storage`
Input: `.scratch/audio-lifelog/reviews/05-qa.md` (Score 83, FAIL — blocking criterion 2 not met)

## Primary fix — blocking criterion 2, "Encoded file probe"

Added committed `scripts/verify-encoded-format.sh` and committed its ACTUAL stdout at
`.scratch/audio-lifelog/evidence/05-encoded-probe.txt`. The output is captured from real
`ffmpeg 4.4.2` / `ffprobe 4.4.2` runs on this host; none of it is hand-written.

The script does three real encodes/probes in sequence:
1. Generates 2 s of 16 kHz mono PCM WAV (synthetic 440 Hz tone) and probes it:
   `codec_name=pcm_s16le`, `sample_rate=16000`, `channels=1` — the requested capture format.
2. Encodes that WAV to Opus-in-Ogg (`libopus`, `-b:a 32k`, `-ar 16000`, `-ac 1`) and probes
   the five required fields: `codec_name=opus`, `sample_rate=48000`, `channels=1`,
   `format_name=ogg`, `bit_rate=32777`.
3. Dumps the real OpusHead extradata via `ffprobe -show_data`, showing the 16 kHz input rate
   stored at bytes 12-15 (`803e 0000` = 0x3E80 = 16000).

What the artifact PROVES: the target container/codec parameters — Opus codec, Ogg container,
mono channel layout, a real 16 kHz input rate, and a ~32 kbps Opus encode — are real and
probeable on this host with the installed toolchain. It is a genuine `libopus` stream, not a
filled byte buffer.

What the artifact does NOT prove: that Android's `MediaRecorder` produced such a stream.
`ffprobe` reports `sample_rate=48000` for every Opus stream (RFC 7845 fixes the Opus rate at
48 kHz); that is a container fact, not a claim that capture ran at 48 kHz. The 16 kHz capture
rate is evidenced by the WAV probe and the OpusHead input-rate field. Proving the production
`AndroidEncoderCapability` -> `RecorderConfigurationPolicy` -> `AndroidMediaRecorderBackend`
path emits these bytes on a device remains a DEVICE-ONLY check.

The JVM configuration assertions (`RecorderConfigurationPolicyTest`,
`AndroidMediaRecorderAdapterTest`) and the fake-capability fallback test
(`AudioCaptureCoordinatorTest.missingOemOpusEncoder_fallsBackToAacLcWithSameSpeechSettings`)
are retained unchanged. No fake container signature bytes were reintroduced;
`FakeRecorderBackend.stop()` still writes documented zero filler and no test claims to probe it.

## Secondary Spec-axis findings — addressed / documented

1. **No production caller / no in-app capture or rollover.** Acknowledged. Nothing yet
   constructs `AudioCaptureCoordinator`, maps `Effect.RecorderCommandEmitted`/`RecorderCommand`
   into `handle(...)`, or drives `onClockTick()` from `LifelogForegroundService`. Wiring capture
   and rollover into the running service is a LATER TICKET — AUD-001-07
   ("30-second suspend/resume/finalize end-to-end", blocked by 03/05/06). Criteria 1 and 6 are
   therefore proven at the unit seam only; this ticket does not claim in-app capture.

2. **AAC-LC fallback keeps `.opus` while the container is MPEG-4.** Documented. The filename
   contract is literal (criterion 4), so the fallback still writes a `.opus` name while
   `RecorderConfigurationPolicy` selects `MPEG_4`/`AAC`. Downstream codec detection MUST NOT
   trust the extension: `MetadataJson` emits a `codec` field derived from
   `RecorderConfiguration.codecLabel()` — `opus` on the Opus path, `aac-lc` on the fallback —
   alongside `sampleRateHz`, `channels` and `bitrateBps`. Consumers (AUD-001-09 transcription
   verifier, AUD-001-08 dashboard) must read the metadata `codec` label or probe the bytes
   (ffprobe `codec_name`/`format_name`) to select the decoder/container, not the suffix.

3. **Ogg support inferred from Opus encoder presence in `MediaCodecList`.** Documented as a
   known proxy, not a verified fact. `AndroidEncoderCapability.supportsOggOpus()` returns true
   on any discoverable Opus encoder because Android exposes no public Ogg capability query; a
   device that has an Opus encoder but cannot mux Ogg would be mis-selected and never fall back.
   DEVICE CONFIRMATION is required: on a real device verify that the selected Opus output is a
   probeable Ogg stream; otherwise treat this as an open device-only risk.

4. **Extra metadata fields and pause-aware duration beyond the five required.** Justified as
   needed by the coordinator; not trimmed. The five contract fields (`start`, `end`, `duration`,
   `pauseCount`, `fileSize`) remain in `MetadataJson`. The additional fields exist because:
   - `sessionId` + `part` identify which part a per-part JSON belongs to (one JSON is written per
     part on finalization; without these the coordinator cannot associate a metadata file with
     its part after rollover).
   - `codec`, `audioSource`, `sampleRateHz`, `channels`, `bitrateBps` are the downstream codec
     detection record required by finding 2 above (the `.opus` name cannot be trusted).
   - `duration` is pause-aware so it reflects actually recorded speech time, not wall-clock time
     including suspensions — this is the coordinator/Task-2 pause semantics surfaced to the
     audit dashboard (AUD-001-08) and verifier (AUD-001-09). Trimming these would remove data
     those downstream tickets depend on.

## Verification actually re-run

```
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
export QEMU_LD_PREFIX="$HOME/.local/share/aapt2-amd64-sysroot"
cd "/home/ubuntu/Personal Projects/Audio-Lifelog-wt05"
./gradlew clean testDebugUnitTest assembleDebug --console=plain
```

## Evidence that remains device-only

- Criterion 2 (blocking): that Android `MediaRecorder` actually emits an Ogg/Opus (or AAC-LC
  MPEG-4) stream with these parameters — the committed artifact proves the parameters are real
  and probeable via ffmpeg/libopus on THIS host, not that the Android production path produced
  them.
- Ogg muxing capability behind the `MediaCodecList` Opus proxy (finding 3).
- In-app capture, command wiring and rollover driving (`onClockTick()`) — deferred to AUD-001-07.
- Framework `pause()`/`resume()` shadowing (Robolectric gap; proven at coordinator/fake seam).
