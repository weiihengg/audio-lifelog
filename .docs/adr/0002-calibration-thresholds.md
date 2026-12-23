# ADR 0002 — Single owner for calibration thresholds and the stillness window

**Status:** Accepted for v0.0.1. **One human decision is explicitly still open** (see
"Open decision" below). This ADR records the provisional choice; it does not ratify it.
**Scope:** calibration and sensor-fusion thresholds (AUD-001-10). No state-model behaviour is
changed by this ADR.

## Context

Critique N-1 (AUD-001-03) and the follow-up review both found that the stillness window had no
single owner:

- `DebounceStateMachine` declared `long STILLNESS_WINDOW_SECONDS = 3`,
- `SensorFusionAdapter` declared `double STILLNESS_WINDOW_SECONDS = 3.0`,
- `StillnessWindow` received a `double` window from the adapter and its Javadoc named a third
  value,
- `INTENT.md:78` specifies `>= 5` continuous seconds, while `Build_V0.0.1` §2 and ticket 03
  specify `>= 3.0 s`.

That split is a silent-break trap: if only the state machine were changed to 5 s, the adapter's
3 s trailing window could never produce a 5 s span, so detection would stop without an error.

## Decisions

1. **One owner.** `com.audio.lifelog.calibration.CalibrationThresholds` is the only class that
   declares sensor-fusion threshold values: variance limit, stillness window, gravity-Z limit,
   proximity-NEAR limit. `DebounceStateMachine` and `SensorFusionAdapter` import it; neither keeps
   a mirrored literal. `StillnessWindow` takes the window as a constructor value and no longer
   names a number in its contract.

2. **Canonical stillness window = 3.0 s.** This is the value in the accepted v0.0.1 specification
   (`Build_V0.0.1` §2), in ticket 03's acceptance criteria, and in the behaviour that passed QA
   for tickets 02, 03 and 07. `INTENT.md` describes the system's "very broad scope" and places the
   5 s figure in a Phase-1 narrative; it was never ratified into v0.0.1. Adopting 5 s here would
   silently change a shipped, tested behaviour — the exact failure mode the task forbids. The
   3.0 s value is therefore canonized *as the current behaviour*, not as a resolved answer to the
   underlying spec conflict.

3. **Variance limit = 0.05 m/s².** One value, calibrated for v0.0.1 by replaying two distinct
   desk-surface profiles through the public fusion seam (see
   `evidence/10-calibration-log.txt`). The production-window (trailing 3 s) REST variances were
   0.001242 (rigid wood desk) and 0.019866 (cloth mousepad); the disturbed variances were 0.454376
   and 0.467707. One threshold separates both surfaces. The profiles are synthetic deterministic
   fixtures, not device measurements — see the device-only gap register.

4. **`DEBOUNCE_SECONDS` stays in the state machine.** It is already single-owned and is a domain
   protocol constant, not a calibration tuning value. Moving it would be scope creep.

## Open decision — human action required (FLAG)

The 3.0 s vs `INTENT.md` 5 s discrepancy is **not resolved by this ADR**. A human must confirm
which value the product wants. If 5 s is ratified, the change is one edit — set
`CalibrationThresholds.STILLNESS_WINDOW_SECONDS = 5.0` — and re-run the calibration harness with
longer profiles. Both `DebounceStateMachine` and `SensorFusionAdapter` follow automatically, so
the silent-break trap is closed. No other module needs editing. Until then, no behaviour is
changed and no other module's value is silently altered.

## Consequences

- Changing any fusion threshold is a one-line edit with a deterministic JVM regression signal.
- The invariant "adapter trailing window equals the state machine's required window" is now
  structural: both read the same constant, so the value can no longer diverge.
- Boundary tests derive their inputs from the owner, so a stray hard-coded literal in either
  module fails a test instead of drifting quietly.
- The provisional 3.0 s choice is visible and reversible; it is not presented as a settled product
  decision.
