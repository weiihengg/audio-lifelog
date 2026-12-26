package com.audio.lifelog.dashboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Pure JVM checks ensuring waveform peaks reflect real PCM energy and never invent fake bars. */
public class WaveformEnvelopeTest {

    @Test
    public void emptyAndInvalidInputs_stayHonestyEmpty() {
        assertTrue(WaveformEnvelope.empty().isEmpty());
        assertTrue(WaveformEnvelope.fromPcm16(null, 100, 16).isEmpty());
        assertTrue(WaveformEnvelope.fromPcm16(new short[0], 0, 16).isEmpty());
        assertTrue(WaveformEnvelope.fromPcm16(new short[]{100, 200}, 2, 0).isEmpty());
        assertTrue(WaveformEnvelope.fromPcm16Bytes(new byte[]{1}, 1, true, 8).isEmpty());
        assertTrue(new WaveformEnvelope.Accumulator().build(16).isEmpty());
    }

    @Test
    public void silence_staysAllZeroRatherThanAmplifyingNoise() {
        short[] silence = new short[128];
        WaveformEnvelope env = WaveformEnvelope.fromPcm16(silence, silence.length, 8);
        assertFalse(env.isEmpty());
        assertEquals(8, env.size());
        for (int i = 0; i < env.size(); i++) {
            assertEquals(0f, env.peakAt(i), 0.0001f);
        }
    }

    @Test
    public void speechThenSilence_distinguishesLoudAndQuietBins() {
        short[] samples = new short[64];
        for (int i = 0; i < 32; i++) {
            samples[i] = (short) ((i % 2 == 0) ? 16000 : -16000);
        }
        WaveformEnvelope env = WaveformEnvelope.fromPcm16(samples, samples.length, 4);
        assertEquals(4, env.size());
        assertEquals(1.0f, env.peakAt(0), 0.001f);
        assertEquals(1.0f, env.peakAt(1), 0.001f);
        assertEquals(0.0f, env.peakAt(2), 0.001f);
        assertEquals(0.0f, env.peakAt(3), 0.001f);
    }

    @Test
    public void pcm16Bytes_handlesShortMinValueAndLittleEndian() {
        ByteBuffer buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        buf.putShort(Short.MIN_VALUE);
        buf.putShort((short) 0);
        buf.putShort((short) 0);
        buf.putShort((short) 0);
        WaveformEnvelope env = WaveformEnvelope.fromPcm16Bytes(buf.array(), 8, true, 2);
        assertEquals(2, env.size());
        assertEquals(1.0f, env.peakAt(0), 0.001f);
        assertEquals(0.0f, env.peakAt(1), 0.001f);
    }

    @Test
    public void accumulator_foldsLongStreamsWithinBoundedMemoryAndPreservesPeaks() {
        WaveformEnvelope.Accumulator acc = new WaveformEnvelope.Accumulator(32);
        for (int i = 0; i < 500; i++) {
            acc.addAmplitude(i == 420 ? 0.9f : 0.0f);
        }
        WaveformEnvelope env = acc.build(10);
        assertEquals(10, env.size());
        assertEquals(1.0f, env.peakAt(8), 0.001f);
        assertEquals(0.0f, env.peakAt(0), 0.001f);
        assertEquals(0.0f, env.peakAt(1), 0.001f);
    }

    @Test
    public void ofPeaks_clampsOutOfRangeAndSanitizesNaN() {
        WaveformEnvelope env = WaveformEnvelope.ofPeaks(
                new float[]{-0.5f, Float.NaN, Float.POSITIVE_INFINITY, 0.42f, 2.5f});
        assertEquals(0f, env.peakAt(0), 0.0001f);
        assertEquals(0f, env.peakAt(1), 0.0001f);
        assertEquals(0f, env.peakAt(2), 0.0001f);
        assertEquals(0.42f, env.peakAt(3), 0.0001f);
        assertEquals(1f, env.peakAt(4), 0.0001f);
    }
}
