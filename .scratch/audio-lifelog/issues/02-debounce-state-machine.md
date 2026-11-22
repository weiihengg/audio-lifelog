# 02: Pure debounce state machine + JVM test seam

**ticket-id:** AUD-001-02
**title:** Pure debounce state machine + JVM test seam
**type-tag:** [backend]
**quality-threshold:** 100
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** None (can start immediately)

**What to build:** Deterministic domain engine driven by injected posture and timer events, asserting transitions and emitted recorder/haptic commands without Android hardware.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] Arming from DISARMED transitions to IDLE. **Evidence:** DebounceStateMachineTest: arming case passes.
- [ ] [blocking] IDLE + face-down + covered + stillness transitions to RECORDING and emits recorder start plus double-pulse. **Evidence:** Test method name and assertion output.
- [ ] Phone lift transitions immediately to SUSPENDED and emits recorder pause. **Evidence:** Test with lift event; pause command asserted.
- [ ] Replacement face-down before 30 s transitions to RECORDING, emits resume plus single pulse, and keeps the same session id. **Evidence:** Test at 29 s with session id assertion.
- [ ] TimerTick at 31 s transitions through FINALIZED to IDLE, emits stop plus long pulse, and writes metadata once. **Evidence:** Test at 31 s; command sequence and metadata write count asserted.
- [ ] No recorder command is emitted while DISARMED or on a false trigger. **Evidence:** Test with spurious events; zero commands asserted.
- [ ] Every test runs on the JVM with no Android device. **Evidence:** Test task output on workstation.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 100 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 100 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
