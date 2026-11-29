package com.audio.lifelog.integration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.telephony.TelephonyManager;

import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.audiocapture.FakeContextTagSource;
import com.audio.lifelog.audiocapture.RecorderConfigurationPolicy;
import com.audio.lifelog.audiocapture.RecordingClock;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.call.AndroidCallStateListener;
import com.audio.lifelog.call.CallState;
import com.audio.lifelog.call.CallStateManager;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.AudioFocusEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.Interruption;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.focus.AudioFocusManager;
import com.audio.lifelog.focus.FocusOutcome;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.testing.PartFileName;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JVM CALL EVIDENCE — NOT device evidence. The production call manager, the real runtime,
 * coordinator and event store are driven by two injected clocks and public call states. The fake
 * recorder writes filler bytes, not encoded audio; no real TelephonyManager callback, telephony
 * stack, SIM, phone call, device or emulator is involved. Every assertion reads an output adapter:
 * recorder commands, real part/JSON files, the returned outcome, or the store's public entries.
 */
public class CallInterruptionLifecycleTest {
    private static final long BASE_MILLIS = 1_700_000_000_000L;
    private static final long BASE_SECONDS = BASE_MILLIS / 1000L;
    private static final long WEEK_MILLIS = 7L * 24 * 60 * 60 * 1000;

    @Rule
    public TemporaryFolder files = new TemporaryFolder();

    private StepClock clock;
    private final AtomicLong domainSeconds = new AtomicLong(BASE_SECONDS);
    private LoggedRecorderBackend backend;
    private RecordingStore store;
    private TriggerEventStore events;
    private LifelogRuntime runtime;
    private CallStateManager call;
    private AudioFocusManager focus;

    @Before
    public void setUp() {
        clock = new StepClock(BASE_MILLIS, java.time.ZoneOffset.UTC);
        backend = new LoggedRecorderBackend(clock);
        events = new TriggerEventStore(files.getRoot(), clock::nowEpochMillis, () -> 50,
                TriggerEventStore.DEFAULT_MAX_ENTRIES, WEEK_MILLIS);
        store = new RecordingStore(files.getRoot());
        RecordingClock recordingClock = clock;
        runtime = new LifelogRuntime(Settings.defaults(), new DebounceStateMachine(),
                new ScriptedSensorSource(),
                new AudioCaptureCoordinator(store, backend,
                        RecorderConfigurationPolicy.configure(new FixedEncoderCapability(true)),
                        recordingClock, DeskTriggerMode.FACE_DOWN_ONLY,
                        FakeContextTagSource.unavailable(), Settings.defaults().chunkDuration(),
                        events::recordChunkRotated),
                new HapticCuePlayer(new CapturingVibrator()), state -> { });
        call = new CallStateManager(clock::nowEpochMillis, domainSeconds::get,
                events::recordInterruption, runtime::dispatchFocus);
        focus = new AudioFocusManager(clock::nowEpochMillis, domainSeconds::get,
                events::recordInterruption, runtime::dispatchFocus);
        runtime.dispatch(ArmEvent.ARM);
        runtime.dispatch(TimerTick.at(BASE_SECONDS));
    }

    private void startRecording() {
        runtime.dispatch(OrientationEvent.FACE_DOWN);
        runtime.dispatch(ProximityEvent.COVERED);
        runtime.dispatch(MotionVariance.sample(0.01, 3));
        assertEquals(Arrays.asList("start"), backend.commands());
        assertEquals(State.RECORDING, runtime.state());
    }

    private void advanceSeconds(long seconds) {
        clock.setEpochMillis(clock.nowEpochMillis() + seconds * 1000L);
        domainSeconds.set(domainSeconds.get() + seconds);
    }

    private List<EventEntry> entriesOf(Interruption kind) {
        List<EventEntry> matches = new ArrayList<>();
        for (EventEntry entry : events.entries()) {
            if (entry.eventType() == EventType.INTERRUPTION && kind.name().equals(entry.reason())) {
                matches.add(entry);
            }
        }
        return matches;
    }

