# Decision note — face-down stillness-wait conflict (ticket 02)

Status: **human decision still open.** This ticket does not resolve it; the face-down rule is
left byte-for-byte as v0.0.1 had it. Both sources are quoted verbatim below.

## Tie-break instruction from this ticket

The Head Engineer's brief for ticket 02 says, verbatim:

> "Do NOT change the face-down stillness wait: 3.0 s (spec) vs 5 s (INTENT.md) is an unresolved human decision. Face-down behaviour stays exactly as it is."

## Source A — spec, value left in place (3.0 s)

`BuildPlan/Build_v0.0.2`, Implementation Decision 3, line 144, exact wording:

> "- **Face-Down Rules**: Unchanged from v0.0.1 ($Z \le -8.5\text{ m/s}^2$, Proximity = `NEAR`, Variance $\sigma^2 < 0.05\text{ m/s}^2$ for $\ge 3.0\text{s}$)."

## Source B — INTENT.md, conflicting value (5 s), NOT implemented

`BuildPlan/INTENT.md`, section 4.C "Surface Placement (Desk / Tabletop Mode)", lines 77-78,
exact wording:

> "* Gravity vector $Z \approx -9.8 \text{ m/s}^2$ (Screen Face-Down) OR $Z \approx +9.8 \text{ m/s}^2$ (Screen Face-Up on Table)."
>
> "  * Accelerometer variance $< 0.05 \text{ m/s}^2$ for $\ge 5$ continuous seconds (confirming it is on a rigid surface, not held in hand)."

## Scoring contract

`.scratch/audio-lifelog/EVALUATION.md`, "v0.0.2 additions", line 52, exact wording:

> "- The v0.0.1 stillness-wait discrepancy (3 s in the spec, 5 s in INTENT.md) stays a human decision; neither score may silently reconcile it."

## What this build does

- `DebounceStateMachine.STILLNESS_VARIANCE_LIMIT = 0.05` and
  `STILLNESS_WINDOW_SECONDS = 3` are unchanged; `SensorFusionAdapter.STILLNESS_WINDOW_SECONDS`
  remains `3.0` for face-down mode.
- Face-up uses separate constants (`0.03`, `4.0 s`) and a separate 4.0 s variance window; it never
  overwrites the face-down values.
- No human ruling was invented. `FaceUpDeskModeTest.faceDownBehaviour_unchangedThreeSecondsAndPointZeroFiveLimit`
  observes the unchanged face-down boundary on the JVM seam.
