package com.audio.lifelog.haptics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** JVM fake for the vibrator boundary: keeps every pattern it is asked to play. */
final class FakeVibratorOutput implements VibratorOutput {
    private final List<long[]> patterns = new ArrayList<>();

    @Override
    public void vibrate(long[] pattern) {
        // Defensive copy: later mutation of a caller's array cannot rewrite captured evidence.
        patterns.add(pattern.clone());
    }

    public List<long[]> patterns() {
        return Collections.unmodifiableList(patterns);
    }

    public int count() {
        return patterns.size();
    }
}
