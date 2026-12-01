package com.audio.lifelog.debounce;

import static org.junit.Assert.assertEquals;

import com.audio.lifelog.sensorfusion.SensorEventSource;
import com.audio.lifelog.sensorfusion.SensorFusionAdapter;
import com.audio.lifelog.sensorfusion.SensorReading;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.Settings;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Verifies unified {@link DeskTriggerMode#FACE_UP_OR_DOWN} triggers on either desk posture. */
public class FaceUpOrDownModeTest {

    @Test
    public void settingsDefaults_usesFaceUpOrDown() {
        assertEquals(DeskTriggerMode.FACE_UP_OR_DOWN, Settings.defaults().deskTriggerMode());
    }

    @Test
    public void faceDownPlacement_triggersRecording_inFaceUpOrDownMode() {
        List<SensorReading> readings = new ArrayList<>();
        for (int i = 0; i <= 8; i++) {
            readings.add(SensorReading.at(i * 0.5, -9.81, 0.0, 9.81, 0.0, 0.0));
        }
        SensorEventSource source = () -> {
            List<SensorReading> batch = new ArrayList<>(readings);
            readings.clear();
            return batch;
        };
        DebounceStateMachine machine = new DebounceStateMachine(30, DeskTriggerMode.FACE_UP_OR_DOWN);
        machine.onEvent(ArmEvent.ARM);
        SensorFusionAdapter fusion = new SensorFusionAdapter(
                source, machine, DeskTriggerMode.FACE_UP_OR_DOWN);

        fusion.pump();

        assertEquals(State.RECORDING, machine.state());
    }

    @Test
    public void faceUpPlacement_triggersRecording_inFaceUpOrDownMode() {
        List<SensorReading> readings = new ArrayList<>();
        for (int i = 0; i <= 10; i++) {
            readings.add(SensorReading.at(i * 0.5, 9.81, 5.0, 9.81, 0.1, 150.0));
        }
        SensorEventSource source = () -> {
            List<SensorReading> batch = new ArrayList<>(readings);
            readings.clear();
            return batch;
        };
        DebounceStateMachine machine = new DebounceStateMachine(30, DeskTriggerMode.FACE_UP_OR_DOWN);
        machine.onEvent(ArmEvent.ARM);
        SensorFusionAdapter fusion = new SensorFusionAdapter(
                source, machine, DeskTriggerMode.FACE_UP_OR_DOWN);

        fusion.pump();

        assertEquals(State.RECORDING, machine.state());
    }

    @Test
    public void liftingFromFaceDown_suspendsRecording_inFaceUpOrDownMode() {
        List<SensorReading> readings = new ArrayList<>();
        for (int i = 0; i <= 8; i++) {
            readings.add(SensorReading.at(i * 0.5, -9.81, 0.0, 9.81, 0.0, 0.0));
        }
        SensorEventSource source = () -> {
            List<SensorReading> batch = new ArrayList<>(readings);
            readings.clear();
            return batch;
        };
        DebounceStateMachine machine = new DebounceStateMachine(30, DeskTriggerMode.FACE_UP_OR_DOWN);
        machine.onEvent(ArmEvent.ARM);
        SensorFusionAdapter fusion = new SensorFusionAdapter(
                source, machine, DeskTriggerMode.FACE_UP_OR_DOWN);
        fusion.pump();
        assertEquals(State.RECORDING, machine.state());

        readings.add(SensorReading.at(5.0, 2.0, 5.0, 10.5, 2.0, 100.0));
        fusion.pump();

        assertEquals(State.SUSPENDED, machine.state());
    }
}
