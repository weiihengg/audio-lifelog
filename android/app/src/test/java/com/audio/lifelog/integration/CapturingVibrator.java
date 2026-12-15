package com.audio.lifelog.integration;

import com.audio.lifelog.haptics.VibratorOutput;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Captures every waveform handed to the haptics seam. */
final class CapturingVibrator implements VibratorOutput {
    private final List<long[]> patterns = new ArrayList<>();

    @Override
    public void vibrate(long[] pattern) {
        patterns.add(pattern.clone());
    }

    List<long[]> patterns() {
        List<long[]> copy = new ArrayList<>();
        for (long[] pattern : patterns) {
            copy.add(pattern.clone());
        }
        return copy;
    }

    long firstPattern() {
        return patterns.isEmpty() ? 0L : patterns.get(0)[1];
    }

    List<String> shapeNames() {
        List<String> shapes = new ArrayList<>();
        for (long[] pattern : patterns) {
            if (Arrays.equals(pattern, new long[] {0, 120, 120, 120})) {
                shapes.add("double");
            } else if (Arrays.equals(pattern, new long[] {0, 120})) {
                shapes.add("single");
            } else if (Arrays.equals(pattern, new long[] {0, 40, 45, 70, 50, 35})) {
                shapes.add("suspend");
            } else if (Arrays.equals(pattern, new long[] {0, 600})) {
                shapes.add("long");
            } else {
                shapes.add("unknown");
            }
        }
        return shapes;
    }
}
