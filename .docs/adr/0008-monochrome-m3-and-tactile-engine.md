# 0008: Monochrome Material 3 Visuals and Linear Tactile Engine

## Context & Decision
Audio lifelogging carries inherent privacy tension: ambient recording can easily feel covert or intrusive. To maximize user trust and clarity, version `0.0.4` commits to a stark, paper-like **White & Black Material 3** visual language ("The Quiet Instrument") paired with a dedicated **Tactile Engine** built on Android API 31+ linear composition primitives.

Dark mode is explicitly deferred to avoid dual-palette complexity during initial UX stabilization. Rather than legacy vibration buzzes (`VibrationEffect.createWaveform`), state transitions and UI controls emit crisp, escalating mechanical clicks and ticks (`PRIMITIVE_CLICK`, `PRIMITIVE_QUICK_RISE`, `EFFECT_TICK`) that reassure the user physically without requiring visual inspection. All changes preserve existing View IDs and state-machine seams with zero business logic alterations.
