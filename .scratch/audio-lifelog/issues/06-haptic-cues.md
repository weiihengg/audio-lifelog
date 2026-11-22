# 06: Haptic confirmation cues

**ticket-id:** AUD-001-06
**title:** Haptic confirmation cues
**type-tag:** [backend]
**quality-threshold:** 85
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** 02 - State machine

**What to build:** Double-pulse on recording start, single short pulse on resume, long buzz on finalize, driven by state transitions.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] Double-pulse fires exactly on RECORDING entry. **Evidence:** Test assertion on emitted cue sequence.
- [ ] Single short pulse fires on resume. **Evidence:** Test assertion on emitted cue sequence.
- [ ] Long buzz fires on finalize. **Evidence:** Test assertion on emitted cue sequence.
- [ ] No cue fires on DISARMED, false trigger, or repeated duplicate event. **Evidence:** Spurious-event test; zero cues asserted.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 85 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 85 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
