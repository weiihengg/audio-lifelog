package com.audio.lifelog.calibration;

import com.audio.lifelog.sensorfusion.SensorReading;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A recorded desk-surface profile fixture. Each file holds two phases of the same placement:
 * {@code REST} (phone lying still on the surface) and {@code DISTURBED} (the same placement with
 * periodic tapping). The samples are synthetic and deterministic, not device measurements; the
 * header of every fixture says so.
 */
public final class DeskSurfaceProfile {

    /** The two recorded phases of a surface profile. */
    public enum Phase {
        REST, DISTURBED
    }

    /** One recorded sample: time in seconds and accelerometer magnitude in m/s^2. */
    public static final class Sample {
        private final double timestampSeconds;
        private final double magnitude;

        private Sample(double timestampSeconds, double magnitude) {
            this.timestampSeconds = timestampSeconds;
            this.magnitude = magnitude;
        }

        public double timestampSeconds() {
            return timestampSeconds;
        }

        public double magnitude() {
            return magnitude;
        }
    }

    private final String surfaceName;
    private final List<Sample> rest;
    private final List<Sample> disturbed;

    private DeskSurfaceProfile(String surfaceName, List<Sample> rest, List<Sample> disturbed) {
        this.surfaceName = surfaceName;
        this.rest = Collections.unmodifiableList(rest);
        this.disturbed = Collections.unmodifiableList(disturbed);
    }

    /** Loads a profile from {@code /calibration/<resourceName>} on the test classpath. */
    public static DeskSurfaceProfile load(String resourceName) throws IOException {
        String path = "/calibration/" + resourceName;
        InputStream stream = DeskSurfaceProfile.class.getResourceAsStream(path);
        if (stream == null) {
            throw new IOException("missing calibration fixture: " + path);
        }
        List<Sample> rest = new ArrayList<>();
        List<Sample> disturbed = new ArrayList<>();
        String surface = null;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("#") || line.trim().isEmpty()) {
                    if (line.startsWith("# surface:")) {
                        surface = line.substring("# surface:".length()).trim();
                    }
                    continue;
                }
                String[] fields = line.split(",");
                if (fields.length != 3) {
                    throw new IOException("malformed fixture row in " + path + ": " + line);
                }
                Sample sample = new Sample(Double.parseDouble(fields[1].trim()),
                        Double.parseDouble(fields[2].trim()));
                switch (fields[0].trim()) {
                    case "REST":
                        rest.add(sample);
                        break;
                    case "DISTURBED":
                        disturbed.add(sample);
                        break;
                    default:
                        throw new IOException("unknown phase in " + path + ": " + fields[0]);
                }
            }
        }
        if (surface == null || rest.isEmpty() || disturbed.isEmpty()) {
            throw new IOException("incomplete calibration fixture: " + path);
        }
        return new DeskSurfaceProfile(surface, rest, disturbed);
    }

    public String surfaceName() {
        return surfaceName;
    }

    public List<Sample> samples(Phase phase) {
        return phase == Phase.REST ? rest : disturbed;
    }

    /**
     * Replays a phase through the public fusion seam: face-down gravity and NEAR proximity are
     * the canonical threshold values, so only the recorded magnitude varies by surface.
     */
    public List<SensorReading> readings(Phase phase) {
        List<SensorReading> readings = new ArrayList<>();
        for (Sample sample : samples(phase)) {
            readings.add(SensorReading.at(sample.timestampSeconds(),
                    CalibrationThresholds.GRAVITY_Z_FACE_DOWN_LIMIT,
                    CalibrationThresholds.PROXIMITY_NEAR_CM, sample.magnitude()));
        }
        return readings;
    }

    /** Population variance over the whole recorded phase. */
    public double variance(Phase phase) {
        return populationVariance(samples(phase));
    }

    /**
     * Population variance over the last canonical window of samples — the statistic the trailing
     * production window actually sees when it decides stillness. This is the calibration datum
     * reported in the log; {@link #variance(Phase)} is whole-phase context.
     */
    public double trailingVariance(Phase phase) {
        List<Sample> samples = samples(phase);
        double last = samples.get(samples.size() - 1).timestampSeconds();
        double cutoff = last - CalibrationThresholds.STILLNESS_WINDOW_SECONDS - 1e-9;
        List<Sample> window = new ArrayList<>();
        for (Sample sample : samples) {
            if (sample.timestampSeconds() >= cutoff) {
                window.add(sample);
            }
        }
        return populationVariance(window);
    }

    private static double populationVariance(List<Sample> samples) {
        double sum = 0.0;
        for (Sample sample : samples) {
            sum += sample.magnitude();
        }
        double mean = sum / samples.size();
        double squares = 0.0;
        for (Sample sample : samples) {
            double deviation = sample.magnitude() - mean;
            squares += deviation * deviation;
        }
        return squares / samples.size();
    }
}
