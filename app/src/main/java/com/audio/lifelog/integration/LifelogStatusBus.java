package com.audio.lifelog.integration;

import com.audio.lifelog.settings.DeskTriggerMode;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * In-process observable stream of {@link LifelogStatusSnapshot}s published by
 * {@code LifelogForegroundService} and consumed by {@code MainActivity}.
 */
public final class LifelogStatusBus {
    private static final List<Consumer<LifelogStatusSnapshot>> LISTENERS =
            new CopyOnWriteArrayList<>();
    private static volatile LifelogStatusSnapshot latest =
            LifelogStatusSnapshot.disarmed(DeskTriggerMode.FACE_UP_OR_DOWN);

    private LifelogStatusBus() {
    }

    public static void publish(LifelogStatusSnapshot snapshot) {
        latest = Objects.requireNonNull(snapshot, "snapshot");
        for (Consumer<LifelogStatusSnapshot> listener : LISTENERS) {
            listener.accept(snapshot);
        }
    }

    public static LifelogStatusSnapshot current() {
        return latest;
    }

    public static void addListener(Consumer<LifelogStatusSnapshot> listener) {
        LISTENERS.add(Objects.requireNonNull(listener, "listener"));
    }

    public static void removeListener(Consumer<LifelogStatusSnapshot> listener) {
        LISTENERS.remove(listener);
    }
}
