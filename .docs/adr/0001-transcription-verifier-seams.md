# ADR 0001 — Workstation transcription verifier seams

**Status:** Accepted
**Scope:** `verify_audio.py` (AUD-001-09), a standalone workstation CLI. No Android,
Gradle, state-model or shared production module is involved.

## Context

The verifier probes audio bytes with `ffprobe`, runs faster-whisper with Silero VAD,
and renders a report as text or JSON. Critique (AUD-001-09, 85/100) found that the
seams were sound but undocumented: a future explorer could not tell deliberate
decisions from accidents and was likely to re-litigate them. This ADR records the
choices so they are not reopened without a new decision.

## Decisions

1. **One canonical report contract.** `report_as_dict` is the single source of report
   field values. `render_text` is an adapter that reads those values from the dict instead of
   re-deriving them from `VerificationReport`, so text and JSON cannot disagree about a value.
   It does keep a human-readable line layout (labels, ordering, precision): a genuinely new
   field needs one edit in `report_as_dict` plus, only if it belongs in the human view, one
   line in `render_text`. What is removed is the duplicated derivation of the same field
   values, not the two renderers themselves — two adapters are a real seam.

2. **`vad_filter` is bound once.** `FasterWhisperBackend.transcribe` binds one local
   `vad_filter = True` that feeds both the `model.transcribe(...)` call and the
   emitted `Transcription.vad_filter`. The report therefore derives from the call
   and cannot drift from it via a second literal.

3. **The ffprobe seam is at the data source.** `FfprobeSource` has two methods,
   `stream_document(path)` and `packet_document(path)`, each returning raw ffprobe
   JSON. `SubprocessFfprobe` is the one production adapter; it owns the binary name
   (including the `FFPROBE` environment override) and both `ffprobe` invocations.
   `probe_audio(path, source=None)` accepts any source, so malformed, corrupted or
   version-shifted evidence is testable without a real binary. `run_verification`'s
   `probe` seam stays as-is; it is not changed here.

4. **The OpusHead layout is a declared foreign-adapter dependency.** Input rate is
   read from ffprobe's `-show_data` hex dump at bytes 12–15 of `OpusHead` (RFC 7845
   reports Opus streams at 48 kHz). We depend on ffprobe's two-space hex-column
   layout. An absent or unrecognisable header raises `AudioProbeError` (CLI exits
   with `EXIT_MEDIA`) instead of silently reporting `opus_input_rate_hz: 0`. A
   layout change is loud, not a clean-looking wrong report.

5. **Packet extraction is co-located with gap detection.** `packets_from_ffprobe`
   sits next to `detect_dropped_frames` and upholds its invariant: every
   `PacketTiming.duration` must be positive. Packets missing a numeric, positive
   `duration_time` are excluded, not defaulted to `0.0`, which would fabricate
   gaps in a contiguous stream.

6. **The `model_factory` seam is deliberate but internal.** It injects
   `WhisperModel`'s constructor into `FasterWhisperBackend` so tests observe the
   exact construction and `transcribe` arguments without mocking a private method.
   It is not a general backend plug-in seam: one production adapter exists, so it
   carries WhisperModel's constructor shape. A second real backend adapter may
   justify deepening `run_verification`'s backend seam; until then, YAGNI.

7. **CLI surface is minimal.** `--json` stays: it makes the report contract
   assertable and pays for itself. `--device` and `--compute-type` were dropped:
   no caller needs them, CPU `int8` defaults cover this host, and a flag would be a
   compatibility commitment to one backend's construction. Re-add only with a real
   caller.

## ffprobe dependency (for future maintainers)

- Runtime binary: `ffprobe` (override with `FFPROBE=/path/to/ffprobe`), invoked by
  `SubprocessFfprobe` only. `ffmpeg`/`flite` are needed only by the fixture script,
  not by the verifier itself.
- `-show_data` layout: two-space separation between hex groups and the ASCII
  column. This is the assumption in `parse_opus_input_rate`; failure is loud.
- No Python package installs `ffprobe`; it comes from the host OS.

## Consequences

- Adding a report field's data is a one-place edit; showing it in the human text
  view costs one additional formatting line. The values themselves have one derivation.
- Corrupt-evidence tests use injected JSON documents; they do not skip on hosts
  without `ffprobe`, unlike the real-binary container-probe integration tests.
- An ffprobe version that changes the hex-dump layout breaks the CLI loudly, by
  design, on Opus parts; non-Opus parts are unaffected.
- The dropped flags can be restored without migration if a GPU caller appears.

This ADR records decisions only; it changes no acceptance criterion. `--json`,
real `vad_filter=True` inference, the four report sections and the known-sample
fixture test are unchanged.
