package com.audio.lifelog.ui;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Pure presentation model deriving per-condition semantic readiness indicators (#112) from
 * {@link LifelogStatusSnapshot}, Quiet Schedule state, and microphone permission state.
 *
 * <p>This class is strictly read-only UI derivation; {@code DebounceStateMachine} and
 * {@code placementConfirmed()} remain the sole authoritative trigger gate.
 */
public final class ConditionReadinessModel {

    public enum ReadinessTone {
        /** Satisfied mandatory condition (green: lifelog_accent_synced). */
        READY,
        /** Waiting/settling (amber: lifelog_accent_armed). */
        WAITING,
        /** Actively blocking trigger (red: lifelog_accent_recording). */
        BLOCKED,
        /** Disarmed or optional filter disabled (neutral: lifelog_accent_disarmed). */
        NEUTRAL
    }

    public static final class Item {
        private final String label;
        private final ReadinessTone tone;
        private final String readout;
        private final String contentDescription;

        public Item(String label, ReadinessTone tone, String readout, String contentDescription) {
            this.label = Objects.requireNonNull(label, "label");
            this.tone = Objects.requireNonNull(tone, "tone");
            this.readout = Objects.requireNonNull(readout, "readout");
            this.contentDescription = Objects.requireNonNull(contentDescription, "contentDescription");
        }

        public String label() {
            return label;
        }

        public ReadinessTone tone() {
            return tone;
        }

        public String readout() {
            return readout;
        }

        public String contentDescription() {
            return contentDescription;
        }
    }

    private ConditionReadinessModel() {
    }

    public static List<Item> evaluate(
            LifelogStatusSnapshot snapshot,
            boolean quietScheduleActive,
            boolean micPermissionGranted) {
        Objects.requireNonNull(snapshot, "snapshot");
        boolean armed = snapshot.state() != State.DISARMED;
        List<Item> items = new ArrayList<>(6);

        if (!armed) {
            items.add(item("Wi-Fi", ReadinessTone.NEUTRAL, "Standby", "Standby"));
            items.add(item("Motion", ReadinessTone.NEUTRAL, "Standby", "Standby"));
            items.add(item("Desk", ReadinessTone.NEUTRAL, "Disarmed", "Disarmed"));
            items.add(item("Still", ReadinessTone.NEUTRAL, "--", "Not watching"));
            items.add(item("Private", ReadinessTone.NEUTRAL, "Standby", "Standby"));
            items.add(item("Mic", ReadinessTone.NEUTRAL,
                    micPermissionGranted ? "Standby" : "Denied",
                    micPermissionGranted ? "Standby" : "Microphone permission denied"));
            return items;
        }

        // 1. Wi-Fi allow-list
        if (!snapshot.wifiFilterEnabled()) {
            items.add(item("Wi-Fi", ReadinessTone.NEUTRAL, "Off", "Filter off"));
        } else if (snapshot.wifiAllowed()) {
            items.add(item("Wi-Fi", ReadinessTone.READY, "✓ Allowed", "Ready, network allowed"));
        } else {
            items.add(item("Wi-Fi", ReadinessTone.BLOCKED, "✗ Blocked", "Blocking, network not allowed"));
        }

        // 2. Transit motion guard
        if (!snapshot.transitInhibitEnabled()) {
            items.add(item("Motion", ReadinessTone.NEUTRAL, "Off", "Guard off"));
        } else if (snapshot.inTransit()) {
            items.add(item("Motion", ReadinessTone.BLOCKED, "✗ Transit", "Blocking, in transit"));
        } else {
            items.add(item("Motion", ReadinessTone.READY, "✓ Still", "Ready, stationary"));
        }

        // 3. Desk posture
        if (snapshot.postureReady()) {
            items.add(item("Desk", ReadinessTone.READY,
                    "✓ " + snapshot.postureLabel(),
                    "Ready, " + snapshot.postureLabel()));
        } else {
            items.add(item("Desk", ReadinessTone.BLOCKED,
                    "✗ " + snapshot.postureLabel(),
                    "Blocking, " + snapshot.postureLabel()));
        }

        // 4. Stillness debounce timer
        if (snapshot.stillnessReady()) {
            items.add(item("Still", ReadinessTone.READY, "✓ Ready", "Ready, stillness met"));
        } else {
            String progress = String.format(Locale.US, "%.1f/%.1fs",
                    Math.min(snapshot.stillnessSeconds(), snapshot.stillnessRequiredSeconds()),
                    snapshot.stillnessRequiredSeconds());
            items.add(item("Still", ReadinessTone.WAITING, progress, "Waiting, " + progress));
        }

        // 5. Privacy / Quiet Schedule gate
        if (quietScheduleActive) {
            items.add(item("Private", ReadinessTone.BLOCKED, "✗ Quiet", "Blocking, quiet schedule active"));
        } else {
            items.add(item("Private", ReadinessTone.READY, "✓ Clear", "Ready, no quiet schedule"));
        }

        // 6. Microphone permission / live state
        if (!micPermissionGranted) {
            items.add(item("Mic", ReadinessTone.BLOCKED, "✗ Denied", "Blocking, microphone denied"));
        } else if (snapshot.state() == State.RECORDING) {
            items.add(item("Mic", ReadinessTone.READY, "✓ Live", "Ready, recording live"));
        } else {
            items.add(item("Mic", ReadinessTone.READY, "✓ Ready", "Ready, microphone available"));
        }

        return items;
    }

    /** Format per-condition readiness for the Settings "Test Trigger & Sensors" dry-run dialog. */
    public static String formatDryRunMessage(
            LifelogStatusSnapshot snapshot,
            boolean quietScheduleActive,
            boolean micPermissionGranted) {
        return "Place your phone flat on a desk and keep it still...\n\n"
                + formatDryRunConditions(snapshot, quietScheduleActive, micPermissionGranted);
    }

    /**
     * Format the 6-item per-condition readiness lines and {@code Blocked by:} summary without
     * the instruction header (for custom dialog layouts that render their own header/subtitle).
     */
    public static String formatDryRunConditions(
            LifelogStatusSnapshot snapshot,
            boolean quietScheduleActive,
            boolean micPermissionGranted) {
        List<Item> items = evaluate(snapshot, quietScheduleActive, micPermissionGranted);
        List<String> blockers = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        for (Item item : items) {
            body.append(item.label()).append(": ").append(item.readout()).append('\n');
            if (item.tone() == ReadinessTone.BLOCKED) {
                blockers.add(item.label());
            }
        }
        if (!blockers.isEmpty()) {
            body.append("\nBlocked by: ").append(String.join(", ", blockers));
        }
        return body.toString().trim();
    }

    private static Item item(String label, ReadinessTone tone, String readout, String detail) {
        return new Item(label, tone, readout, label + ": " + detail);
    }
}
