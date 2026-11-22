# [AUD-001-09] Workstation transcription verifier

> Builder self-check only. No PR opened; target after merge is `integration/v0.0.1` (never `main`).
> Source: `ticket/09-transcription-verifier`, base `b4f4e85`. QA/Critique scores are not asserted
> here; the flow's scoring agents score separately.

## Summary

`verify_audio.py` is a standalone local CLI. It probes the bytes with ffprobe (never the `.opus`
suffix), runs faster-whisper with `vad_filter=True` and word timestamps, and reports duration,
dropped-frame gaps, timestamped segments and mean word probability as text or `--json`. A
`model_factory` seam makes the exact faster-whisper call observable without mocking internals.

```text
16 kHz mono Ogg-Opus (generated fixture or pulled part)
   -> probe_audio (ffprobe bytes: codec, container, OpusHead rate, packet PTS)
   -> detect_dropped_frames (packet timeline gaps)
   -> FasterWhisperBackend.transcribe(vad_filter=True, word_timestamps=True)
   -> build_report -> render_text / report_as_dict
```

## Verification actually run

- `/usr/bin/python3 -m unittest discover -s tests -p 'test_verify_audio.py' -v` -- **21 tests, 0
  failures** in 10.9 s, three of them CLI subprocess runs that generate a speech-bearing fixture
  and invoke the real model. Log: `evidence/09-tests-run.txt`.
- `python3` (pip-less Python 3.14 venv) -- 18 tests, 0 failures, 1 class skipped with an explicit
  install command; the fake-backend seams and container-probe tests pass with stdlib only.
- Real CLI runs with API-key variables unset: `--model tiny` exit 0 and the default `base` exit 0,
  both with `vad_filter: True`, `audio_duration_s: 2.9715`, `dropped_frames: 0`, timestamped
  segments and `average_word_confidence` (0.7510 tiny / 0.8420 base). Log: `evidence/09-cli-run.txt`.
- `py_compile` on both Python files and `bash -n` on the fixture script passed.
- Self code-review (Standards + Spec, parallel fresh subagents): no hard documented-standard
  breach. Standards flagged three unsupported README claims (fixed), an unused probe seam (now
  covered by `test_run_verification_wires_probe_and_backend`), an impossible None branch and a
  duplicated codec conditional (both removed), plus judgement calls left in place: the two
  renderers restate the report contract, and OpusHead parsing depends on ffprobe's hex-dump layout
  (recorded in README). Spec flagged the `tiny`-only evidence (closed with a real `base` run),
  unrequested CLI knobs (justified in README: `--json` for assertions, device/compute type for
  host portability), and keyword-only fixture checking (recorded as a bounded claim).
- The provisional-approval hard gate is a process item, not a code defect: the human explicitly
  invoked Task 9 in tonight's flow, so the build used the settled canonical model and changed no
  state-model file, exactly as ticket 08's summary records.

## Acceptance criteria -- evidence and gaps

- `[blocking]` Runs on a generated 16 kHz Opus sample with no API key.
  `scripts/make-verification-fixture.sh` produces the 2.97 s mono Ogg-Opus sample with ffmpeg/flite;
  both CLI runs had `OPENAI_API_KEY`, `ANTHROPIC_API_KEY` and `HF_TOKEN` unset and exited 0.
  Gap: the sample is host-synthesized, not a pulled Android part.
- `[blocking]` faster-whisper invoked with `vad_filter=True`.
  Code inspection: `verify_audio.py` `FasterWhisperBackend.transcribe` passes it literally.
  `FasterWhisperBackendTest.test_transcribe_enables_vad_and_word_timestamps` observes the kwargs at
  the injected factory seam. Run log prints `vad_filter: True` on both real-model runs.
- Output contains duration, dropped-frame detection, timestamped segments and average word
  confidence. `test_text_output_contains_all_four_required_sections` and
  `test_json_report_roundtrips` assert the labels/fields; `09-cli-run.txt` shows real values.
- Fixture test passes against a known sample.
  `FixtureEndToEndTest.test_real_faster_whisper_transcribes_the_spoken_fixture` runs the real
  model and asserts the spoken keywords; the captured `base` output contains the exact sentence.
  Gap: keyword/ground-truth assertions, not a WER benchmark.

## Known gaps

1. No device-produced recording was verified. Device path: `adb pull <filesDir>/lifelog_recordings/<part>.opus`,
   then `/usr/bin/python3 verify_audio.py <part>`.
2. `medium` was not exercised; no WER against a human transcript.
3. First run needs network to download the CTranslate2 model from HuggingFace (not an API key);
   model inference is device/network dependent on a fresh host. If installation or model fetch
   fails, the CLI and its fake-backend orchestration/output seams still build and test, but no
   genuine transcription evidence exists on that host until
   `/usr/bin/python3 -m pip install --user -r requirements-verify.txt` succeeds and the model is cached.
4. Dropped-frame detection uses ffprobe packet PTS; the detector is tested with a synthetic gap,
   not a real corrupted artifact. OpusHead parsing depends on ffprobe hex-dump spacing.
5. `int8` CPU inference verified on this aarch64 host only; GPU paths untested.
6. Ticket 09 remains `approved-provisionally`; human invocation of tonight's flow was treated as
   the go-ahead, and no ticket 01-08 or 10 file was changed. QA/Critique have not scored it.

## Files touched

New: `verify_audio.py`, `tests/test_verify_audio.py`, `scripts/make-verification-fixture.sh`,
`requirements-verify.txt`, `evidence/09-cli-run.txt`, `evidence/09-tests-run.txt`, this summary.
Modified: `README.md` (new AUD-001-09 evidence section), `.gitignore` (Python caches only).
No ticket 01-08 or 10 production/test file was changed.

## Merge danger

One-way. All changes are new standalone Python files plus an appended README section and two
`.gitignore` lines; no Android source, Gradle config or shared Python module was touched. The
ticket-05 codec contract is honoured: this consumer probes bytes and never infers codec from `.opus`.
