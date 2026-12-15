package com.audio.lifelog.events;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.debounce.State;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Properties;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Filesystem seam: a real temporary directory stands in for {@code filesDir}. An injected clock
 * and battery source make every observation deterministic. This is a plain JVM test — no Android
 * framework, no Robolectric shadows and no device claim.
 */
public class TriggerEventStoreTest {
    @Rule
    public TemporaryFolder filesDir = new TemporaryFolder();

    private static final long START = 1_764_000_000_000L;
    private static final long DAY = 24L * 60 * 60 * 1000;

    private File eventFile() {
        return new File(new File(filesDir.getRoot(), "logs"), "trigger_events.jsonl");
    }

    private List<String> lines() throws IOException {
        return Files.readAllLines(eventFile().toPath(), StandardCharsets.UTF_8);
    }

    @Test
    public void recordTransition_writesOneTimestampedLineWithEveryStructuredField()
            throws Exception {
        MutableClock clock = new MutableClock(START);
        TriggerEventStore store = new TriggerEventStore(filesDir.getRoot(), clock, () -> 72,
                10, 7 * DAY);

        store.recordTransition(State.IDLE, State.RECORDING, "session ses-7");

        assertEquals(1, lines().size());
        assertEquals("{\"timestampUtc\":1764000000000,\"eventType\":\"STATE_TRANSITION\","
                        + "\"fromState\":\"IDLE\",\"toState\":\"RECORDING\",\"reason\":null,"
                        + "\"batteryPct\":72,\"details\":\"session ses-7\"}",
                lines().get(0));
        assertEquals("the injected clock, not the host clock, stamps the entry",
                START, clock.lastRead());
    }

    @Test
    public void repeatedGuardRejections_throttleToOneEntryPerStateAndReasonChange()
            throws Exception {
        MutableClock clock = new MutableClock(START);
        TriggerEventStore store = new TriggerEventStore(filesDir.getRoot(), clock, () -> 55,
                10, 7 * DAY);

        for (int sample = 0; sample < 25; sample++) {
            store.recordGuardRejection(GuardReason.LUX_TOO_LOW, State.IDLE, "lux=" + sample);
        }
        assertEquals("one entry for 25 identical samples", 1, lines().size());
        assertTrue(lines().get(0).contains("\"reason\":\"LUX_TOO_LOW\""));
        assertTrue(lines().get(0).contains("\"details\":\"lux=0\""));

        clock.advanceTo(START + 1000);
        store.recordGuardRejection(GuardReason.VARIANCE_TOO_HIGH, State.IDLE, "var=0.1");
        assertEquals("a new reason opens a new entry", 2, lines().size());
        store.recordGuardRejection(GuardReason.VARIANCE_TOO_HIGH, State.IDLE, "var=0.2");
        assertEquals("repeats of the new reason stay throttled", 2, lines().size());
        assertTrue(lines().get(1).contains("\"timestampUtc\":" + (START + 1000)));

        store.recordGuardRejection(GuardReason.VARIANCE_TOO_HIGH, State.SUSPENDED, null);
        store.recordGuardRejection(GuardReason.VARIANCE_TOO_HIGH, State.IDLE, null);
        assertEquals("each state change also opens a new entry", 4, lines().size());
    }

