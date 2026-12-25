package com.audio.lifelog.dashboard;

import java.util.Arrays;

/**
 * Immutable normalized amplitude peaks ({@code 0.0f..1.0f}) derived from real decoded audio.
 * An empty envelope means waveform data is unavailable — views must render a calm baseline track
 * and never invent random bars.
 */
public final class WaveformEnvelope {
    public static final int DEFAULT_BAR_COUNT = 56;
    private static final WaveformEnvelope EMPTY = new WaveformEnvelope(new float[0]);

    private final float[] peaks;

    private WaveformEnvelope(float[] peaks) {
        this.peaks = peaks;
    }

    public static WaveformEnvelope empty() {
        return EMPTY;
    }

    public static WaveformEnvelope ofPeaks(float[] rawPeaks) {
        if (rawPeaks == null || rawPeaks.length == 0) {
            return EMPTY;
        }
        float[] copy = new float[rawPeaks.length];
        for (int i = 0; i < rawPeaks.length; i++) {
            float v = rawPeaks[i];
            if (Float.isNaN(v) || Float.isInfinite(v)) {
                copy[i] = 0f;
            } else {
                copy[i] = Math.max(0f, Math.min(1f, v));
            }
        }
        return new WaveformEnvelope(copy);
    }

    public static WaveformEnvelope fromPcm16(short[] samples, int sampleCount, int barCount) {
        if (samples == null || sampleCount <= 0 || barCount <= 0) {
            return EMPTY;
        }
        int usable = Math.min(sampleCount, samples.length);
        if (usable <= 0) {
            return EMPTY;
        }
        int bars = Math.min(barCount, usable);
        float[] bins = new float[bars];
        float maxPeak = 0f;
        for (int i = 0; i < usable; i++) {
            int bin = (int) (((long) i * bars) / usable);
            int sample = samples[i];
            float amp = sample == Short.MIN_VALUE ? 1f : Math.abs(sample) / 32768f;
            if (amp > bins[bin]) {
                bins[bin] = amp;
            }
            if (amp > maxPeak) {
                maxPeak = amp;
            }
        }
        return normalize(bins, maxPeak);
    }

    public static WaveformEnvelope fromPcm16Bytes(
            byte[] pcmBytes, int length, boolean littleEndian, int barCount) {
        if (pcmBytes == null || length < 2 || barCount <= 0) {
            return EMPTY;
        }
        int usableBytes = Math.min(length, pcmBytes.length) & ~1;
        int sampleCount = usableBytes / 2;
        if (sampleCount <= 0) {
            return EMPTY;
        }
        Accumulator acc = new Accumulator(Math.max(barCount * 8, 256));
        for (int i = 0; i < usableBytes; i += 2) {
            short sample = decodePcm16Sample(pcmBytes, i, littleEndian);
            acc.addSample(sample);
        }
        return acc.build(barCount);
    }

    public boolean isEmpty() {
        return peaks.length == 0;
    }

    public int size() {
        return peaks.length;
    }

    public float peakAt(int index) {
        return peaks[index];
    }

    public float[] toArray() {
        return Arrays.copyOf(peaks, peaks.length);
    }

    private static short decodePcm16Sample(byte[] bytes, int offset, boolean littleEndian) {
        int lo = bytes[littleEndian ? offset : offset + 1] & 0xFF;
        int hi = bytes[littleEndian ? offset + 1 : offset] & 0xFF;
        return (short) ((hi << 8) | lo);
    }

    private static WaveformEnvelope normalize(float[] bins, float maxPeak) {
        if (bins.length == 0) {
            return EMPTY;
        }
        if (maxPeak > 0f) {
            for (int i = 0; i < bins.length; i++) {
                bins[i] = Math.max(0f, Math.min(1f, bins[i] / maxPeak));
            }
        }
        return new WaveformEnvelope(bins);
    }

    /**
     * Bounded-memory streaming peak accumulator. Folds adjacent buckets whenever full and doubles
     * {@code foldStep} so every bucket keeps covering the same number of input samples — preserving
     * exact timeline alignment across multi-hour recordings in a few kilobytes of RAM.
     */
    public static final class Accumulator {
        private final int maxBuckets;
        private final float[] buckets;
        private int count;
        private int foldStep = 1;
        private float pendingMax;
        private int pendingCount;
        private long totalSamples;

        public Accumulator() {
            this(1024);
        }

        public Accumulator(int maxBuckets) {
            this.maxBuckets = Math.max(16, maxBuckets);
            this.buckets = new float[this.maxBuckets];
        }

        public void addSample(short sample) {
            float amp = sample == Short.MIN_VALUE ? 1f : Math.abs(sample) / 32768f;
            addAmplitude(amp);
        }

        public void addPcm16Bytes(byte[] bytes, int offset, int length, boolean littleEndian) {
            if (bytes == null || length < 2) {
                return;
            }
            int end = Math.min(bytes.length, offset + length);
            int maxWindow = 0;
            int samplesSeen = 0;
            for (int i = Math.max(0, offset); i + 1 < end; i += 2) {
                short s = decodePcm16Sample(bytes, i, littleEndian);
                int abs = s == Short.MIN_VALUE ? 32768 : Math.abs(s);
                if (abs > maxWindow) {
                    maxWindow = abs;
                }
                samplesSeen++;
                if (samplesSeen == 1024) {
                    addAmplitude(maxWindow / 32768f);
                    maxWindow = 0;
                    samplesSeen = 0;
                }
            }
            if (samplesSeen > 0) {
                addAmplitude(maxWindow / 32768f);
            }
        }

        public void addAmplitude(float amplitude) {
            float clamped = Float.isNaN(amplitude) || Float.isInfinite(amplitude)
                    ? 0f : Math.max(0f, Math.min(1f, amplitude));
            if (clamped > pendingMax) {
                pendingMax = clamped;
            }
            pendingCount++;
            totalSamples++;
            if (pendingCount >= foldStep) {
                commitPending();
            }
        }

        private void commitPending() {
            if (count >= maxBuckets) {
                fold();
            }
            buckets[count++] = pendingMax;
            pendingMax = 0f;
            pendingCount = 0;
        }

        private void fold() {
            int foldedCount = 0;
            for (int i = 0; i < count; i += 2) {
                float a = buckets[i];
                float b = i + 1 < count ? buckets[i + 1] : 0f;
                buckets[foldedCount++] = Math.max(a, b);
            }
            count = foldedCount;
            foldStep *= 2;
        }

        public WaveformEnvelope build(int barCount) {
            if (totalSamples == 0 || barCount <= 0) {
                return EMPTY;
            }
            int effectiveCount = count + (pendingCount > 0 ? 1 : 0);
            int bars = Math.min(barCount, effectiveCount);
            float[] out = new float[bars];
            float maxPeak = 0f;
            for (int i = 0; i < effectiveCount; i++) {
                int target = (int) (((long) i * bars) / effectiveCount);
                float v = i < count ? buckets[i] : pendingMax;
                if (v > out[target]) {
                    out[target] = v;
                }
                if (v > maxPeak) {
                    maxPeak = v;
                }
            }
            return normalize(out, maxPeak);
        }
    }
}
