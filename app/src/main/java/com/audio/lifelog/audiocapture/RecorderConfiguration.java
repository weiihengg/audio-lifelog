package com.audio.lifelog.audiocapture;

/**
 * Immutable recorder settings. The integers mirror {@code MediaRecorder.AudioSource},
 * {@code MediaRecorder.OutputFormat} and {@code MediaRecorder.AudioEncoder} so the selection
 * policy stays a pure Java module; the Android backend hands these values straight to the
 * framework setters. {@link RecorderConfigurationPolicyTest} locks them to the SDK constants.
 */
public final class RecorderConfiguration {
    /** Mirrors MediaRecorder.AudioEncoder.OPUS. */
    public static final int AUDIO_ENCODER_OPUS = 7;
    /** Mirrors MediaRecorder.AudioEncoder.AAC (AAC-LC). */
    public static final int AUDIO_ENCODER_AAC = 3;
    /** Mirrors MediaRecorder.OutputFormat.OGG. */
    public static final int OUTPUT_FORMAT_OGG = 11;
    /** Mirrors MediaRecorder.OutputFormat.MPEG_4. */
    public static final int OUTPUT_FORMAT_MPEG_4 = 2;
    /** Mirrors MediaRecorder.AudioSource.VOICE_RECOGNITION. */
    public static final int AUDIO_SOURCE_VOICE_RECOGNITION = 6;

    private final int audioSource;
    private final int outputFormat;
    private final int audioEncoder;
    private final int sampleRateHz;
    private final int channelCount;
    private final int bitrateBps;

    public RecorderConfiguration(int audioSource, int outputFormat, int audioEncoder,
            int sampleRateHz, int channelCount, int bitrateBps) {
        this.audioSource = audioSource;
        this.outputFormat = outputFormat;
        this.audioEncoder = audioEncoder;
        this.sampleRateHz = sampleRateHz;
        this.channelCount = channelCount;
        this.bitrateBps = bitrateBps;
    }

    public int audioSource() {
        return audioSource;
    }

    public int outputFormat() {
        return outputFormat;
    }

    public int audioEncoder() {
        return audioEncoder;
    }

    public int sampleRateHz() {
        return sampleRateHz;
    }

    public int channelCount() {
        return channelCount;
    }

    public int bitrateBps() {
        return bitrateBps;
    }

    /** Stable label for metadata and logs; the enum is the single source of truth. */
    public String codecLabel() {
        return RecordingCodec.from(this).codecLabel();
    }

    /** Metadata label derived from the applied source, never a second hand-written string. */
    public String audioSourceLabel() {
        return audioSource == AUDIO_SOURCE_VOICE_RECOGNITION
                ? "VOICE_RECOGNITION" : "OTHER(" + audioSource + ")";
    }

    @Override
    public String toString() {
        return "RecorderConfiguration{source=" + audioSource + ", format=" + outputFormat
                + ", encoder=" + audioEncoder + ", rateHz=" + sampleRateHz
                + ", channels=" + channelCount + ", bitrateBps=" + bitrateBps + "}";
    }
}
