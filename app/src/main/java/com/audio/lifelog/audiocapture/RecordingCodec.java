package com.audio.lifelog.audiocapture;

/**
 * The authoritative codec and container of a finalized part. Both the in-memory
 * ({@link #from(RecorderConfiguration)}) and persisted ({@link #fromPersistedLabels}) mappings
 * live here; the filename extension is never an input.
 *
 * @see RecordingStore#codecOf(PartMetadata)
 * @see RecordingStore#codecOf(java.io.File)
 */
public enum RecordingCodec {
    /** Opus in Ogg — selected when the OEM exposes an Opus encoder. */
    OPUS_OGG("opus", "ogg"),
    /** AAC-LC in MPEG-4 — the fallback; still persisted under a {@code .opus} filename. */
    AAC_LC_MPEG4("aac-lc", "mpeg-4");

    private final String codecLabel;
    private final String containerLabel;

    RecordingCodec(String codecLabel, String containerLabel) {
        this.codecLabel = codecLabel;
        this.containerLabel = containerLabel;
    }

    /** The persisted {@code codec} label ({@code opus} or {@code aac-lc}). */
    public String codecLabel() {
        return codecLabel;
    }

    /** The real container ({@code ogg} or {@code mpeg-4}); never readable from the extension. */
    public String containerLabel() {
        return containerLabel;
    }

    /** Maps the applied configuration, not a filename, to the recorded format. */
    static RecordingCodec from(RecorderConfiguration config) {
        if (config == null) {
            throw new IllegalArgumentException("configuration is required");
        }
        if (config.audioEncoder() == RecorderConfiguration.AUDIO_ENCODER_OPUS
                && config.outputFormat() == RecorderConfiguration.OUTPUT_FORMAT_OGG) {
            return OPUS_OGG;
        }
        if (config.audioEncoder() == RecorderConfiguration.AUDIO_ENCODER_AAC
                && config.outputFormat() == RecorderConfiguration.OUTPUT_FORMAT_MPEG_4) {
            return AAC_LC_MPEG4;
        }
        throw new IllegalStateException("unsupported recorded codec/container: encoder="
                + config.audioEncoder() + " format=" + config.outputFormat());
    }

    /** Maps the persisted {@code codec}/{@code container} labels back to the authoritative type. */
    public static RecordingCodec fromPersistedLabels(String codecLabel, String containerLabel) {
        for (RecordingCodec value : values()) {
            if (value.codecLabel.equals(codecLabel) && value.containerLabel.equals(containerLabel)) {
                return value;
            }
        }
        throw new IllegalArgumentException("unsupported persisted codec/container: "
                + codecLabel + "/" + containerLabel);
    }

    @Override
    public String toString() {
        return codecLabel + "/" + containerLabel;
    }
}
