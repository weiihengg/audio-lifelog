package com.audio.lifelog.state;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.Manifest;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.TriggerEventStore;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * PURE JVM seam: the production restore coordinator is driven with an injected flag store and re-arm
 * callback; its outcome and the one real event store are the only observations. Assertions use the
 * store's structured fields and the platform's canonical permission names, not prose rewrites.
 * No Robolectric and no device claim.
 */
public class ArmedStateRestorerTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private static final long START = 1_764_000_000_000L;
    private static final long WEEK = 7L * 24 * 60 * 60 * 1000;

    private static final class FakeFlag implements ArmedStateStore {
        private boolean armed;

        FakeFlag(boolean armed) {
            this.armed = armed;
        }

        @Override
        public boolean isArmed() {
            return armed;
        }

        @Override
        public void setArmed(boolean value) {
            armed = value;
        }
    }

    private static final class FakePermissions implements ArmedStateRestorer.Permissions {
        private final boolean recordAudio;
        private final boolean postNotifications;

        FakePermissions(boolean recordAudio, boolean postNotifications) {
            this.recordAudio = recordAudio;
            this.postNotifications = postNotifications;
        }

        @Override
        public boolean recordAudioGranted() {
            return recordAudio;
        }

        @Override
        public boolean postNotificationsGranted() {
            return postNotifications;
        }
    }

    private TriggerEventStore store() {
        return new TriggerEventStore(filesDir.getRoot(), () -> START, () -> 50, 100, WEEK);
    }

    private static ArmedStateRestorer.Rearm counted(AtomicInteger calls) {
        return () -> {
            calls.incrementAndGet();
            return ArmedStateRestorer.RearmResult.ARMED;
        };
    }

    @Test
    public void storedArmed_withBothPermissionsGranted_restoresArmedAndRecordsOutcome() {
        TriggerEventStore events = store();
        AtomicInteger rearmCalls = new AtomicInteger();
        ArmedStateRestorer restorer = new ArmedStateRestorer(new FakeFlag(true),
                new FakePermissions(true, true), events, counted(rearmCalls));

        ArmedStateRestorer.Outcome outcome = restorer.restore();

        assertEquals(ArmedStateRestorer.Outcome.RESTORED, outcome);
        assertEquals("exactly one re-arm callback", 1, rearmCalls.get());
        List<EventEntry> entries = events.entries();
        assertEquals("one restore outcome in the one store", 1, entries.size());
        assertEquals(EventType.STATE_TRANSITION, entries.get(0).eventType());
        assertEquals(State.DISARMED, entries.get(0).fromState());
        assertEquals(State.IDLE, entries.get(0).toState());
        assertTrue(entries.get(0).details().contains(ArmedStateRestorer.EVENT_MARKER));
    }

    @Test
    public void recordAudioRevoked_staysDisarmedRecordsWhyAndNeverRearms() {
        TriggerEventStore events = store();
        AtomicInteger rearmCalls = new AtomicInteger();
        ArmedStateRestorer restorer = new ArmedStateRestorer(new FakeFlag(true),
                new FakePermissions(false, true), events, counted(rearmCalls));

        ArmedStateRestorer.Outcome outcome = restorer.restore();

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, outcome);
        assertEquals("a revoked permission must never arm", 0, rearmCalls.get());
        List<EventEntry> entries = events.entries();
        assertEquals(1, entries.size());
        assertEquals(State.DISARMED, entries.get(0).toState());
        assertTrue(entries.get(0).details().contains(Manifest.permission.RECORD_AUDIO));
    }

    @Test
    public void postNotificationsRevoked_staysDisarmedRecordsWhyAndNeverRearms() {
        TriggerEventStore events = store();
        AtomicInteger rearmCalls = new AtomicInteger();
        ArmedStateRestorer restorer = new ArmedStateRestorer(new FakeFlag(true),
                new FakePermissions(true, false), events, counted(rearmCalls));

        ArmedStateRestorer.Outcome outcome = restorer.restore();

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, outcome);
        assertEquals(0, rearmCalls.get());
        assertEquals(State.DISARMED, events.entries().get(0).toState());
        assertTrue(events.entries().get(0).details()
                .contains(Manifest.permission.POST_NOTIFICATIONS));
    }

    @Test
    public void bothPermissionsRevoked_recordsBothReasonsInOneEntry() {
        TriggerEventStore events = store();
        ArmedStateRestorer restorer = new ArmedStateRestorer(new FakeFlag(true),
                new FakePermissions(false, false), events,
                () -> ArmedStateRestorer.RearmResult.ARMED);

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, restorer.restore());

        List<EventEntry> entries = events.entries();
        assertEquals(1, entries.size());
        assertTrue(entries.get(0).details().contains(Manifest.permission.RECORD_AUDIO));
        assertTrue(entries.get(0).details().contains(Manifest.permission.POST_NOTIFICATIONS));
    }

    @Test
    public void storedDisarmed_staysDisarmedRecordsOutcomeAndNeverRearms() {
        TriggerEventStore events = store();
        AtomicInteger rearmCalls = new AtomicInteger();
        ArmedStateRestorer restorer = new ArmedStateRestorer(new FakeFlag(false),
                new FakePermissions(true, true), events, counted(rearmCalls));

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, restorer.restore());

        assertEquals(0, rearmCalls.get());
        List<EventEntry> entries = events.entries();
        assertEquals(1, entries.size());
        assertEquals(State.DISARMED, entries.get(0).toState());
        assertTrue(entries.get(0).details().contains(ArmedStateRestorer.EVENT_MARKER));
    }

    @Test
    public void rearmRefused_staysDisarmedAndRecordsOutcome() {
        TriggerEventStore events = store();
        ArmedStateRestorer restorer = new ArmedStateRestorer(new FakeFlag(true),
                new FakePermissions(true, true), events,
                () -> ArmedStateRestorer.RearmResult.REFUSED);

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, restorer.restore());

        List<EventEntry> entries = events.entries();
        assertEquals(1, entries.size());
        assertEquals(State.DISARMED, entries.get(0).toState());
        assertTrue(entries.get(0).details().contains(ArmedStateRestorer.EVENT_MARKER));
    }

    @Test
    public void alreadyArmedCallback_recordsNoInventedTransition() {
        TriggerEventStore events = store();
        ArmedStateRestorer restorer = new ArmedStateRestorer(new FakeFlag(true),
                new FakePermissions(true, true), events,
                () -> ArmedStateRestorer.RearmResult.ALREADY_ARMED);

        assertEquals(ArmedStateRestorer.Outcome.RESTORED, restorer.restore());

        assertTrue("no DISARMED -> IDLE transition happened", events.entries().isEmpty());
    }

    @Test
    public void outOfBandFlagChange_isHonouredOnTheNextRestore() {
        TriggerEventStore events = store();
        FakeFlag flag = new FakeFlag(true);
        AtomicInteger rearmCalls = new AtomicInteger();
        ArmedStateRestorer restorer = new ArmedStateRestorer(flag,
                new FakePermissions(true, true), events, counted(rearmCalls));

        assertEquals(ArmedStateRestorer.Outcome.RESTORED, restorer.restore());
        flag.setArmed(false);

        assertEquals("a cached flag would still re-arm here",
                ArmedStateRestorer.Outcome.STAYED_DISARMED, restorer.restore());
        assertEquals(1, rearmCalls.get());
        assertEquals("one entry per real decision", 2, events.entries().size());
    }
}
