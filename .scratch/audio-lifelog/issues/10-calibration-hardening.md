# 10: Calibration & OEM hardening

**ticket-id:** AUD-001-10
**title:** Calibration & OEM hardening
**type-tag:** [infra]
**quality-threshold:** 85
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** 07 - Lifecycle integration

**What to build:** Stillness threshold calibrated on two desk surfaces, AAC-LC fallback verified, and foreground-service resilience checks recorded.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] Variance threshold is calibrated on at least two distinct desk surfaces. **Evidence:** Calibration log with both surfaces.
- [ ] AAC-LC fallback works where hardware Opus encoding is unavailable (or the constraint is documented). **Evidence:** Device run log or documented limitation.
- [ ] Foreground service survives low-memory conditions. **Evidence:** Observed run under memory pressure.
- [ ] Threshold values are defined in one place, not repeated across modules. **Evidence:** Code inspection.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 85 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 85 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
