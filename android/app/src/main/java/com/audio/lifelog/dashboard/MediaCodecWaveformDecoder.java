package com.audio.lifelog.dashboard;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Production waveform extractor backed by {@link MediaExtractor} and {@link MediaCodec}.
 * Runs strictly off the main thread. For recordings longer than two minutes, samples evenly spaced
 * real windows across the file so long sessions render quickly without fabricating bars.
 */
public final class MediaCodecWaveformDecoder implements AudioWaveformDecoder {
    private static final long LONG_RECORDING_THRESHOLD_US = 120_000_000L;
    private static final long SAMPLE_WINDOW_US = 180_000L;
    private static final long DEQUEUE_TIMEOUT_US = 10_000L;
    private static final int MAX_SEQUENTIAL_BUFFERS = 2400;

    @Override
    public WaveformEnvelope decode(File audioFile, int barCount) {
        if (audioFile == null || !audioFile.isFile() || barCount <= 0) {
            return WaveformEnvelope.empty();
        }
        MediaExtractor extractor = null;
        MediaCodec codec = null;
        try {
            extractor = new MediaExtractor();
            extractor.setDataSource(audioFile.getAbsolutePath());
            int audioTrack = findAudioTrack(extractor);
            if (audioTrack < 0) {
                return WaveformEnvelope.empty();
            }
            extractor.selectTrack(audioTrack);
            MediaFormat format = extractor.getTrackFormat(audioTrack);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime == null) {
                return WaveformEnvelope.empty();
            }
            long durationUs = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0L;

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            if (durationUs > LONG_RECORDING_THRESHOLD_US) {
                return decodeSampledWindows(extractor, codec, durationUs, barCount);
            }
            return decodeSequentially(extractor, codec, barCount);
        } catch (IOException | RuntimeException unavailable) {
            return WaveformEnvelope.empty();
        } finally {
            releaseQuietly(codec);
            releaseQuietly(extractor);
        }
    }

    private static int findAudioTrack(MediaExtractor extractor) {
        int trackCount = extractor.getTrackCount();
        for (int i = 0; i < trackCount; i++) {
            MediaFormat format = extractor.getTrackFormat(i);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                return i;
            }
        }
        return -1;
    }

    private static WaveformEnvelope decodeSampledWindows(
            MediaExtractor extractor, MediaCodec codec, long durationUs, int barCount) {
        float[] peaks = new float[barCount];
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long stepUs = durationUs / barCount;
        byte[] scratch = new byte[8192];
        boolean decodedAny = false;

        for (int bar = 0; bar < barCount; bar++) {
            long targetUs = bar * stepUs;
            extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            codec.flush();
            float barPeak = 0f;
            boolean inputDone = false;
            int iterations = 0;
            while (iterations++ < 24) {
                if (!inputDone) {
                    int inIndex = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_US);
                    if (inIndex >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIndex);
                        if (inBuf != null) {
                            int sampleSize = extractor.readSampleData(inBuf, 0);
                            long sampleTime = extractor.getSampleTime();
                            if (sampleSize < 0 || sampleTime > targetUs + SAMPLE_WINDOW_US) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                codec.queueInputBuffer(inIndex, 0, sampleSize, sampleTime, 0);
                                extractor.advance();
                            }
                        }
                    }
                }
                int outIndex = codec.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US);
                if (outIndex >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIndex);
                    if (outBuf != null && info.size > 0) {
                        decodedAny = true;
                        barPeak = Math.max(barPeak, peakFromBuffer(outBuf, info, scratch));
                    }
                    codec.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break;
                    }
                }
            }
            peaks[bar] = barPeak;
        }

        if (!decodedAny) {
            return WaveformEnvelope.empty();
        }
        float maxPeak = 0f;
        for (float p : peaks) {
            if (p > maxPeak) {
                maxPeak = p;
            }
        }
        if (maxPeak > 0f) {
            for (int i = 0; i < peaks.length; i++) {
                peaks[i] /= maxPeak;
            }
        }
        return WaveformEnvelope.ofPeaks(peaks);
    }

    private static WaveformEnvelope decodeSequentially(
            MediaExtractor extractor, MediaCodec codec, int barCount) {
        WaveformEnvelope.Accumulator acc = new WaveformEnvelope.Accumulator();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] scratch = new byte[8192];
        boolean inputDone = false;
        boolean outputDone = false;
        int buffers = 0;

        while (!outputDone && buffers++ < MAX_SEQUENTIAL_BUFFERS) {
            if (!inputDone) {
                int inIndex = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_US);
                if (inIndex >= 0) {
                    ByteBuffer inBuf = codec.getInputBuffer(inIndex);
                    if (inBuf != null) {
                        int sampleSize = extractor.readSampleData(inBuf, 0);
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize,
                                    extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
            }
            int outIndex = codec.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US);
            if (outIndex >= 0) {
                ByteBuffer outBuf = codec.getOutputBuffer(outIndex);
                if (outBuf != null && info.size > 0) {
                    appendBuffer(outBuf, info, scratch, acc);
                }
                codec.releaseOutputBuffer(outIndex, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true;
                }
            }
        }
        return acc.build(barCount);
    }

    private static float peakFromBuffer(
            ByteBuffer buffer, MediaCodec.BufferInfo info, byte[] scratch) {
        buffer.position(info.offset);
        buffer.limit(info.offset + info.size);
        int remaining = info.size;
        int maxAbs = 0;
        while (remaining >= 2) {
            int chunk = Math.min(remaining, scratch.length) & ~1;
            if (chunk <= 0) {
                break;
            }
            buffer.get(scratch, 0, chunk);
            for (int i = 0; i + 1 < chunk; i += 2) {
                short s = (short) (((scratch[i + 1] & 0xFF) << 8) | (scratch[i] & 0xFF));
                int abs = s == Short.MIN_VALUE ? 32768 : Math.abs(s);
                if (abs > maxAbs) {
                    maxAbs = abs;
                }
            }
            remaining -= chunk;
        }
        return maxAbs / 32768f;
    }

    private static void appendBuffer(
            ByteBuffer buffer,
            MediaCodec.BufferInfo info,
            byte[] scratch,
            WaveformEnvelope.Accumulator acc) {
        buffer.position(info.offset);
        buffer.limit(info.offset + info.size);
        int remaining = info.size;
        while (remaining >= 2) {
            int chunk = Math.min(remaining, scratch.length) & ~1;
            if (chunk <= 0) {
                break;
            }
            buffer.get(scratch, 0, chunk);
            acc.addPcm16Bytes(scratch, 0, chunk, true);
            remaining -= chunk;
        }
    }

    private static void releaseQuietly(MediaCodec codec) {
        if (codec == null) {
            return;
        }
        try {
            codec.stop();
        } catch (RuntimeException ignored) {
        }
        try {
            codec.release();
        } catch (RuntimeException ignored) {
        }
    }

    private static void releaseQuietly(MediaExtractor extractor) {
        if (extractor == null) {
            return;
        }
        try {
            extractor.release();
        } catch (RuntimeException ignored) {
        }
    }
}