    @Test
    public void callStart_pausesThroughTheSharedPathAndRecordsStartWithOutcome() {
        startRecording();
        long startMillis = clock.nowEpochMillis();

        FocusOutcome outcome = call.handle(CallState.OFFHOOK);

        assertEquals(FocusOutcome.PAUSED, outcome);
        assertEquals(State.SUSPENDED, runtime.state());
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertEquals("a pause must not open another part", 1, backend.startedFiles().size());
        List<EventEntry> recorded = entriesOf(Interruption.CALL_STARTED);
        assertEquals(1, recorded.size());
        assertEquals("the injected UTC clock stamps the call start", startMillis,
                recorded.get(0).timestampUtc());
        assertTrue(recorded.get(0).details().contains("OFFHOOK"));
        assertTrue("the outcome is written with the call start",
                recorded.get(0).details().contains("PAUSED"));
        assertEquals("PAUSE reaches the recorder at the injected call time",
                Long.valueOf(startMillis), backend.commandTimes().get(1));
    }

    @Test
    public void ringingThenOffhook_doesNotPauseTwiceOrLogASecondCallStart() {
        startRecording();

        assertEquals(FocusOutcome.PAUSED, call.handle(CallState.RINGING));
        FocusOutcome duplicate = call.handle(CallState.OFFHOOK);

        assertEquals(FocusOutcome.NONE, duplicate);
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertEquals(1, entriesOf(Interruption.CALL_STARTED).size());
        assertEquals(0, entriesOf(Interruption.CALL_ENDED).size());
    }

    @Test
    public void shortCall_resumesTheSameSessionAndPartWithoutASecondStart() {
        startRecording();
        File pausedPart = backend.startedFiles().get(0);
        String sessionId = PartFileName.sessionIdOf(pausedPart);
        long endMillis = clock.nowEpochMillis() + 10_000L;

        call.handle(CallState.OFFHOOK);
        advanceSeconds(10);
        FocusOutcome outcome = call.handle(CallState.IDLE);

        assertEquals(FocusOutcome.RESUMED, outcome);
        assertEquals(State.RECORDING, runtime.state());
        assertEquals(Arrays.asList("start", "pause", "resume"), backend.commands());
        assertEquals("resume stays in the same part", 1, backend.startedFiles().size());
        assertEquals(sessionId, PartFileName.sessionIdOf(backend.startedFiles().get(0)));
        assertEquals(0, countJsonFiles());
        List<EventEntry> recorded = entriesOf(Interruption.CALL_ENDED);
        assertEquals(1, recorded.size());
        assertEquals(endMillis, recorded.get(0).timestampUtc());
        assertTrue(recorded.get(0).details().contains("IDLE"));
        assertTrue(recorded.get(0).details().contains("RESUMED"));
    }

