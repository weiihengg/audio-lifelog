package com.audio.lifelog.sync;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Lightweight in-process bus carrying the latest {@link WorkstationLinkSnapshot} between sync,
 * settings connection probes, and the home screen without blocking the UI thread.
 */
public final class WorkstationLinkBus {
    private static final AtomicReference<WorkstationLinkSnapshot> CURRENT =
            new AtomicReference<>(null);
    private static final CopyOnWriteArrayList<Consumer<WorkstationLinkSnapshot>> LISTENERS =
            new CopyOnWriteArrayList<>();

    private WorkstationLinkBus() {
    }

    public static WorkstationLinkSnapshot current() {
        return CURRENT.get();
    }

    public static void publish(WorkstationLinkSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        CURRENT.set(snapshot);
        for (Consumer<WorkstationLinkSnapshot> listener : LISTENERS) {
            listener.accept(snapshot);
        }
    }

    public static void addListener(Consumer<WorkstationLinkSnapshot> listener) {
        Objects.requireNonNull(listener, "listener");
        LISTENERS.addIfAbsent(listener);
    }

    public static void removeListener(Consumer<WorkstationLinkSnapshot> listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

    public static void resetForTest() {
        CURRENT.set(null);
    }
}
