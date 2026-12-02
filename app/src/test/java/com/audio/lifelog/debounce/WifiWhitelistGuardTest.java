package com.audio.lifelog.debounce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.settings.Settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/**
 * PURE JVM DOMAIN EVIDENCE — network events are injected through the public
 * {@link DebounceStateMachine#onEvent} boundary and every result is observed on the returned
 * {@link Transition}. No Android framework, no Wi-Fi hardware, no location permission and no
 * live router: whitelisted SSIDs are value events supplied by this test.
 */
public class WifiWhitelistGuardTest {

    @Test
    public void filterOff_networkEventsAreInert_andOfflineDeskRecordingStillStarts() {
        DebounceStateMachine machine = armed(false, Collections.emptyList());
        machine.onEvent(TimerTick.at(10));
        assertTrue("no SSID check happens with the filter off",
                machine.onEvent(NetworkFilterEvent.connectedTo("Guest")).effects().isEmpty());
        assertTrue("a disconnect is ignored while the filter is off",
                machine.onEvent(NetworkFilterEvent.disconnected()).effects().isEmpty());

        Transition t = placeFlatPhone(machine);

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
    }

    @Test
    public void filterOn_whitelistedNetworkAllowsRecording() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus", "Office"));
        machine.onEvent(TimerTick.at(10));
        machine.onEvent(NetworkFilterEvent.connectedTo("Office"));

