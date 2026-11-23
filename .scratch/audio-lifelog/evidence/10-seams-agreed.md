# AUD-001-10 — pre-agreed seams (TDD)

Declared before any test was written. Tests cross only these public boundaries; no private
method, no reflection, no internals mocked.

1. **Calibration seam (pure JVM).** Recorded desk-surface samples enter through the public
   `SensorEventSource` seam consumed by `SensorFusionAdapter.pump()`. Decisions are observed on
   the public `DebounceStateMachine.state()` and the recorder commands on `Transition`.
   Catches: threshold no longer separates a real resting surface from a disturbance.
   Misses: physical accelerometer behaviour, true device sampling cadence.
2. **Canonical-threshold seam (pure JVM).** Boundary readings derived from
   `CalibrationThresholds` cross the same fusion seam. If a module keeps its own literal, a
   boundary assertion diverges. Catches: a second owner of a tuning value.
   Misses: a duplicated literal that happens to equal the canonical value today.
3. **AAC-LC fallback seam (pure JVM).** Fake `EncoderCapability` enters
   `RecorderConfigurationPolicy.configure(...)`; the returned `RecorderConfiguration` and
   `RecordingCodec.from(...)` are the observation. Catches: fallback selection or mapping drift.
   Misses: real `MediaCodecList` results, real OEM encode and Ogg muxing.
4. **Foreground-service resilience seam (Robolectric, JVM).** `onStartCommand(...)`,
   `ShadowService` foreground notification/channel and `isSensorListenerRegistered()` are the
   observation. Catches: survival contract not wired (sticky restart, ongoing low-importance
   notice, idempotent restart, clean teardown). Misses: a real low-memory kill and restart.

Evidence limits are restated in `build-summaries/10.md` and the ADR; no shadow assertion is
presented as device evidence.
