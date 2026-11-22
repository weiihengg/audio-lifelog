# 09: Workstation transcription verifier

**ticket-id:** AUD-001-09
**title:** Workstation transcription verifier
**type-tag:** [data-pipeline]
**quality-threshold:** 90
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** 05 - Audio/storage

**What to build:** Standalone verify_audio.py using faster-whisper with Silero VAD on 16 kHz Opus, reporting duration, dropped frames, timestamps and confidence.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] Script runs on a generated 16 kHz Opus sample with no API key. **Evidence:** CLI invocation and exit code.
- [ ] [blocking] faster-whisper is invoked with vad_filter=True. **Evidence:** Code inspection plus run log.
- [ ] Output contains audio duration, dropped-frame detection, timestamped segments, and average word confidence. **Evidence:** Captured stdout/file assertion.
- [ ] Fixture test passes against a known sample. **Evidence:** Test name and result.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 90 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 90 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
