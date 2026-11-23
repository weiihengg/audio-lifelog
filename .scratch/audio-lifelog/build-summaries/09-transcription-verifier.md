# [AUD-001-09] Workstation transcription verifier

> Builder self-check only. No PR opened; target after merge is `integration/v0.0.1` (never `main`).
> Source: `ticket/09-transcription-verifier`, base `b4f4e85`, original build `0881f6c`.
> This revision is fix brief 1, applying Critique's six recommendations. QA/Critique scores are
> not asserted here; the flow's scoring agents score separately.

## Summary

`verify_audio.py` is a standalone local CLI. It probes the bytes with ffprobe (never the `.opus`
suffix), runs faster-whisper with `vad_filter=True` and word timestamps, and reports duration,
dropped-frame gaps, timestamped segments and mean word probability as text or `--json`.

Fix brief 1 deepened four internal seams without changing acceptance behaviour:
- `report_as_dict` is the one source of report field values; `render_text` formats that dict
  instead of re-deriving the same fields from `VerificationReport`.
- `vad_filter` is bound once in `FasterWhisperBackend.transcribe` and feeds both the
  `model.transcribe(...)` call and the emitted `Transcription.vad_filter`.
- The ffprobe seam moved to the data source: `FfprobeSource` returns ffprobe JSON and
  `SubprocessFfprobe` is the real adapter. An unknown OpusHead layout raises `AudioProbeError`
  (exit 3) instead of silently reporting rate `0`. A valid OpusHead with rate `0` ("unspecified"
  per RFC 7845) is still returned as data.
- `packets_from_ffprobe` is co-located with `detect_dropped_frames`; non-positive durations are
  excluded, so a missing `duration_time` cannot fabricate a gap.
- `--device` / `--compute-type` were removed; `--json` remains.
- Decisions and the ffprobe dependency are recorded in
  `docs/adr/0001-transcription-verifier-seams.md`.

```text
16 kHz mono Ogg-Opus (generated fixture or pulled part)
   -> FfprobeSource (ffprobe JSON: codec, container, OpusHead rate, packet PTS)
   -> probe_audio -> packets_from_ffprobe -> detect_dropped_frames
   -> FasterWhisperBackend.transcribe(vad_filter=True, word_timestamps=True)
   -> build_report -> report_as_dict (canonical) -> render_text / json.dumps
```

## Verification actually run

- `/usr/bin/python3 -m unittest discover -s tests -v` -- **30 tests, 0 failures** in 10.760 s;
  three `FixtureEndToEndTest` methods ran the real model (not skipped). Log:
  `evidence/09-tests-run.txt`.
- `python3 -m unittest discover -s tests -v` on the pip-less Python 3.14.9 venv -- **27 tests, 0
  failures, 1 class skipped** with an explicit install command; all fake-seam, injected-probe
  and container tests pass with stdlib only. Same log.
- `/usr/bin/python3 verify_audio.py --help` -- exit 0; usage lists only `audio`, `--model` and
  `--json`, confirming the two speculative flags are gone.
- Real CLI runs on a freshly generated fixture with `OPENAI_API_KEY`, `ANTHROPIC_API_KEY` and
  `HF_TOKEN` unset: default `base` text exit 0 and `--json` exit 0, exact transcript
  `The quick brown fox jumps over the lazy dog.`, `audio_duration_s: 2.9715`, `dropped_frames: 0`,
  `vad_filter: True`, `average_word_confidence: 0.8420092264811198`; a `--model tiny` run also
  exited 0 with `0.7510`. Log: `evidence/09-cli-run.txt`. The base and tiny models were already
  cached, so no download and no API key were needed.
- `/usr/bin/python3 -m py_compile verify_audio.py tests/test_verify_audio.py` and
  `bash -n scripts/make-verification-fixture.sh` -- exit 0.
