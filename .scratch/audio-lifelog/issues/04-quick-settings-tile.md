# 04: Quick Settings tile + arm/disarm lifecycle

**ticket-id:** AUD-001-04
**title:** Quick Settings tile + arm/disarm lifecycle
**type-tag:** [infra]
**quality-threshold:** 85
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** 01 - Scaffold; 02 - State machine

**What to build:** One-gesture arm/disarm from the OS Quick Settings tile, with sensors dormant while disarmed and state reflected in the notification.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] Tapping the tile arms and disarms without opening the app. **Evidence:** Emulator tile interaction; state dump before and after.
- [ ] [blocking] No sensor listener is registered while DISARMED. **Evidence:** Service state dump in DISARMED.
- [ ] Notification text reflects armed vs recording state. **Evidence:** Notification dump in both states.
- [ ] Disarming while RECORDING finalizes the active session cleanly. **Evidence:** Session metadata exists after disarm.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 85 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 85 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
