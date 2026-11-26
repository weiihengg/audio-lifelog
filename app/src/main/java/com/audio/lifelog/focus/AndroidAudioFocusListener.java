package com.audio.lifelog.focus;

import android.media.AudioManager;

import com.audio.lifelog.debounce.AudioFocusEvent;

import java.util.Objects;

/**
 * The Android adapter for {@link AudioFocusManager}. It requests the focus the spec calls for,
 * maps platform focus constants to the three domain events, and forwards every callback to the
 * one manager. No permission request, telephony API, timer or second decision path lives here.
 * Registration is best-effort: a phone that refuses focus simply stays in its current state.
 */
public final class AndroidAudioFocusListener implements AudioManager.OnAudioFocusChangeListener {
    private final AudioManager audioManager;
    private final AudioFocusManager manager;
    private boolean registered;

    public AndroidAudioFocusListener(AudioManager audioManager, AudioFocusManager manager) {
        this.audioManager = Objects.requireNonNull(audioManager, "audioManager");
        this.manager = Objects.requireNonNull(manager, "manager");
    }

    /** Requests AUDIOFOCUS_GAIN once per armed session; a refusal is a no-op. */
    @SuppressWarnings("deprecation")
    public void register() {
        if (registered) {
            return;
        }
        int result = audioManager.requestAudioFocus(this, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN);
        registered = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    @SuppressWarnings("deprecation")
    public void unregister() {
        if (!registered) {
            return;
        }
        audioManager.abandonAudioFocus(this);
        registered = false;
    }

    /** Observation seam for status/framework tests; never used to decide capture. */
    public boolean isRegistered() {
        return registered;
    }

    @Override
    public void onAudioFocusChange(int focusChange) {
        AudioFocusEvent event = map(focusChange);
        if (event != null) {
            manager.handle(event);
        }
    }

    /**
     * Platform-to-domain mapping. Unknown constants are inert rather than guessed: a focus
     * variant this app does not understand must not fabricate a pause or a resume.
     */
    public static AudioFocusEvent map(int focusChange) {
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_GAIN:
            case AudioManager.AUDIOFOCUS_GAIN_TRANSIENT:
            case AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK:
                return AudioFocusEvent.GAIN;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                return AudioFocusEvent.LOSS_TRANSIENT;
            case AudioManager.AUDIOFOCUS_LOSS:
                return AudioFocusEvent.LOSS;
            default:
                return null;
        }
    }
}