- Independent two-axis review (Standards + Spec, fresh-context subagents) of the fix diff: no
  blocking findings. It caught two real non-blocking issues, both fixed before handoff -- a
  spec-valid OpusHead rate of `0` was being rejected as an unknown layout, and the ADR/README
  overstated "add a field in one edit reaches both renderers" when the human text layout still
  has its own line list. README evidence figures were also refreshed to match the new logs.
  The remaining notes are minor: a white-box contract test patches the public canonical
  serializer, and `probe_audio`'s second argument changed from a tool name to a data-source
  adapter (no in-repo caller used the old form; `FFPROBE` still selects the binary).

## Acceptance criteria -- evidence and gaps

- `[blocking]` Runs on a generated 16 kHz Opus sample with no API key.
  `scripts/make-verification-fixture.sh` produced a 2.97 s mono Ogg-Opus sample with ffmpeg/flite;
  both `base` runs had the three API-key variables unset and exited 0.
  Gap: the sample is host-synthesized, not a pulled Android part.
- `[blocking]` faster-whisper invoked with `vad_filter=True`.
  The single binding in `FasterWhisperBackend.transcribe` passes `vad_filter=vad_filter` to
  `model.transcribe` and the same value into the report.
  `FasterWhisperBackendTest.test_transcribe_enables_vad_and_word_timestamps` observes the kwargs
  at the injected factory seam; `test_reported_vad_filter_matches_value_passed_to_call` guards
  against call/report divergence. All real-model runs printed `vad_filter: True`.
- Output contains duration, dropped-frame detection, timestamped segments and average word
  confidence. The canonical dict carries all four; `test_text_output_contains_all_four_required_sections`,
  `test_json_report_roundtrips` and the real CLI logs assert their presence and values.
- Fixture test passes against a known sample.
  `FixtureEndToEndTest.test_real_faster_whisper_transcribes_the_spoken_fixture` ran the real
  model and asserted the spoken keywords; captured output contains the exact sentence.
  Gap: keyword assertions, not a WER benchmark.

## Known gaps

1. No device-produced recording was verified. Device path: `adb pull <filesDir>/lifelog_recordings/<part>.opus`,
   then `/usr/bin/python3 verify_audio.py <part>`.
2. `medium` was not exercised; no WER against a human transcript.
3. First run needs network to download the CTranslate2 model from HuggingFace (not an API key).
   With a cached model the verifier runs offline. If install/fetch fails, the fake-seam and
   output tests still pass but that host has no genuine transcription evidence.
4. Dropped-frame detection uses ffprobe packet PTS; the zero-drop result on the fixture is a
   clean baseline. A real corrupted artifact was not produced. OpusHead parsing still depends
   on ffprobe's `-show_data` hex-dump layout, but an unknown layout now fails loudly (ADR 0001).
5. `int8` CPU inference verified on this aarch64 host only; GPU paths untested.
6. `probe_audio(path, source=None)` replaced the old unused `ffprobe=` tool-name parameter; an
   external caller using that parameter would need to use `FfprobeSource`/`SubprocessFfprobe`
   or the `FFPROBE` environment variable.
7. Ticket 09 remains `approved-provisionally`; human invocation of this flow was treated as the
   go-ahead, and no ticket 01-08 or 10 file was changed.

## Files touched

New: `verify_audio.py`, `tests/test_verify_audio.py`, `scripts/make-verification-fixture.sh`,
`requirements-verify.txt`, `docs/adr/0001-transcription-verifier-seams.md`, evidence logs,
this summary.
Modified in fix brief 1: `verify_audio.py`, `tests/test_verify_audio.py`, `README.md`,
the two evidence logs, this summary; new ADR added.
No ticket 01-08 or 10 production/test file was changed.

## Merge danger

**Two-way** (correcting the earlier "One-way" label). Every change is additive: new standalone
Python files, a new ADR, an appended README section, refreshed evidence logs and two `.gitignore`
lines. Reverting is deletion -- there is no state-model, Android, Gradle or shared-module change
to unwind, and no production consumer imports these Python files. Cheap to roll back; low merge
risk. The ticket-05 codec contract is honoured: this consumer probes bytes and never infers codec
from `.opus`.