        Transition t = placeFlatPhone(machine);

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
    }

    @Test
    public void filterOn_beforeAnyNetworkReport_aFlatPhoneDoesNotRecord() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus"));
        machine.onEvent(TimerTick.at(10));

        Transition blocked = placeFlatPhone(machine);
        assertEquals("an unknown network is not evidence of a whitelisted network",
                State.IDLE, machine.state());
        assertTrue(commands(blocked).isEmpty());

        Transition allowed = machine.onEvent(NetworkFilterEvent.connectedTo("Campus"));
        assertEquals(State.RECORDING, machine.state());
        assertEquals("reconnecting to a whitelisted network completes the pending trigger",
                Arrays.asList(RecorderCommand.START), commands(allowed));
    }

    @Test
    public void filterOn_nonWhitelistedNetworkWhileIdle_disarmsImmediately() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus"));
        machine.onEvent(TimerTick.at(10));

        Transition t = machine.onEvent(NetworkFilterEvent.connectedTo("Guest"));

        assertEquals(State.DISARMED, machine.state());
        assertTrue("an idle disarm has no recorder command", t.recorderCommands().isEmpty());
        assertTrue(t.hapticCues().isEmpty());
        assertTrue(t.metadataWrites().isEmpty());
        Transition after = placeFlatPhone(machine);
        assertTrue("a disarmed app cannot record", commands(after).isEmpty());
    }

    @Test
    public void filterOn_disconnectWhileIdle_disarmsImmediately() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus"));

        machine.onEvent(NetworkFilterEvent.disconnected());

        assertEquals(State.DISARMED, machine.state());
    }

    @Test
    public void filterOn_nonWhitelistedNetworkWhileRecording_suspendsThenFinalizesAtTheChosenWindow() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus"));
        String session = startRecording(machine, 10);
        machine.onEvent(TimerTick.at(14));

        Transition suspended = machine.onEvent(NetworkFilterEvent.connectedTo("Guest"));
        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commands(suspended));
        assertEquals(session, machine.currentSessionId());

        Transition inside = machine.onEvent(TimerTick.at(43));
        assertEquals(State.SUSPENDED, machine.state());
        assertTrue("no finalize before the 30 s window: " + inside, inside.effects().isEmpty());

        Transition t = machine.onEvent(TimerTick.at(44));
        assertEquals(State.IDLE, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.STOP), commands(t));
        assertEquals(1, t.metadataWrites().size());
        assertEquals(1, t.metadataWrites().get(0).pauseCount());
        assertEquals("only the 10..14 s whitelisted segment is banked", 4,
                t.metadataWrites().get(0).recordedSeconds());
        assertEquals(44, t.metadataWrites().get(0).finalizedAtSecond());
        assertNull(machine.currentSessionId());
    }

    @Test
    public void filterOn_disconnectWhileRecording_usesTheSameSuspendAndFinalizePath() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus"));
        startRecording(machine, 10);

        Transition t = machine.onEvent(NetworkFilterEvent.disconnected());

        assertEquals(State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commands(t));
        assertTrue(t.metadataWrites().isEmpty());
        machine.onEvent(TimerTick.at(39));
        assertEquals("the 30 s window is still open at 29 s", State.SUSPENDED, machine.state());
        assertEquals(1, machine.onEvent(TimerTick.at(40)).metadataWrites().size());
    }

    @Test
    public void filterOn_recurringSsidChangesOnlyEmitOnTransitions() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus"));

        assertTrue(commands(machine.onEvent(NetworkFilterEvent.connectedTo("Campus"))).isEmpty());
        assertTrue(commands(machine.onEvent(NetworkFilterEvent.connectedTo("Campus"))).isEmpty());
        assertEquals(State.IDLE, machine.state());
        Transition blocked = machine.onEvent(NetworkFilterEvent.connectedTo("Guest"));
        assertEquals(State.DISARMED, machine.state());
        assertTrue(blocked.recorderCommands().isEmpty());
    }

    @Test
    public void finalizationKeepsTheWhitelistedNetworkLatch_soTheNextPlacementRecords() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus"));
        String first = startRecording(machine, 10);
        // A normal lift ends the session; the phone is still on the whitelisted network, and no
        // NetworkFilterEvent is injected after finalization.
        machine.onEvent(OrientationEvent.LIFTED);
        Transition finalized = machine.onEvent(TimerTick.at(40));
        assertEquals(State.IDLE, machine.state());
        assertEquals(1, finalized.metadataWrites().size());
        assertNull(machine.currentSessionId());

        // No new NetworkFilterEvent: the phone is still on the whitelisted network, so the
        // domain must not silently forget that fact at the session boundary.
        machine.onEvent(TimerTick.at(41));
        Transition t = placeFlatPhone(machine);
        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
        assertNotEquals("a fresh session id is allocated", first, machine.currentSessionId());
    }

    @Test
    public void masterToggleOff_appliesImmediately_keepsTheList_andRestoresOfflineRecording() {
        DebounceStateMachine machine = armed(true, Arrays.asList("Campus"));
        machine.onEvent(NetworkFilterEvent.disconnected());
        assertEquals(State.DISARMED, machine.state());

        // Applying the stored record with the restriction off changes only the Wi-Fi policy;
        // no re-arm through a new machine is needed for the toggle to take effect.
        machine.applyWifiFilter(wifiSettings(false, Arrays.asList("Campus")));
        machine.onEvent(ArmEvent.ARM);
        machine.onEvent(TimerTick.at(10));
        machine.onEvent(NetworkFilterEvent.connectedTo("Guest"));
        Transition t = placeFlatPhone(machine);

        assertEquals(State.RECORDING, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
        assertEquals(Arrays.asList("Campus"), machine.allowedSsids());
    }

    @Test
    public void masterToggleOnAgain_rechecksTheSavedList() {
        DebounceStateMachine machine = armed(false, Arrays.asList("Campus"));
        machine.applyWifiFilter(wifiSettings(true, Arrays.asList("Campus")));
        Transition onNetwork = machine.onEvent(NetworkFilterEvent.connectedTo("Campus"));
        Transition placement = placeFlatPhone(machine);
        assertEquals("the whitelisted network is the guard that completes this trigger",
                Arrays.asList(RecorderCommand.START),
                commands(onNetwork, placement));

        machine.applyWifiFilter(wifiSettings(true, Arrays.asList("Campus")));
        Transition blocked = machine.onEvent(NetworkFilterEvent.connectedTo("Guest"));
        assertEquals("re-enabling applies to the active session too",
                State.SUSPENDED, machine.state());
        assertEquals(Arrays.asList(RecorderCommand.PAUSE), commands(blocked));
    }

    @Test
    public void networkFilterEvent_isAValueEvent() {
        assertEquals("Campus", NetworkFilterEvent.connectedTo("Campus").ssid());
        assertTrue(NetworkFilterEvent.connectedTo("Campus").isConnected());
        assertNull(NetworkFilterEvent.disconnected().ssid());
        assertTrue(!NetworkFilterEvent.disconnected().isConnected());
    }

    // --- helpers -----------------------------------------------------------------------------

    private static Settings wifiSettings(boolean filterEnabled, List<String> allowed) {
        return Settings.defaults().toBuilder()
                .liftGraceSeconds(0L)
                .wifiFilterEnabled(filterEnabled)
                .allowedSsids(allowed)
                .build();
    }

    private static DebounceStateMachine armed(boolean filterEnabled, List<String> allowed) {
        DebounceStateMachine machine = new DebounceStateMachine(
                wifiSettings(filterEnabled, allowed));
        machine.onEvent(ArmEvent.ARM);
        return machine;
    }

    /** A complete v0.0.1 face-down trigger: orientation, proximity and stillness. */
    private static Transition placeFlatPhone(DebounceStateMachine machine) {
        machine.onEvent(OrientationEvent.FACE_DOWN);
        machine.onEvent(ProximityEvent.COVERED);
        return machine.onEvent(MotionVariance.sample(0.01, 3));
    }

    private static String startRecording(DebounceStateMachine machine, long second) {
        machine.onEvent(TimerTick.at(second));
        machine.onEvent(NetworkFilterEvent.connectedTo("Campus"));
        Transition t = placeFlatPhone(machine);
        assertEquals(Arrays.asList(RecorderCommand.START), commands(t));
        assertNotNull(machine.currentSessionId());
        return machine.currentSessionId();
    }

    private static List<RecorderCommand> commands(Transition... transitions) {
        List<RecorderCommand> result = new ArrayList<>();
        for (Transition transition : transitions) {
            for (Effect effect : transition.effects()) {
                if (effect instanceof Effect.RecorderCommandEmitted) {
                    result.add(((Effect.RecorderCommandEmitted) effect).command());
                }
            }
        }
        return result;
    }
}
