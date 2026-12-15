package com.audio.lifelog.call;

import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;

import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * The Android adapter for {@link CallStateManager}. It registers a normal
 * {@link TelephonyCallback.CallStateListener} on the platform's telephony service, maps the
 * platform's call-state constants to the three public {@link CallState} values, and forwards every
 * callback to the one manager. No timer, recorder, store, pause rule or permission request lives
 * here.
 *
 * <p><strong>Registration is best-effort:</strong> reading call state is permission-protected by
 * the platform. This ticket adds no dangerous permission and no prompt; if the OS refuses the
 * listener, the app simply keeps the capture behaviour it already has through audio focus. The
 * observer is still wired in {@code app/src/main} so an injected callback exercises production
 * code rather than a test double.
 */
public final class AndroidCallStateListener extends TelephonyCallback
        implements TelephonyCallback.CallStateListener {
    private final TelephonyManager telephony;
    private final CallStateManager manager;
    /** Callbacks are serialized by the runtime's synchronized decision boundary. */
    private final Executor executor = Runnable::run;
    private boolean registered;

    public AndroidCallStateListener(TelephonyManager telephony, CallStateManager manager) {
        this.telephony = Objects.requireNonNull(telephony, "telephony");
        this.manager = Objects.requireNonNull(manager, "manager");
    }

    /** Registers once per armed session; a refusal (for example a missing permission) is a no-op. */
    public void register() {
        if (registered) {
            return;
        }
        try {
            telephony.registerTelephonyCallback(executor, this);
            registered = true;
        } catch (SecurityException e) {
            registered = false;
        }
    }

    public void unregister() {
        if (!registered) {
            manager.reset();
            return;
        }
        try {
            telephony.unregisterTelephonyCallback(this);
        } finally {
            registered = false;
            manager.reset();
        }
    }

    /** Observation seam for framework tests; never used to decide capture. */
    public boolean isRegistered() {
        return registered;
    }

    @Override
    public void onCallStateChanged(int state) {
        CallState translated = map(state);
        if (translated != null) {
            manager.handle(translated);
        }
    }

    /**
     * Platform-to-domain mapping. Unknown constants are inert rather than guessed: a call state
     * this app does not understand must not fabricate a pause or a resume.
     */
    public static CallState map(int state) {
        switch (state) {
            case TelephonyManager.CALL_STATE_IDLE:
                return CallState.IDLE;
            case TelephonyManager.CALL_STATE_RINGING:
                return CallState.RINGING;
            case TelephonyManager.CALL_STATE_OFFHOOK:
                return CallState.OFFHOOK;
            default:
                return null;
        }
    }
}
