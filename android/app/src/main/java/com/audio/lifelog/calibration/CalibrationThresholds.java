package com.audio.lifelog.calibration;

/**
 * The single owner of the sensor-fusion tuning thresholds. Every module that fuses or judges
 * posture reads these values; no other class declares a copy of a threshold literal.
 *
 * <p><strong>Why one place:</strong> the stillness window used to exist as a {@code long} in the
 * debounce module, a {@code double} in the fusion adapter, and a third, contradictory value in
 * {@code INTENT.md}. If ratification changed only one copy, the sliding window could never reach
 * the required span and detection would silently break. One owner makes that change one edit.
 *
 * <p><strong>Which window value:</strong> {@value #STILLNESS_WINDOW_SECONDS} seconds is chosen,
 * matching the accepted v0.0.1 specification ({@code Build_V0.0.1} §2) and the already-shipped,
 * QA-passed behaviour of tickets 02/03. {@code INTENT.md} describes {@code >= 5} continuous
 * seconds in its broad, Phase-1 scope narrative; that value was never ratified into the v0.0.1
 * spec. The human decision is therefore still open and is flagged in ADR 0002 and the build
 * summary. Changing it is a one-line edit here; no other module is touched.
 *
 * <p>Pure JVM: no Android dependency, so calibration and domain tests run without a device.
 *
 * @see CalibrationThresholds#STILLNESS_VARIANCE_LIMIT
 * @see CalibrationThresholds#STILLNESS_WINDOW_SECONDS
 */
public final class CalibrationThresholds {

    /** Population variance of accelerometer magnitude below which a surface counts as still. */
    public static final double STILLNESS_VARIANCE_LIMIT = 0.05;

    /** Trailing window, in seconds, over which stillness must be sustained. */
    public static final double STILLNESS_WINDOW_SECONDS = 3.0;

    /** Gravity Z at or below this value counts as screen face-down. */
    public static final double GRAVITY_Z_FACE_DOWN_LIMIT = -8.5;

    /** Hysteresis band (m/s^2) preventing brief screen taps from breaking settled desk posture. */
    public static final double GRAVITY_Z_HYSTERESIS = 1.0;

    /** Proximity distance at or below this value counts as NEAR / against a surface. */
    public static final double PROXIMITY_NEAR_CM = 0.0;

    private CalibrationThresholds() {
    }
}