    @Test
    public void callEndAfterTheWindow_finalizesOnceAndNeverResumes() {
        startRecording();

        call.handle(CallState.OFFHOOK);
        advanceSeconds(31);
        FocusOutcome outcome = call.handle(CallState.IDLE);

        assertEquals(FocusOutcome.FINALIZED, outcome);
        assertEquals(State.IDLE, runtime.state());
        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(1, countJsonFiles());
        assertTrue("the one part is committed",
                store.metadataFileFor(backend.startedFiles().get(0)).isFile());

        FocusOutcome repeated = call.handle(CallState.IDLE);
        assertEquals(FocusOutcome.NONE, repeated);
        assertEquals("a repeated call end cannot finalize twice",
                Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(1, countJsonFiles());
    }

    @Test
    public void longCallFinalizesOnAnOrdinaryTick_beforeAnyCallEndArrives() {
        startRecording();

        call.handle(CallState.OFFHOOK);
        advanceSeconds(30);
        runtime.dispatch(TimerTick.at(domainSeconds.get()));

        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(State.IDLE, runtime.state());
        assertEquals(1, countJsonFiles());

        FocusOutcome lateEnd = call.handle(CallState.IDLE);
        assertEquals(FocusOutcome.NONE, lateEnd);
        assertEquals("the finalized session is not stopped a second time",
                Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(1, countJsonFiles());
    }

    @Test
    public void interleavedFocusAndCallEvents_produceOnePauseResumeAndFinalization() {
        startRecording();

        assertEquals(FocusOutcome.PAUSED, focus.handle(AudioFocusEvent.LOSS_TRANSIENT));
        assertEquals("a call start cannot pause a session focus already paused",
                FocusOutcome.NONE, call.handle(CallState.OFFHOOK));
        assertEquals(Arrays.asList("start", "pause"), backend.commands());

        advanceSeconds(10);
        assertEquals(FocusOutcome.RESUMED, call.handle(CallState.IDLE));
        assertEquals("a focus gain cannot start a second session",
                FocusOutcome.NONE, focus.handle(AudioFocusEvent.GAIN));
        assertEquals(Arrays.asList("start", "pause", "resume"), backend.commands());

        assertEquals(FocusOutcome.PAUSED, focus.handle(AudioFocusEvent.LOSS_TRANSIENT));
        assertEquals(FocusOutcome.NONE, call.handle(CallState.RINGING));
        advanceSeconds(31);
        assertEquals(FocusOutcome.FINALIZED, call.handle(CallState.IDLE));
        assertEquals("a focus gain cannot resume or finalize again",
                FocusOutcome.NONE, focus.handle(AudioFocusEvent.GAIN));

        assertEquals(Arrays.asList("start", "pause", "resume", "pause", "stop"),
                backend.commands());
        assertEquals(1, backend.startedFiles().size());
        assertEquals(1, countJsonFiles());
    }

    @Test
    public void callSecondsComeFromTheTickBaseNotTheWallClock() throws Exception {
        startRecording();
        call.handle(CallState.OFFHOOK);
        // The UTC stamp advances only one second while the injected domain clock advances past
        // the whole debounce window. A wall-clock-derived tick would see 1 s and resume; the
        // elapsed-realtime domain tick must see 31 s and finalize.
        long eventMillis = BASE_MILLIS + 1_000L;
        clock.setEpochMillis(eventMillis);
        domainSeconds.set(BASE_SECONDS + 31);

        FocusOutcome outcome = call.handle(CallState.IDLE);

        assertEquals("a late end must finalize, not resume, when only domain time advanced",
                FocusOutcome.FINALIZED, outcome);
        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(1, countJsonFiles());
        String metadata = new String(Files.readAllBytes(
                store.metadataFileFor(backend.startedFiles().get(0)).toPath()),
                StandardCharsets.UTF_8);
        assertTrue("wall-clock seconds must never become debounce ticks: " + metadata,
                metadata.contains("\"duration\": 0"));
        assertEquals("the call end record still uses the injected UTC stamp", eventMillis,
                entriesOf(Interruption.CALL_ENDED).get(0).timestampUtc());
    }

    @Test
    public void callStateWhileIdle_isRecordedButStartsNoCapture() {
        FocusOutcome outcome = call.handle(CallState.OFFHOOK);

        assertEquals(FocusOutcome.NONE, outcome);
        assertEquals(State.IDLE, runtime.state());
        assertTrue("no recorder command without a trigger", backend.commands().isEmpty());
        assertEquals(1, entriesOf(Interruption.CALL_STARTED).size());
    }

    @Test
    public void telephonyConstants_mapToThePublicCallStates() {
        assertEquals(CallState.IDLE, AndroidCallStateListener.map(TelephonyManager.CALL_STATE_IDLE));
        assertEquals(CallState.RINGING,
                AndroidCallStateListener.map(TelephonyManager.CALL_STATE_RINGING));
        assertEquals(CallState.OFFHOOK,
                AndroidCallStateListener.map(TelephonyManager.CALL_STATE_OFFHOOK));
        assertNull("an unknown platform state is inert",
                AndroidCallStateListener.map(Integer.MIN_VALUE));
    }

    private int countJsonFiles() {
        int count = 0;
        for (File file : store.directory().listFiles()) {
            if (file.getName().endsWith(".json")) {
                count++;
            }
        }
        return count;
    }
}
