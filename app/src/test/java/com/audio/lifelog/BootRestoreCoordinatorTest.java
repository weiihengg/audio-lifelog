package com.audio.lifelog;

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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * PURE JVM seam: the production boot coordinator is driven with an injected flag, a read-only
 * permission probe and the real single event store. Only the returned outcome, the re-arm callback
 * count and structured event fields are observed. No Robolectric, service instance or device claim.
 */
public class BootRestoreCoordinatorTest {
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

    private static List<EventEntry> withMarker(TriggerEventStore events, String marker) {
        List<EventEntry> matches = new ArrayList<>();
        for (EventEntry entry : events.entries()) {
            if (entry.details() != null && entry.details().contains(marker)) {
                matches.add(entry);
            }
        }
        return matches;
    }

    private static void assertOutcomeEvent(EventEntry entry, State to) {
        assertEquals(EventType.STATE_TRANSITION, entry.eventType());
        assertEquals(State.DISARMED, entry.fromState());
        assertEquals(to, entry.toState());
    }

    @Test
    public void storedArmed_bootEventAndRestoreOutcome_rearmsExactlyOnce() {
        TriggerEventStore events = store();
        AtomicInteger rearmCalls = new AtomicInteger();
        BootRestoreCoordinator boot = new BootRestoreCoordinator(new FakeFlag(true),
                new FakePermissions(true, true), events, counted(rearmCalls));

        ArmedStateRestorer.Outcome outcome = boot.onBootCompleted();

        assertEquals(ArmedStateRestorer.Outcome.RESTORED, outcome);
        assertEquals("the boot path must re-arm through the ordinary ARM path once", 1,
                rearmCalls.get());
        List<EventEntry> observed = withMarker(events, BootRestoreCoordinator.BOOT_MARKER);
        assertEquals("one boot event", 1, observed.size());
        assertOutcomeEvent(observed.get(0), State.DISARMED);
        List<EventEntry> restored = withMarker(events, BootRestoreCoordinator.RESTORE_MARKER);
        assertEquals("one restore outcome", 1, restored.size());
        assertOutcomeEvent(restored.get(0), State.IDLE);
        assertTrue("boot is recorded before its restore outcome",
                events.entries().get(0).details().contains(BootRestoreCoordinator.BOOT_MARKER));
    }

    @Test
    public void storedDisarmed_bootEventAndRefusal_noRearm() {
        TriggerEventStore events = store();
        AtomicInteger rearmCalls = new AtomicInteger();
        BootRestoreCoordinator boot = new BootRestoreCoordinator(new FakeFlag(false),
                new FakePermissions(true, true), events, counted(rearmCalls));

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, boot.onBootCompleted());

        assertEquals(0, rearmCalls.get());
        assertEquals(1, withMarker(events, BootRestoreCoordinator.BOOT_MARKER).size());
        List<EventEntry> refusal = withMarker(events, BootRestoreCoordinator.RESTORE_MARKER);
        assertEquals(1, refusal.size());
        assertOutcomeEvent(refusal.get(0), State.DISARMED);
    }

    @Test
    public void recordAudioRevoked_bootEventAndNamedRefusal_noRearm() {
        TriggerEventStore events = store();
        AtomicInteger rearmCalls = new AtomicInteger();
        BootRestoreCoordinator boot = new BootRestoreCoordinator(new FakeFlag(true),
                new FakePermissions(false, true), events, counted(rearmCalls));

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, boot.onBootCompleted());

        assertEquals("a revoked grant must never re-arm at boot", 0, rearmCalls.get());
        assertEquals(1, withMarker(events, BootRestoreCoordinator.BOOT_MARKER).size());
        List<EventEntry> refusal = withMarker(events, BootRestoreCoordinator.RESTORE_MARKER);
        assertEquals(1, refusal.size());
        assertTrue(refusal.get(0).details().contains(Manifest.permission.RECORD_AUDIO));
    }

    @Test
    public void postNotificationsRevoked_bootEventAndNamedRefusal_noRearm() {
        TriggerEventStore events = store();
        AtomicInteger rearmCalls = new AtomicInteger();
        BootRestoreCoordinator boot = new BootRestoreCoordinator(new FakeFlag(true),
                new FakePermissions(true, false), events, counted(rearmCalls));

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, boot.onBootCompleted());

        assertEquals(0, rearmCalls.get());
        assertTrue(withMarker(events, BootRestoreCoordinator.RESTORE_MARKER).get(0).details()
                .contains(Manifest.permission.POST_NOTIFICATIONS));
    }

    @Test
    public void ordinaryArmRefused_bootEventAndRefusal_noInventedRestore() {
        TriggerEventStore events = store();
        BootRestoreCoordinator boot = new BootRestoreCoordinator(new FakeFlag(true),
                new FakePermissions(true, true), events,
                () -> ArmedStateRestorer.RearmResult.REFUSED);

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, boot.onBootCompleted());

        assertEquals(1, withMarker(events, BootRestoreCoordinator.BOOT_MARKER).size());
        List<EventEntry> refusal = withMarker(events, BootRestoreCoordinator.RESTORE_MARKER);
        assertEquals(1, refusal.size());
        assertOutcomeEvent(refusal.get(0), State.DISARMED);
    }

    @Test
    public void flagFlippedBetweenBoots_isReadFromTheOneStoreEachTime() {
        TriggerEventStore events = store();
        FakeFlag flag = new FakeFlag(true);
        AtomicInteger rearmCalls = new AtomicInteger();
        ArmedStateRestorer.Rearm rearm = counted(rearmCalls);
        ArmedStateRestorer.Permissions granted = new FakePermissions(true, true);
        BootRestoreCoordinator boot = new BootRestoreCoordinator(flag, granted, events, rearm);

        assertEquals(ArmedStateRestorer.Outcome.RESTORED, boot.onBootCompleted());
        flag.setArmed(false);

        assertEquals("a cached flag would restore on the second boot",
                ArmedStateRestorer.Outcome.STAYED_DISARMED, boot.onBootCompleted());
        assertEquals(1, rearmCalls.get());
        assertEquals("one boot event per boot", 2,
                withMarker(events, BootRestoreCoordinator.BOOT_MARKER).size());
        assertEquals("one outcome per boot", 2,
                withMarker(events, BootRestoreCoordinator.RESTORE_MARKER).size());
    }
}
