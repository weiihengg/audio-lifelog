# AUD-001-06 — Haptic confirmation cues: build summary

Branch: `ticket/06-haptic-cues`. Scope: haptics module only; no edit to tickets 01-05 or 07-10.

## What changed

| File | Role |
|---|---|
| `app/src/main/java/com/audio/lifelog/haptics/VibratorOutput.java` | Public hardware seam: `vibrate(long[])`, one Android-style timing pattern per call. |
| `app/src/main/java/com/audio/lifelog/haptics/HapticCuePlayer.java` | The one small mapping module: domain `Transition` -> `long[]` pattern, played in emission order. No Android imports. |
| `app/src/main/java/com/audio/lifelog/haptics/AndroidVibratorOutput.java` | Production adapter: `VibrationEffect.createWaveform(pattern, -1)` on `android.os.Vibrator` (no repeat). |
| `app/src/test/java/com/audio/lifelog/haptics/FakeVibratorOutput.java` | JVM fake that snapshots every pattern, so later array mutation cannot rewrite evidence. |
| `app/src/test/java/com/audio/lifelog/haptics/HapticCuePlayerTest.java` | 4 JVM tests for the cue-sequence criteria, using hardcoded literal timings. |
| `app/src/test/java/com/audio/lifelog/haptics/AndroidVibratorOutputTest.java` | 1 Robolectric framework-observation test of the adapter. |

Patterns: `DOUBLE_PULSE = {0,120,120,120}`, `SINGLE_PULSE = {0,120}`, `LONG_BUZZ = {0,600}` (ms; element 0 is the initial wait, `-1` repeat).

## Verification actually run

Environment: `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64`, `QEMU_LD_PREFIX=$HOME/.local/share/aapt2-amd64-sysroot`, worktree-local gitignored `local.properties` with `sdk.dir=/home/ubuntu/Android/Sdk`.

- RED before GREEN: `./gradlew :app:testDebugUnitTest --tests 'com.audio.lifelog.haptics.*'` failed compilation with 17 `cannot find symbol` errors because the three seam types did not exist.
- GREEN after implementation: same command, BUILD SUCCESSFUL. JUnit XML: `HapticCuePlayerTest` 4/4, `AndroidVibratorOutputTest` 1/1, zero failures.
- Mutation check (fake-seam mapping): changing `SINGLE_PULSE` from `{0,120}` to `{0,200}` made `resume_playsOneSingleShortPulseIntoTheSameSequence` fail with `resume = one short pulse: arrays first differed at element [1]; expected:<120> but was:<200>`. Restored; green again.
- Mutation check (framework observation): temporarily removing the `vibrator.vibrate(...)` call made `vibrate_handsTheExactPatternToTheFrameworkWithNoRepeat` fail with `java.lang.AssertionError: actual array was null`. Restored; green again.
- Self-check `/code-review` (Standards + Spec sub-agents, parallel): no hard standard violation, no spec gap, no scope creep. Judgement calls addressed: `HapticCuePlayer` now iterates the existing public `Transition.hapticCues()` seam instead of re-filtering `Effect`s; the fake is package-private like the repo's other fakes. Retained deliberate choices: raw `long[]` is the Android boundary type; hardcoded expected literals in tests are an independent source of truth.
- Final full suite: `./gradlew :app:testDebugUnitTest --rerun-tasks --console=plain` -> BUILD SUCCESSFUL, 14 suites, **73 tests, 0 failures, 0 errors, 0 skipped** (5 of them the new haptic tests).

## Device-only checks that remain (NOT claimed or fabricated)

This host has no device or emulator. Robolectric proves that the adapter hands the exact waveform to the framework `Vibrator` API; it does not drive a motor, a display or the power manager.

1. **Real vibrator service and motor.** `Vibrator.hasVibrator()` on a physical device, then feel the double pulse, single pulse and long buzz. No shadow assertion covers the HAL or the motor. Device step: install `app-debug.apk`, arm the service, place the phone face-down, then lift and replace before 30 s, then leave it lifted past 30 s.
2. **Screen-off behaviour.** Confirm the cues are still delivered with the display off (spec line 20: 'without requiring visual screen confirmation'). Robolectric has no real power state. Device step: `adb shell input keyevent 26` to turn the screen off, then repeat the place/lift/replace/finalize sequence and observe haptics.
3. **Perceptual distinctness and timing.** Whether 120 ms pulses separated by 120 ms are distinguishable from the 600 ms buzz on real hardware, including with a case on and on different desk surfaces (calibration is ticket 10's device work).
4. **Doze / battery-optimization interaction.** Whether sensor callbacks and haptic delivery survive Doze during a long stationary session. Requires a physical device with an unexempted app; ticket 10 owns the calibration/hardening step.

## Known gaps (non-blocking)

- `HapticCuePlayer` is a standalone translation module. Wiring it into `LifelogForegroundService.apply()` is end-to-end integration owned by ticket 07 and was intentionally not touched here.
- Ticket 06 is marked `approved-provisionally`; this build was started on the user's explicit instruction to run Task 6 of tonight's flow.
