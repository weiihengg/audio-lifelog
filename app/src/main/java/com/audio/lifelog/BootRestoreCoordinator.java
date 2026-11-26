package com.audio.lifelog;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.TriggerEventStore;

import java.util.Objects;

/**
 * The boot half of one restore path. It records that the boot event was observed, then delegates
 * the entire restore decision to the SAME {@link ArmedStateRestorer} a sticky restart uses: one
 * stored flag, one read-only permission gate, one outcome entry, one re-arm callback. No armed
 * boolean, permission rule or restore branch is added here; the boot path differs only in its
 * event marker and in how the ordinary arm path is reached (see {@link BootAndRestartReceiver}).
 */
public final class BootRestoreCoordinator {
    /** Stable marker for the boot observation entry in the one event store. */
    public static final String BOOT_MARKER = "boot completed";
    /** Stable marker for the restore/refusal outcome produced on a boot. */
    public static final String RESTORE_MARKER = "boot restore";

    private final ArmedStateStore stored;
    private final TriggerEventStore events;
    private final ArmedStateRestorer restorer;

    public BootRestoreCoordinator(ArmedStateStore stored, ArmedStateRestorer.Permissions permissions,
            TriggerEventStore events, ArmedStateRestorer.Rearm rearm) {
        this.stored = Objects.requireNonNull(stored, "stored");
        this.events = Objects.requireNonNull(events, "events");
        this.restorer = new ArmedStateRestorer(stored, permissions, events, rearm, RESTORE_MARKER);
    }

    /**
     * Applies one boot event. The boot observation and the restore/refusal outcome are both written
     * to the one store, in that order, so a boot is visible even when the app stays disarmed.
     */
    public ArmedStateRestorer.Outcome onBootCompleted() {
        events.recordTransition(State.DISARMED, State.DISARMED, BOOT_MARKER
                + ": BOOT_COMPLETED observed; stored flag " + (stored.isArmed() ? "armed" : "disarmed"));
        return restorer.restore();
    }
}
