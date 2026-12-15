package com.audio.lifelog.integration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.audiocapture.FakeContextTagSource;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.audiocapture.RecorderConfigurationPolicy;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.sensorfusion.SensorReading;
import com.audio.lifelog.settings.DebounceWindow;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.Settings;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.time.ZoneId;
import java.util.Arrays;

/**
 * JVM SETTINGS-WIRING EVIDENCE — the one task-1 settings record is handed to the real runtime with
 * fake sensors, recorder and vibrator. Observations are confined to output adapters and the
 * runtime's read model; no Android framework, device or emulator is involved.
 */
public class FaceUpSettingsWiringTest {
    private static final long BASE_EPOCH_MILLIS = 1_700_000_000_000L;

    @Rule
    public TemporaryFolder files = new TemporaryFolder();

    @Test
    public void faceUpModeFromSettings_startsRecordingThroughTheRealRuntime() {
        Settings chosen = faceUpSettings(DebounceWindow.SECONDS_30);
        Rig rig = rig(chosen);

        rig.feedFaceUp(0.0, 4.0);

        assertEquals(Arrays.asList("start"), rig.backend.commands());
        assertEquals(Arrays.asList("double"), rig.vibrator.shapeNames());
        assertEquals(State.RECORDING, rig.runtime.state());
        assertSame("the domain reads the one canonical record, not a copy",
                chosen, rig.runtime.settings());
    }

    @Test
    public void faceDownOnlySettings_faceUpReadingsNeverStartRecording() {
        Rig rig = rig(Settings.defaults().toBuilder()
                .deskTriggerMode(DeskTriggerMode.FACE_DOWN_ONLY)
                .build());

        rig.feedFaceUp(0.0, 4.0);

        assertEquals(DeskTriggerMode.FACE_DOWN_ONLY, rig.runtime.settings().deskTriggerMode());
        assertEquals(State.IDLE, rig.runtime.state());
        assertTrue(rig.backend.commands().isEmpty());
        assertTrue(rig.vibrator.patterns().isEmpty());
    }

    @Test
    public void selectedDebounceWindow_governsFaceUpSessionFinalization() {
        Rig rig = rig(faceUpSettings(DebounceWindow.SECONDS_15));
        rig.feedFaceUp(0.0, 4.0);
        assertEquals(Arrays.asList("start"), rig.backend.commands());

        // Lift at 5 s; 14 s of suspension must not finalize, 15 s must.
        rig.feedLifted(5.0, 5.0);
        rig.feedLifted(6.0, 19.0);
        assertEquals(Arrays.asList("start", "pause"), rig.backend.commands());
        assertEquals(State.SUSPENDED, rig.runtime.state());

        rig.feedLifted(20.0, 20.0);

        assertEquals(Arrays.asList("start", "pause", "stop"), rig.backend.commands());
        assertEquals(Arrays.asList("double", "suspend", "long"), rig.vibrator.shapeNames());
        assertEquals(State.IDLE, rig.runtime.state());
    }

    @Test
    public void changingOnlyTheModeInSettings_flipsTheSameSensorFeedFromIdleToRecording() {
        Settings off = Settings.defaults().toBuilder()
                .deskTriggerMode(DeskTriggerMode.FACE_DOWN_ONLY)
                .build();
        Rig offRig = rig(off);
        offRig.feedFaceUp(0.0, 4.0);
        assertEquals(State.IDLE, offRig.runtime.state());
        assertTrue(offRig.backend.commands().isEmpty());

        Settings on = off.toBuilder().deskTriggerMode(DeskTriggerMode.FACE_UP_DESK).build();
        Rig onRig = rig(on);
        onRig.feedFaceUp(0.0, 4.0);

        assertEquals(DeskTriggerMode.FACE_UP_DESK, onRig.runtime.settings().deskTriggerMode());
        assertEquals(State.RECORDING, onRig.runtime.state());
        assertEquals(Arrays.asList("start"), onRig.backend.commands());
    }

    // --- helpers -----------------------------------------------------------------------------

    private Settings faceUpSettings(DebounceWindow window) {
        return Settings.defaults().toBuilder()
                .deskTriggerMode(DeskTriggerMode.FACE_UP_DESK)
                .debounceWindow(window)
                .build();
    }

    private Rig rig(Settings settings) {
        ScriptedSensorSource source = new ScriptedSensorSource();
        StepClock clock = new StepClock(BASE_EPOCH_MILLIS, ZoneId.of("UTC"));
        LoggedRecorderBackend backend = new LoggedRecorderBackend(clock);
        CapturingVibrator vibrator = new CapturingVibrator();
        LifelogRuntime runtime = new LifelogRuntime(settings,
                new DebounceStateMachine(settings.debounceSeconds(), settings.deskTriggerMode()),
                source,
                new AudioCaptureCoordinator(new RecordingStore(files.getRoot()), backend,
                        RecorderConfigurationPolicy.configure(new FixedEncoderCapability(true)),
                        clock, settings.deskTriggerMode(), FakeContextTagSource.unavailable(),
                        settings.chunkDuration(), (session, part) -> { }),
                new HapticCuePlayer(vibrator), state -> { });
        runtime.dispatch(ArmEvent.ARM);
        runtime.dispatch(TimerTick.at(0));
        return new Rig(source, clock, backend, vibrator, runtime);
    }

    /** Each rig owns its fakes, so two settings records never share observable output state. */
    private static final class Rig {
        private final ScriptedSensorSource source;
        private final StepClock clock;
        private final LoggedRecorderBackend backend;
        private final CapturingVibrator vibrator;
        private final LifelogRuntime runtime;

        Rig(ScriptedSensorSource source, StepClock clock, LoggedRecorderBackend backend,
                CapturingVibrator vibrator, LifelogRuntime runtime) {
            this.source = source;
            this.clock = clock;
            this.backend = backend;
            this.vibrator = vibrator;
            this.runtime = runtime;
        }

        void feedFaceUp(double from, double to) {
            for (double t = from; t <= to + 1e-9; t += 0.5) {
                source.enqueue(SensorReading.at(t, 9.0, 5.0, 9.81, 0.1, 100.0));
                clock.setEpochMillis(BASE_EPOCH_MILLIS + (long) (t * 1000.0));
            }
            runtime.pumpSensors();
        }

        void feedLifted(double from, double to) {
            for (double t = from; t <= to + 1e-9; t += 1.0) {
                source.enqueue(SensorReading.at(t, 0.0, 5.0, 9.81, 0.1, 100.0));
                clock.setEpochMillis(BASE_EPOCH_MILLIS + (long) (t * 1000.0));
            }
            runtime.pumpSensors();
        }
    }
}
