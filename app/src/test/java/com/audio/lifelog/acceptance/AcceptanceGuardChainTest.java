package com.audio.lifelog.acceptance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.ActivityEvent;
import com.audio.lifelog.debounce.AmbientLight;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.DomainEvent;
import com.audio.lifelog.debounce.LateralAcceleration;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.NetworkFilterEvent;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.RecorderCommand;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.Settings;

import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stage 1 of the acceptance run. All four contextual guards are driven through the same pure
 * domain seam and each writes one trace artifact. No sensor, router, location fix or device is
 * involved.
 */
public class AcceptanceGuardChainTest {

    @Test
    public void faceDown_liftAndDebounceExpiry_finalizeOnce() throws Exception {
        DebounceStateMachine machine = new DebounceStateMachine(
                Settings.defaults().toBuilder().liftGraceSeconds(0L).build());
        List<Transition> transitions = new ArrayList<>();
        send(machine, transitions, ArmEvent.ARM, TimerTick.at(0),
                OrientationEvent.FACE_DOWN, ProximityEvent.COVERED,
                MotionVariance.sample(0.01, 3));
        send(machine, transitions, TimerTick.at(4), OrientationEvent.LIFTED);
        send(machine, transitions, TimerTick.at(34));

        assertEquals(List.of(RecorderCommand.START, RecorderCommand.PAUSE, RecorderCommand.STOP),
                commands(transitions));
        SessionMetadata metadata = onlyMetadata(transitions);
        assertEquals(1, metadata.pauseCount());
        assertEquals(4L, metadata.recordedSeconds());
        assertEquals(34L, metadata.finalizedAtSecond());
        report("01-guards/face-down.json", "face-down", "FACE_DOWN_ONLY", transitions);
    }

    @Test
    public void faceUp_guardedPlacementLiftAndExpiry_finalizeOnce() throws Exception {
        Settings settings = Settings.defaults().toBuilder()
                .liftGraceSeconds(0L)
                .deskTriggerMode(DeskTriggerMode.FACE_UP_DESK).build();
        DebounceStateMachine machine = new DebounceStateMachine(settings);
        List<Transition> transitions = new ArrayList<>();
        send(machine, transitions, ArmEvent.ARM, TimerTick.at(0),
                OrientationEvent.FACE_UP, ProximityEvent.EXPOSED,
                AmbientLight.sample(20.0), LateralAcceleration.sample(1.0),
                MotionVariance.sample(0.01, 4));
        send(machine, transitions, TimerTick.at(4), OrientationEvent.LIFTED);
        send(machine, transitions, TimerTick.at(34));

        assertEquals(List.of(RecorderCommand.START, RecorderCommand.PAUSE, RecorderCommand.STOP),
                commands(transitions));
        SessionMetadata metadata = onlyMetadata(transitions);
        assertEquals(4L, metadata.recordedSeconds());
        report("01-guards/face-up.json", "face-up", "FACE_UP_DESK", transitions);
    }

    @Test
    public void transitWhileStillFlat_suspendsThenFinalizesOnlyPreTransitSeconds()
            throws Exception {
        Settings settings = Settings.defaults().toBuilder().transitInhibitEnabled(true).build();
        DebounceStateMachine machine = new DebounceStateMachine(settings);
        List<Transition> transitions = new ArrayList<>();
        send(machine, transitions, ArmEvent.ARM, TimerTick.at(0),
                OrientationEvent.FACE_DOWN, ProximityEvent.COVERED,
                MotionVariance.sample(0.01, 3));
        send(machine, transitions, TimerTick.at(4), ActivityEvent.of(ActivityEvent.Kind.WALKING));
        send(machine, transitions, TimerTick.at(34));

        assertEquals(List.of(RecorderCommand.START, RecorderCommand.PAUSE, RecorderCommand.STOP),
                commands(transitions));
        SessionMetadata metadata = onlyMetadata(transitions);
        assertEquals(1, metadata.pauseCount());
        assertEquals(4L, metadata.recordedSeconds());
        report("01-guards/transit.json", "transit", "WALKING", transitions);
    }

    @Test
    public void networkFilter_nonWhitelistedSsidDisarmsThenWhitelistedSessionFinalizes()
            throws Exception {
        Settings settings = Settings.defaults().toBuilder()
                .wifiFilterEnabled(true).allowedSsids(List.of("Campus")).build();
        DebounceStateMachine machine = new DebounceStateMachine(settings);
        List<Transition> transitions = new ArrayList<>();
        send(machine, transitions, ArmEvent.ARM, TimerTick.at(0),
                NetworkFilterEvent.connectedTo("Guest"),
                OrientationEvent.FACE_DOWN, ProximityEvent.COVERED,
                MotionVariance.sample(0.01, 3));
        assertTrue("a non-whitelisted SSID must not start capture", commands(transitions).isEmpty());
        assertEquals(State.DISARMED, machine.state());

        send(machine, transitions, ArmEvent.ARM,
                NetworkFilterEvent.connectedTo("Campus"),
                OrientationEvent.FACE_DOWN, ProximityEvent.COVERED,
                MotionVariance.sample(0.01, 3));
        send(machine, transitions, TimerTick.at(4),
                NetworkFilterEvent.connectedTo("Guest"));
        send(machine, transitions, TimerTick.at(34));
        assertEquals(List.of(RecorderCommand.START, RecorderCommand.PAUSE, RecorderCommand.STOP),
                commands(transitions));
        SessionMetadata metadata = onlyMetadata(transitions);
        assertEquals(4L, metadata.recordedSeconds());
        report("01-guards/network-filter.json", "network-filter", "Campus->Guest", transitions);
    }

    private static void send(DebounceStateMachine machine, List<Transition> transitions,
            DomainEvent... events) {
        for (DomainEvent event : events) {
            transitions.add(machine.onEvent(event));
        }
    }

    private static List<RecorderCommand> commands(List<Transition> transitions) {
        List<RecorderCommand> all = new ArrayList<>();
        for (Transition transition : transitions) {
            all.addAll(transition.recorderCommands());
        }
        return all;
    }

    private static SessionMetadata onlyMetadata(List<Transition> transitions) {
        List<SessionMetadata> writes = new ArrayList<>();
        for (Transition transition : transitions) {
            writes.addAll(transition.metadataWrites());
        }
        assertEquals("exactly one metadata write at finalization", 1, writes.size());
        return writes.get(0);
    }

    private static void report(String file, String scenario, String guardedState,
            List<Transition> transitions) throws Exception {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("stage", "01-guards");
        report.put("scenario", scenario);
        report.put("guardedState", guardedState);
        report.put("commands", commands(transitions).stream().map(Enum::name).toList());
        report.put("finalState", transitions.get(transitions.size() - 1).toState().name());
        report.put("eventCount", transitions.size());
        report.put("metadataWrites", transitions.stream()
                .flatMap(t -> t.metadataWrites().stream()).count());
        AcceptanceArtifacts.writeJson(file, AcceptanceJson.value(report));
    }
}
