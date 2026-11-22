# 05: Audio capture, app-private storage & rollover

**ticket-id:** AUD-001-05
**title:** Audio capture, app-private storage & rollover
**type-tag:** [backend]
**quality-threshold:** 95
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** 02 - State machine

**What to build:** VOICE_RECOGNITION capture at 16 kHz mono 32 kbps Opus in app-private storage with the naming contract, atomic metadata JSON, and 60-minute part rollover.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] AudioSource.VOICE_RECOGNITION is used. **Evidence:** Recorder configuration assertion in test.
- [ ] [blocking] Output is 16 kHz mono at 32 kbps in Ogg/Opus, with AAC-LC fallback when the OEM encoder is absent. **Evidence:** Encoded file probe; fallback path asserted with fake encoder capability.
- [ ] [blocking] Files exist only in filesDir/lifelog_recordings/. **Evidence:** Filesystem listing; no file in public or media storage.
- [ ] Naming follows LIFELOG_<YYYYMMDD_HHMMSS>_<session_id>_part<NN>.opus. **Evidence:** Created filename assertion.
- [ ] Metadata JSON is written atomically on finalization with start, end, duration, pause count, and file size. **Evidence:** JSON field assertion; no partial file observed.
- [ ] A 60-minute continuous session rolls into part02. **Evidence:** Simulated clock test; two files asserted.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 95 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 95 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
