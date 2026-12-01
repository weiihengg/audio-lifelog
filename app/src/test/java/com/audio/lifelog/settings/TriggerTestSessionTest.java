package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.haptics.VibratorOutput;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.integration.PostureSensorSampler;
import com.audio.lifelog.integration.TriggerTestSession;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Pure-JVM verification of the Settings dry-run trigger test session. */
public class TriggerTestSessionTest {

    @Test
    public void dryRunSession_triggersCheckmarkAndStartHapticOnStationaryDeskPlacement() {
        PostureSensorSampler sampler = new PostureSensorSampler(0L, () -> 0L);
        List<long[]> patterns = new ArrayList<>();
        VibratorOutput vibrator = patterns::add;
        List<LifelogStatusSnapshot> snapshots = new ArrayList<>();
        TriggerTestSession session = new TriggerTestSession(
                DeskTriggerMode.FACE_UP_OR_DOWN,
                sampler,
                new HapticCuePlayer(vibrator),
                snapshots::add);

        sampler.onProximity(new float[] {0f}, 0L);
        sampler.onGravity(new float[] {0f, 0f, -9.81f}, 0L);
        sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, 0L);
        session.pump();
        assertFalse(session.isPassed());
        assertEquals(0, patterns.size());

        for (int i = 1; i <= 8; i++) {
            long tsNanos = i * 500_000_000L;
            sampler.onGravity(new float[] {0f, 0f, -9.81f}, tsNanos);
            sampler.onAccelerometer(new float[] {0f, 0f, 9.81f}, tsNanos);
            session.pump();
        }

        assertTrue(session.isPassed());
        assertEquals(State.RECORDING, snapshots.get(snapshots.size() - 1).state());
        assertEquals(1, patterns.size());
    }
}
