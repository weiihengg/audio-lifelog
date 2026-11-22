# 03: Sensor fusion adapter

**ticket-id:** AUD-001-03
**title:** Sensor fusion adapter
**type-tag:** [backend]
**quality-threshold:** 90
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** 02 - Pure debounce state machine

**What to build:** Gravity/proximity/accelerometer adapter that emits face-down events into the state machine, with fake-sensor tests.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] Gravity condition Z <= -8.5 m/s^2 is enforced. **Evidence:** Fake sensor test at Z = -8.4 and -8.6.
- [ ] [blocking] Proximity condition NEAR / 0.0 cm is enforced. **Evidence:** Fake proximity test at FAR and NEAR.
- [ ] Accelerometer variance < 0.05 m/s^2 sustained over a sliding window of >= 3.0 s is enforced. **Evidence:** Fake variance series crossing the threshold at 3.0 s.
- [ ] Momentary surface vibration does not produce a face-down event. **Evidence:** Fake tap/vibration series; zero events asserted.
- [ ] Events flow into the state machine through the injected input interface. **Evidence:** Integration test with fake event source.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 90 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 90 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
