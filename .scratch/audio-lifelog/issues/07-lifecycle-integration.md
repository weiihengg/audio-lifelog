# 07: 30-second suspend/resume/finalize end-to-end

**ticket-id:** AUD-001-07
**title:** 30-second suspend/resume/finalize end-to-end
**type-tag:** [backend]
**quality-threshold:** 95
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** 03 - Sensor fusion; 05 - Audio/storage; 06 - Haptics

**What to build:** Full lifecycle demo: lift pauses immediately, replacement within 30 s resumes into the same file, and a longer absence finalizes it.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] Lift emits pause within one sensor event cycle (<= 500 ms). **Evidence:** Timed integration run with simulated posture events.
- [ ] [blocking] Replacement at < 30 s resumes into the same file with no second file created. **Evidence:** File listing and session id assertion.
- [ ] Absence > 30 s finalizes and writes metadata exactly once. **Evidence:** Metadata write count assertion.
- [ ] Recorder command sequence is start, pause, resume, stop with no duplicates. **Evidence:** Command log assertion.
- [ ] The full sequence is reproducible on emulator with injected sensor events. **Evidence:** Recorded run log.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 95 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 95 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