    @Test
    public void interruptionAndChunkRotation_carryTheirReasonAndDetailText() throws Exception {
        TriggerEventStore store = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START), new MutableBattery(48), 10, 7 * DAY);

        store.recordInterruption(Interruption.FOCUS_LOSS_TRANSIENT, "incoming call");
        store.recordChunkRotated("ses-7", 2);

        assertEquals(2, lines().size());
        assertTrue(lines().get(0).contains("\"eventType\":\"INTERRUPTION\""));
        assertTrue(lines().get(0).contains("\"reason\":\"FOCUS_LOSS_TRANSIENT\""));
        assertTrue(lines().get(0).contains("\"details\":\"incoming call\""));
        assertTrue(lines().get(0).contains("\"batteryPct\":48"));
        assertTrue(lines().get(1).contains("\"eventType\":\"CHUNK_ROTATED\""));
        assertTrue(lines().get(1).contains("\"details\":\"ses-7 part 2\""));
        assertTrue(lines().get(1).contains("\"fromState\":null"));
    }

    @Test
    public void batteryChanges_logOnlyOnChangeAndEveryEntryCarriesTheCurrentReading()
            throws Exception {
        MutableBattery battery = new MutableBattery(50);
        TriggerEventStore store = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START), battery, 10, 7 * DAY);

        store.recordBatteryChanged(50);
        store.recordBatteryChanged(50);
        assertEquals("an unchanged percentage is not a change", 1, lines().size());
        assertTrue(lines().get(0).contains("\"eventType\":\"BATTERY_CHANGED\""));
        assertTrue(lines().get(0).contains("\"batteryPct\":50"));

        store.recordBatteryChanged(49);
        assertEquals(2, lines().size());
        assertTrue(lines().get(1).contains("\"batteryPct\":49"));

        battery.set(33);
        store.recordTransition(State.IDLE, State.RECORDING, null);
        assertTrue("a transition captures the reading available at append time",
                lines().get(2).contains("\"batteryPct\":33"));

        battery.set(BatteryLevelSource.UNKNOWN);
        store.recordTransition(State.RECORDING, State.SUSPENDED, null);
        assertTrue("an unavailable reading is stored as null",
                lines().get(3).contains("\"batteryPct\":null"));
    }

    @Test
    public void entries_surviveAStoreRestartOverTheSameFilesDir() throws Exception {
        TriggerEventStore first = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START), () -> 80, 10, 7 * DAY);
        first.recordTransition(State.DISARMED, State.IDLE, "armed");

        TriggerEventStore restarted = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START + 10_000), () -> BatteryLevelSource.UNKNOWN,
                10, 7 * DAY);

        assertEquals(1, restarted.entries().size());
        EventEntry persisted = restarted.entries().get(0);
        assertEquals(EventType.STATE_TRANSITION, persisted.eventType());
        assertEquals(State.DISARMED, persisted.fromState());
        assertEquals(State.IDLE, persisted.toState());
        assertEquals("armed", persisted.details());
        assertEquals(Integer.valueOf(80), persisted.batteryPct());
    }

    @Test
    public void entryCap_keepsOnlyTheNewestEntriesInDeterministicOrder() throws Exception {
        MutableClock clock = new MutableClock(START);
        TriggerEventStore store = new TriggerEventStore(filesDir.getRoot(), clock, () -> 60,
                3, 7 * DAY);

        for (int i = 0; i < 5; i++) {
            clock.advanceTo(START + i);
            store.recordTransition(State.IDLE, State.RECORDING, "d" + i);
        }

        assertEquals(3, lines().size());
        assertEquals("d2", store.entries().get(0).details());
        assertEquals("d3", store.entries().get(1).details());
        assertEquals("d4", store.entries().get(2).details());
        assertTrue(lines().get(0).contains("\"details\":\"d2\""));
        assertTrue(lines().get(2).contains("\"details\":\"d4\""));
        File[] files = new File(filesDir.getRoot(), "logs").listFiles();
        assertEquals("only the committed log may remain", 1, files.length);
        assertEquals("trigger_events.jsonl", files[0].getName());
    }

    @Test
    public void ageWindow_prunesOlderEntriesAndKeepsAnEntryExactlyOnTheBoundary()
            throws Exception {
        MutableClock clock = new MutableClock(START);
        TriggerEventStore store = new TriggerEventStore(filesDir.getRoot(), clock, () -> 60,
                100, 2000);

        store.recordTransition(State.DISARMED, State.IDLE, "old");
        clock.advanceTo(START + 1000);
        store.recordTransition(State.IDLE, State.RECORDING, "boundary");
        clock.advanceTo(START + 3000);
        store.recordTransition(State.RECORDING, State.FINALIZED, "new");

        assertEquals(2, lines().size());
        assertEquals("boundary", store.entries().get(0).details());
        assertEquals("new", store.entries().get(1).details());
        assertFalse("an entry strictly older than the window is gone",
                lines().get(0).contains("\"details\":\"old\""));
    }

    /**
     * Verifies app-private log locality and manifest permissions. Note: v0.0.2 ticket 06 added
     * the normal {@code INTERNET} permission for local workstation HTTP upload (see
     * {@code .scratch/audio-lifelog-v002/build-summaries/06-internet-permission-decision.md});
     * this test still rejects external-storage and unapproved sensitive permissions.
     */
    @Test
    public void productionStore_writesOnlyInsideFilesDirAndDeclaresNoUnexpectedPermissions()
            throws Exception {
        TriggerEventStore store = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START), () -> 90, 10, 7 * DAY);
        store.recordTransition(State.DISARMED, State.IDLE, null);

        File[] atRoot = filesDir.getRoot().listFiles();
        assertEquals("a single app-private directory", 1, atRoot.length);
        assertEquals("logs", atRoot[0].getName());
        File[] insideLogs = atRoot[0].listFiles();
        assertEquals("a single log file", 1, insideLogs.length);
        assertEquals("trigger_events.jsonl", insideLogs[0].getName());
        assertEquals(new File(new File(filesDir.getRoot(), "logs"), "trigger_events.jsonl"),
                store.file());
        assertNotNull("production must expose a Context-based factory, not only test doubles",
                TriggerEventStore.class.getMethod("forApp", android.content.Context.class));

        Properties config = new Properties();
        try (java.io.InputStream in = getClass().getClassLoader().getResourceAsStream(
                "com/android/tools/test_config.properties")) {
            assertNotNull("AGP test config must be on the classpath", in);
            config.load(in);
        }
        String manifest = config.getProperty("android_merged_manifest");
        assertNotNull(manifest);
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder().parse(new File(manifest));
        NodeList permissions = document.getElementsByTagName("uses-permission");
        for (int i = 0; i < permissions.getLength(); i++) {
            String name = ((Element) permissions.item(i))
                    .getAttributeNS("http://schemas.android.com/apk/res/android", "name");
            assertFalse("logs stay app-private without external storage: " + name,
                    "android.permission.WRITE_EXTERNAL_STORAGE".equals(name)
                            || "android.permission.READ_EXTERNAL_STORAGE".equals(name));
            assertFalse("unexpected sensitive permission: " + name,
                    "android.permission.ACCESS_COARSE_LOCATION".equals(name));
        }
    }

    @Test
    public void throttleAndBatteryBaseline_surviveAStoreRestart() throws Exception {
        TriggerEventStore first = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START), () -> 70, 10, 7 * DAY);
        first.recordGuardRejection(GuardReason.LUX_TOO_LOW, State.IDLE, null);
        first.recordBatteryChanged(70);
        assertEquals(2, lines().size());

        TriggerEventStore restarted = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START + 1), () -> 70, 10, 7 * DAY);
        restarted.recordGuardRejection(GuardReason.LUX_TOO_LOW, State.IDLE, null);
        restarted.recordBatteryChanged(70);
        assertEquals("a restart must not re-open an unchanged condition", 2, lines().size());

        restarted.recordGuardRejection(GuardReason.VARIANCE_TOO_HIGH, State.IDLE, null);
        assertEquals("a genuine reason change still appends", 3, lines().size());
    }

    @Test
    public void reads_applyTheAgeBoundEvenWhenNoEventIsAppended() throws Exception {
        TriggerEventStore writer = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START), () -> 50, 10, 1000);
        writer.recordTransition(State.IDLE, State.RECORDING, "stale");

        TriggerEventStore reader = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START + 5000), () -> 50, 10, 1000);

        assertEquals(0, reader.entries().size());
        assertEquals("the stale entry is removed from disk by the read", 0, lines().size());
    }

    @Test
    public void anUnreadableLineDoesNotBlockLaterAppends() throws Exception {
        TriggerEventStore store = new TriggerEventStore(filesDir.getRoot(),
                new MutableClock(START), () -> 50, 10, 7 * DAY);
        Files.write(eventFile().toPath(), ("{\"timestampUtc\":1764000000000,"
                + "\"eventType\":\"FUTURE_TYPE\",\"fromState\":null,\"toState\":null,"
                + "\"reason\":null,\"batteryPct\":null,\"details\":null}\n")
                .getBytes(StandardCharsets.UTF_8));

        store.recordTransition(State.IDLE, State.RECORDING, "after");

        assertEquals(1, lines().size());
        assertTrue(lines().get(0).contains("\"details\":\"after\""));
    }

    static final class MutableClock implements EventClock {
        private long now;
        private long lastRead;

        MutableClock(long now) {
            this.now = now;
        }

        @Override
        public long nowUtcMillis() {
            lastRead = now;
            return now;
        }

        void advanceTo(long value) {
            now = value;
        }

        long lastRead() {
            return lastRead;
        }
    }

    static final class MutableBattery implements BatteryLevelSource {
        private int percent;

        MutableBattery(int percent) {
            this.percent = percent;
        }

        @Override
        public int percent() {
            return percent;
        }

        void set(int value) {
            percent = value;
        }
    }
}
