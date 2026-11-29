package com.audio.lifelog.events;

import com.audio.lifelog.debounce.State;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

/**
 * The single owner of the on-device event timeline: {@code filesDir/logs/trigger_events.jsonl}.
 * Later tickets append through the {@code record*} methods; the viewer reads {@link #entries()}.
 *
 * <p><strong>Bounds:</strong> every append prunes by age first, then by the entry cap, keeping the
 * newest entries in file order. Both limits are constructor arguments; the app supplies 2,000
 * entries / 7 days. No network, account or external storage path is reachable from this class.
 *
 * <p><strong>Clock and battery:</strong> timestamps come only from the injected {@link EventClock}
 * and battery readings only from the injected {@link BatteryLevelSource}; a reading outside 0..100
 * (including {@link BatteryLevelSource#UNKNOWN}) is stored as null.
 *
 * <p><strong>Threading:</strong> record methods are synchronized, so concurrent producers append
 * one complete line at a time in call order.
 */
public final class TriggerEventStore {
    public static final String DIRECTORY_NAME = "logs";
    public static final String FILE_NAME = "trigger_events.jsonl";
    public static final int DEFAULT_MAX_ENTRIES = 2000;
    public static final long DEFAULT_MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000;

    /** One shared owner per application context; weak keys avoid retaining a dead app. */
    private static final Map<Context, TriggerEventStore> APP_STORES = new WeakHashMap<>();

    private final File file;
    private final EventClock clock;
    private final BatteryLevelSource battery;
    private final int maxEntries;
    private final long maxAgeMillis;
    private State lastGuardState;
    private String lastGuardReason;
    private boolean guardRecorded;
    private Integer lastBatteryPercent;

