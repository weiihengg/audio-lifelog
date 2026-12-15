package com.audio.lifelog.audiocapture;

/**
 * The platform half of record-time context capture. Called once per finalized part from
 * {@link AudioCaptureCoordinator#closePart}, at the boundary where the audio file is committed.
 *
 * <p>Implementations must return a defined, human-readable value for both tags: an explicit
 * sentinel when a fact cannot be observed is honest, a blank string is not. The orientation mode
 * is supplied separately from the one settings record that builds the trigger, so this seam has
 * no second owner of any preference and never requests a permission.
 */
public interface ContextTagSource {
    /** The connected network name, or an explicit sentinel — never {@code null} or blank. */
    String networkName();

    /** A defined battery-impact label — never {@code null} or blank. */
    String batteryImpact();
}
