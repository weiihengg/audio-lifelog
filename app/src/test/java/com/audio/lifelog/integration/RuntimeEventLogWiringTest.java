package com.audio.lifelog.integration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.eventlog.EventLogFormatter;
import com.audio.lifelog.eventlog.EventRow;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.sensorfusion.SensorReading;
import com.audio.lifelog.settings.ChunkDuration;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.Settings;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/** Verifies LifelogRuntime records transitions with trigger details into TriggerEventStore. */
public class RuntimeEventLogWiringTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void runtimeTransitions_recordHumanReadableDetailsAndLocalTime() throws Exception {
        long baseUtc = Instant.parse("2026-12-01T10:00:00Z").toEpochMilli();
        TriggerEventStore store = new TriggerEventStore(
                temp.newFolder("files"), () -> baseUtc, () -> 85, 2000, 7L * 24 * 60 * 60 * 1000);
        ScriptedSensorSource source = new ScriptedSensorSource();
        Settings settings = Settings.defaults().toBuilder()
                .liftGraceSeconds(0L)
                .deskTriggerMode(DeskTriggerMode.FACE_UP_OR_DOWN)
                .build();
        AudioCaptureCoordinator audio = new AudioCaptureCoordinator(
                new RecordingStore(temp.newFolder("rec")),
                new LoggedRecorderBackend(),
                com.audio.lifelog.audiocapture.RecorderConfigurationPolicy.configure(() -> true),
                new com.audio.lifelog.audiocapture.SystemRecordingClock(),
                settings.deskTriggerMode(),
                com.audio.lifelog.audiocapture.FakeContextTagSource.unavailable(),
                ChunkDuration.MINUTES_30,
                (s, p) -> { });
        LifelogRuntime runtime = new LifelogRuntime(
                settings,
                new DebounceStateMachine(settings),
                source,
                audio,
                new HapticCuePlayer(new CapturingVibrator()),
                s -> { },
                store);

        runtime.dispatch(ArmEvent.ARM);
        for (int i = 0; i <= 8; i++) {
            source.enqueue(SensorReading.at(i * 0.5, -9.81, 0.0, 9.81, 0.0, 0.0));
        }
        runtime.pumpSensors();
        assertEquals(State.RECORDING, runtime.state());

        source.enqueue(SensorReading.at(5.0, 1.0, 5.0, 10.2, 1.5, 100.0));
        runtime.pumpSensors();
        assertEquals(State.SUSPENDED, runtime.state());

        List<EventEntry> entries = store.entries();
        assertEquals(3, entries.size());
        assertEquals(EventType.STATE_TRANSITION, entries.get(0).eventType());
        assertEquals(State.IDLE, entries.get(0).toState());
        assertEquals(State.RECORDING, entries.get(1).toState());
        assertTrue(entries.get(1).details(),
                entries.get(1).details().toLowerCase().contains("face-down"));
        assertEquals(State.SUSPENDED, entries.get(2).toState());
        assertTrue(entries.get(2).details(),
                entries.get(2).details().toLowerCase().contains("lifted"));

        EventLogFormatter formatter = new EventLogFormatter(2000, 7, ZoneId.of("Asia/Kuala_Lumpur"));
        List<EventRow> rows = formatter.rows(entries);
        assertTrue(rows.get(0).timestampLabel(),
                rows.get(0).timestampLabel().startsWith("2026-12-01 18:00:00"));
    }
}