    public TriggerEventStore(File filesDir, EventClock clock, BatteryLevelSource battery,
            int maxEntries, long maxAgeMillis) {
        Objects.requireNonNull(filesDir, "filesDir");
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be positive: " + maxEntries);
        }
        if (maxAgeMillis <= 0) {
            throw new IllegalArgumentException("maxAgeMillis must be positive: " + maxAgeMillis);
        }
        File directory = new File(filesDir, DIRECTORY_NAME);
        if (directory.exists() && !directory.isDirectory()) {
            throw new IllegalStateException("not a directory: " + directory);
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IllegalStateException("cannot create " + directory);
        }
        this.file = new File(directory, FILE_NAME);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.battery = Objects.requireNonNull(battery, "battery");
        this.maxEntries = maxEntries;
        this.maxAgeMillis = maxAgeMillis;
        seedThrottleState(readEntries());
    }

    /** The last guard and battery entries define the throttle baselines across a restart. */
    private void seedThrottleState(List<EventEntry> persisted) {
        for (int i = persisted.size() - 1; i >= 0; i--) {
            EventEntry entry = persisted.get(i);
            if (!guardRecorded && entry.eventType() == EventType.GUARD_REJECTION
                    && entry.reason() != null) {
                guardRecorded = true;
                lastGuardState = entry.toState();
                lastGuardReason = entry.reason();
            }
            if (lastBatteryPercent == null && entry.eventType() == EventType.BATTERY_CHANGED
                    && entry.batteryPct() != null) {
                lastBatteryPercent = entry.batteryPct();
            }
            if (guardRecorded && lastBatteryPercent != null) {
                return;
            }
        }
    }

    /**
     * The production seam: one store rooted in this app's private {@code filesDir}, with the
     * agreed 2,000-entry / 7-day bounds. Every producer and viewer in the process must use this
     * factory: it returns the SAME owner for the same application context, so the throttle
     * baselines and the bounded append protocol cannot be split across instances that would
     * rewrite each other's entries. The public constructor remains the test seam for injected
     * clocks and battery sources.
     */
    public static synchronized TriggerEventStore forApp(Context context) {
        Objects.requireNonNull(context, "context");
        Context app = context.getApplicationContext();
        TriggerEventStore existing = APP_STORES.get(app);
        if (existing != null) {
            return existing;
        }
        TriggerEventStore created = new TriggerEventStore(app.getFilesDir(), new SystemEventClock(),
                new AndroidBatteryLevelSource(app), DEFAULT_MAX_ENTRIES,
                DEFAULT_MAX_AGE_MILLIS);
        APP_STORES.put(app, created);
        return created;
    }

    /** The one app-private file; exposed so callers can audit the path. */
    public File file() {
        return file;
    }

    public synchronized void recordTransition(State from, State to, String details) {
        append(EventType.STATE_TRANSITION, from, to, null, details);
    }

    /**
     * Throttled at one entry per (state, reason) change: a guard rejected on every accelerometer
     * sample produces one line until either the reason or the lifecycle state changes.
     */
    public synchronized void recordGuardRejection(GuardReason reason, State state, String details) {
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(state, "state");
        if (guardRecorded && lastGuardState == state && reason.name().equals(lastGuardReason)) {
            return;
        }
        guardRecorded = true;
        lastGuardState = state;
        lastGuardReason = reason.name();
        append(EventType.GUARD_REJECTION, null, state, reason.name(), details);
    }

    /** Records an audio-focus or call transition; the kind is stored in the reason field. */
    public synchronized void recordInterruption(Interruption kind, String details) {
        Objects.requireNonNull(kind, "kind");
        append(EventType.INTERRUPTION, null, null, kind.name(), details);
    }

    /** Records a part-file rotation under the same logical session. */
    public synchronized void recordChunkRotated(String sessionId, int partNumber) {
        Objects.requireNonNull(sessionId, "sessionId");
        if (partNumber <= 0) {
            throw new IllegalArgumentException("partNumber must be positive: " + partNumber);
        }
        append(EventType.CHUNK_ROTATED, null, null, null, sessionId + " part " + partNumber);
    }

    /** Records a battery percentage delta, ignoring a repeated reading. */
    public synchronized void recordBatteryChanged(int percent) {
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("battery percent out of range: " + percent);
        }
        if (Integer.valueOf(percent).equals(lastBatteryPercent)) {
            return;
        }
        lastBatteryPercent = percent;
        append(EventType.BATTERY_CHANGED, null, null, null, null, percent);
    }

    /** Current entries in file (oldest-first) order. A read also enforces the bounds. */
    public synchronized List<EventEntry> entries() {
        List<EventEntry> existing = readEntries();
        List<EventEntry> retained = prune(existing, clock.nowUtcMillis(), 0);
        if (retained.size() != existing.size()) {
            writeLines(retained);
        }
        return Collections.unmodifiableList(retained);
    }

    private void append(EventType type, State from, State to, String reason, String details) {
        append(type, from, to, reason, details, null);
    }

    private void append(EventType type, State from, State to, String reason, String details,
            Integer batteryOverride) {
        long now = clock.nowUtcMillis();
        List<EventEntry> retained = prune(readEntries(), now, 1);
        retained.add(new EventEntry(now, type, from, to, reason,
                batteryOverride == null ? batteryPercent() : batteryOverride, details));
        writeLines(retained);
    }

    private Integer batteryPercent() {
        int percent = battery.percent();
        return percent >= 0 && percent <= 100 ? percent : null;
    }

    private List<EventEntry> prune(List<EventEntry> existing, long now, int incoming) {
        long cutoff = now - maxAgeMillis;
        List<EventEntry> byAge = new ArrayList<>();
        for (EventEntry entry : existing) {
            if (entry.timestampUtc() >= cutoff) {
                byAge.add(entry);
            }
        }
        int excess = byAge.size() + incoming - maxEntries;
        return excess <= 0 ? byAge : new ArrayList<>(byAge.subList(excess, byAge.size()));
    }

    private List<EventEntry> readEntries() {
        if (!file.isFile()) {
            return new ArrayList<>();
        }
        try {
            List<EventEntry> entries = new ArrayList<>();
            for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                if (line.trim().isEmpty()) {
                    continue;
                }
                try {
                    entries.add(EventJsonLine.read(line));
                } catch (IllegalArgumentException malformed) {
                    // A line written by a future schema must not wedge every later append. It is
                    // dropped when the bounded set is next rewritten.
                }
            }
            return entries;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    /** Rewrites the bounded set through a temporary file so a reader never sees a partial line. */
    private void writeLines(List<EventEntry> entries) {
        Path temporary = null;
        try {
            temporary = Files.createTempFile(file.getParentFile().toPath(), ".events-", ".tmp");
            StringBuilder content = new StringBuilder();
            for (EventEntry entry : entries) {
                content.append(EventJsonLine.write(entry)).append('\n');
            }
            Files.write(temporary, content.toString().getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    // The atomic move already committed; a stale hidden temp file is harmless.
                }
            }
        }
    }
}
