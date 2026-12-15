package com.audio.lifelog.state;

import android.Manifest;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.TriggerEventStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The single START_STICKY restart decision. It reads the persisted armed flag, checks the same two
 * permissions the service already requires before arming, appends the outcome through ticket 02's
 * one event store, and calls one injected re-arm callback when a restore is allowed.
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

    /** What the ordinary arm path actually did; an already-armed instance changed nothing. */
    public enum RearmResult {
        ARMED,
        ALREADY_ARMED,
        REFUSED
    }

    /** The re-arm boundary; a real transition is distinguishable from a repeated callback. */
    public interface Rearm {
        RearmResult run();
    }

    /** Read-only permission probe; no request operation is available by construction. */
    public interface Permissions {
        boolean recordAudioGranted();

        boolean postNotificationsGranted();
    }

    /** Stable marker the event log and tests use to identify a restore outcome. */
    public static final String EVENT_MARKER = "service restart";

    private final ArmedStateStore stored;
    private final Permissions permissions;
    private final TriggerEventStore events;
    private final Rearm rearm;

    public ArmedStateRestorer(ArmedStateStore stored, Permissions permissions,
            TriggerEventStore events, Rearm rearm) {
        this.stored = Objects.requireNonNull(stored, "stored");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.events = Objects.requireNonNull(events, "events");
        this.rearm = Objects.requireNonNull(rearm, "rearm");
    }

    /**
     * Applies one restart callback and returns what happened. One event is appended for every real
     * decision; a repeated callback against an already-armed instance records nothing, because no
     * {@code DISARMED -> IDLE} transition took place.
     */
    public Outcome restore() {
        if (!stored.isArmed()) {
            return stayedDisarmed("stored state disarmed; stayed disarmed");
        }
        List<String> revoked = revokedPermissionNames();
        if (!revoked.isEmpty()) {
            return stayedDisarmed("stored state armed but permission revoked ("
                    + String.join(", ", revoked) + "); stayed disarmed");
        }
        RearmResult result = rearm.run();
        if (result == RearmResult.ARMED) {
            events.recordTransition(State.DISARMED, State.IDLE,
                    EVENT_MARKER + ": restored armed state from persisted flag");
            return Outcome.RESTORED;
        }
        if (result == RearmResult.ALREADY_ARMED) {
            // Nothing was established or transitioned; a second restore row would be invented.
            return Outcome.RESTORED;
        }
        return stayedDisarmed("foreground start refused; stayed disarmed");
    }

    private Outcome stayedDisarmed(String reason) {
        events.recordTransition(State.DISARMED, State.DISARMED, EVENT_MARKER + ": " + reason);
        return Outcome.STAYED_DISARMED;
    }

    private List<String> revokedPermissionNames() {
        List<String> revoked = new ArrayList<>();
        if (!permissions.recordAudioGranted()) {
            revoked.add(Manifest.permission.RECORD_AUDIO);
        }
        if (!permissions.postNotificationsGranted()) {
            revoked.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        return revoked;
    }
}
