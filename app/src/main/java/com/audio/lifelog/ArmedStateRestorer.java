package com.audio.lifelog;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.TriggerEventStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * The single START_STICKY restart decision. It reads the persisted armed flag, checks the same two
 * permissions the service already requires before arming, appends exactly one outcome entry through
 * ticket 02's one event store, and calls one injected re-arm callback when a restore is allowed.
 *
 * <p><strong>No second flag:</strong> this class holds a reference to the store, never a cached
 * boolean, so a flag changed out of band is honoured on the next restart. It only reads permissions
 * through the {@link Permissions} probe — it never requests them. Its re-arm callback is the
 * service's ordinary arm path, so listeners and the foreground notice are established by the one
 * existing owner rather than a restore-specific copy.
 */
public final class ArmedStateRestorer {
    /** The observable outcome of one restart callback. */
    public enum Outcome {
        RESTORED,
        STAYED_DISARMED
    }

    /** Read-only permission probe; no request operation is available by construction. */
    public interface Permissions {
        boolean recordAudioGranted();

        boolean postNotificationsGranted();
    }

    private static final String RESTART = "service restart";

    private final ArmedStateStore stored;
    private final Permissions permissions;
    private final TriggerEventStore events;
    private final BooleanSupplier rearm;

    public ArmedStateRestorer(ArmedStateStore stored, Permissions permissions,
            TriggerEventStore events, BooleanSupplier rearm) {
        this.stored = Objects.requireNonNull(stored, "stored");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.events = Objects.requireNonNull(events, "events");
        this.rearm = Objects.requireNonNull(rearm, "rearm");
    }

    /** Applies one restart callback and returns what happened. Exactly one event is appended. */
    public Outcome restore() {
        if (!stored.isArmed()) {
            events.recordTransition(State.DISARMED, State.DISARMED,
                    RESTART + ": stored state disarmed; stayed disarmed");
            return Outcome.STAYED_DISARMED;
        }
        String revoked = revokedPermissions();
        if (!revoked.isEmpty()) {
            events.recordTransition(State.DISARMED, State.DISARMED,
                    RESTART + ": stored state armed but permission revoked (" + revoked
                            + "); stayed disarmed");
            return Outcome.STAYED_DISARMED;
        }
        if (rearm.getAsBoolean()) {
            events.recordTransition(State.DISARMED, State.IDLE,
                    RESTART + ": restored armed state from persisted flag");
            return Outcome.RESTORED;
        }
        events.recordTransition(State.DISARMED, State.DISARMED,
                RESTART + ": foreground start refused; stayed disarmed");
        return Outcome.STAYED_DISARMED;
    }

    private String revokedPermissions() {
        List<String> revoked = new ArrayList<>();
        if (!permissions.recordAudioGranted()) {
            revoked.add("RECORD_AUDIO");
        }
        if (!permissions.postNotificationsGranted()) {
            revoked.add("POST_NOTIFICATIONS");
        }
        return String.join(", ", revoked);
    }
}
