package com.audio.lifelog.service;

import com.audio.lifelog.state.ArmedStateRestorer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.NetworkFilterEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.settings.Settings;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Pure JVM decision tests: no Android framework, no shadows, no device. */
public class WifiRejoinAutoArmerTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private static final long DAY = 24L * 60 * 60 * 1000L;

    private Settings settings;
    private State state;
    private TriggerEventStore events;
    private AtomicInteger armCalls;
    private WifiRejoinAutoArmer armer;

    @Before
    public void setUp() {
        settings = Settings.defaults();
        state = State.DISARMED;
        events = new TriggerEventStore(filesDir.getRoot(), () -> 1_764_000_000_000L,
                () -> 50, 100, 7 * DAY);
        armCalls = new AtomicInteger();
        armer = new WifiRejoinAutoArmer(() -> settings, () -> state, events,
                () -> {
                    armCalls.incrementAndGet();
                    return ArmedStateRestorer.RearmResult.ARMED;
                });
    }

    private Settings optedIn() {
        return Settings.defaults().toBuilder()
                .wifiFilterEnabled(true)
                .allowedSsids(Arrays.asList("Campus", "Office"))
                .wifiAutoArmOnRejoin(true)
                .build();
    }

    @Test
    public void toggleOff_defaultDoesNothing_evenOnAnAllowedNetwork() {
        settings = Settings.defaults().toBuilder()
                .wifiFilterEnabled(true)
                .allowedSsids(Arrays.asList("Campus"))
                .build();

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.connectedTo("Campus"));

        assertEquals(WifiRejoinAutoArmer.Outcome.NO_ATTEMPT, outcome);
        assertEquals(0, armCalls.get());
        assertTrue(events.entries().isEmpty());
    }

    @Test
    public void autoArmOnButFilterOff_neverAttempts() {
        settings = Settings.defaults().toBuilder()
                .allowedSsids(Arrays.asList("Campus"))
                .wifiAutoArmOnRejoin(true)
                .build();

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.connectedTo("Campus"));

        assertEquals(WifiRejoinAutoArmer.Outcome.NO_ATTEMPT, outcome);
        assertEquals(0, armCalls.get());
        assertTrue(events.entries().isEmpty());
    }

    @Test
    public void optedInButNonWhitelistedNetwork_neverAttempts() {
        settings = optedIn();

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.connectedTo("Guest"));

        assertEquals(WifiRejoinAutoArmer.Outcome.NO_ATTEMPT, outcome);
        assertEquals(0, armCalls.get());
        assertTrue("a non-attempt must not write a timeline row", events.entries().isEmpty());
    }

    @Test
    public void disconnectedEvent_neverAttempts() {
        settings = optedIn();

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.disconnected());

        assertEquals(WifiRejoinAutoArmer.Outcome.NO_ATTEMPT, outcome);
        assertEquals(0, armCalls.get());
        assertTrue(events.entries().isEmpty());
    }

    @Test
    public void alreadyArmed_neverAttempts() {
        settings = optedIn();
        state = State.IDLE;

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.connectedTo("Office"));

        assertEquals(WifiRejoinAutoArmer.Outcome.NO_ATTEMPT, outcome);
        assertEquals(0, armCalls.get());
        assertTrue(events.entries().isEmpty());
    }

    @Test
    public void optedInWhitelistedRejoin_armsOnce_andRecordsAttemptThenOutcome() {
        settings = optedIn();

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.connectedTo("Office"));

        assertEquals(WifiRejoinAutoArmer.Outcome.ARMED, outcome);
        assertEquals("the ordinary arm path runs exactly once", 1, armCalls.get());
        List<EventEntry> entries = events.entries();
        assertEquals(2, entries.size());
        assertEquals(State.DISARMED, entries.get(0).fromState());
        assertEquals(State.DISARMED, entries.get(0).toState());
        assertTrue(entries.get(0).details().contains(WifiRejoinAutoArmer.EVENT_MARKER));
        assertTrue(entries.get(0).details().contains("Office"));
        assertEquals("the attempt is followed by the real transition",
                State.IDLE, entries.get(1).toState());
        assertTrue(entries.get(1).details().contains("Office"));
    }

    @Test
    public void refusedArm_staysDisarmed_andRecordsTheRefusedOutcome() {
        settings = optedIn();
        armer = armerWith(ArmedStateRestorer.RearmResult.REFUSED);

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.connectedTo("Office"));

        assertEquals(WifiRejoinAutoArmer.Outcome.STAYED_DISARMED, outcome);
        assertEquals(1, armCalls.get());
        List<EventEntry> entries = events.entries();
        assertEquals(2, entries.size());
        assertEquals(State.DISARMED, entries.get(1).toState());
        assertTrue(entries.get(1).details().contains("REFUSED"));
    }

    @Test
    public void secondWhitelistedEventWhileIdle_doesNotAttemptAgain() {
        settings = optedIn();
        armer.onNetworkEvent(NetworkFilterEvent.connectedTo("Office"));
        state = State.IDLE;

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.connectedTo("Campus"));

        assertEquals(WifiRejoinAutoArmer.Outcome.NO_ATTEMPT, outcome);
        assertEquals(1, armCalls.get());
        assertEquals("no invented second transition", 2, events.entries().size());
    }

    @Test
    public void alreadyArmedCallback_doesNotInventAnOutcomeRow() {
        settings = optedIn();
        armer = armerWith(ArmedStateRestorer.RearmResult.ALREADY_ARMED);

        WifiRejoinAutoArmer.Outcome outcome = armer.onNetworkEvent(
                NetworkFilterEvent.connectedTo("Office"));

        assertEquals(WifiRejoinAutoArmer.Outcome.NO_ATTEMPT, outcome);
        assertEquals("the attempt row remains, no outcome is invented",
                1, events.entries().size());
    }

    private WifiRejoinAutoArmer armerWith(ArmedStateRestorer.RearmResult result) {
        return new WifiRejoinAutoArmer(() -> settings, () -> state, events,
                () -> {
                    armCalls.incrementAndGet();
                    return result;
                });
    }
}
