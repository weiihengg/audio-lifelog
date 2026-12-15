package com.audio.lifelog.integration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.media.AudioManager;

import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.audiocapture.FakeContextTagSource;
import com.audio.lifelog.audiocapture.RecorderConfigurationPolicy;
import com.audio.lifelog.audiocapture.RecordingClock;
import com.audio.lifelog.audiocapture.RecordingStore;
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
import com.audio.lifelog.focus.AndroidAudioFocusListener;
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
 * JVM FOCUS EVIDENCE — NOT device evidence. The production focus manager and the real runtime,
 * coordinator and event store are driven by an injected clock and public focus events. The fake
 * recorder writes filler bytes, not encoded audio; no real AudioManager callback, audio focus
 * negotiation, telephony call, phone or emulator is involved. Every assertion reads an output
 * adapter: the recorder command order, real part/JSON files, the returned focus outcome, or the
 * store's public {@code entries()} seam.
 */
public class AudioFocusLifecycleTest {
    private static final long BASE_MILLIS = 1_700_000_000_000L;
    private static final long BASE_SECONDS = BASE_MILLIS / 1000L;
    private static final long WEEK_MILLIS = 7L * 24 * 60 * 60 * 1000;

    @Rule
    public TemporaryFolder files = new TemporaryFolder();

    private StepClock clock;
    private LoggedRecorderBackend backend;
    private RecordingStore store;
    private TriggerEventStore events;
    private LifelogRuntime runtime;
    private AudioFocusManager focus;
    private final List<State> observedStates = new ArrayList<>();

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
                new HapticCuePlayer(new CapturingVibrator()), observedStates::add);
        focus = new AudioFocusManager(clock::nowEpochMillis, this::domainSeconds,
                events::recordInterruption, runtime::dispatchFocus);
        runtime.dispatch(ArmEvent.ARM);
        // The debounce machine's seconds and the injected clock must agree before a session.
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
    }

    /** The test's domain tick base, deliberately distinct from the event-store timestamp. */
    private long domainSeconds() {
        return clock.nowEpochMillis() / 1000L;
    }

    private static List<EventEntry> interruptions(TriggerEventStore store) {
        List<EventEntry> matches = new ArrayList<>();
        for (EventEntry entry : store.entries()) {
            if (entry.eventType() == EventType.INTERRUPTION) {
                matches.add(entry);
            }
        }
        return matches;
    }

    @Test
    public void transientLoss_pausesTheSessionAndAppendsOneTimestampedInterruption() {
        startRecording();
        long lossMillis = clock.nowEpochMillis();

        FocusOutcome outcome = focus.handle(AudioFocusEvent.LOSS_TRANSIENT);

        assertEquals(FocusOutcome.PAUSED, outcome);
        assertEquals(State.SUSPENDED, runtime.state());
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertEquals("a pause must not open another part", 1, backend.startedFiles().size());
        assertEquals(1, interruptions(events).size());
        EventEntry entry = interruptions(events).get(0);
        assertEquals("the injected clock stamps the interruption", lossMillis,
                entry.timestampUtc());
        assertEquals(Interruption.FOCUS_LOSS_TRANSIENT.name(), entry.reason());
        assertTrue(entry.details().contains("LOSS_TRANSIENT"));
        assertTrue("the recorded outcome names the pause", entry.details().contains("PAUSED"));
        assertEquals("PAUSE reaches the recorder at the injected focus-event time",
                Long.valueOf(lossMillis), backend.commandTimes().get(1));
    }

    @Test
    public void focusGainInsideTheWindow_resumesSameSessionAndPartWithoutAnotherStart() {
        startRecording();
        File pausedPart = backend.startedFiles().get(0);
        String sessionId = PartFileName.sessionIdOf(pausedPart);
        focus.handle(AudioFocusEvent.LOSS_TRANSIENT);
        advanceSeconds(10);

        FocusOutcome outcome = focus.handle(AudioFocusEvent.GAIN);

        assertEquals(FocusOutcome.RESUMED, outcome);
        assertEquals(State.RECORDING, runtime.state());
        assertEquals(Arrays.asList("start", "pause", "resume"), backend.commands());
        assertEquals("resume must not open a part or restart the session", 1,
                backend.startedFiles().size());
        assertEquals(sessionId, PartFileName.sessionIdOf(backend.startedFiles().get(0)));
        assertEquals(0, countJsonFiles());
        assertEquals("gain is also recorded, with its outcome", 2,
                interruptions(events).size());
    }

    @Test
    public void focusGainAfterTheWindow_finalizesOnceAndNeverResumes() {
        startRecording();
        focus.handle(AudioFocusEvent.LOSS_TRANSIENT);
        advanceSeconds(31);

        FocusOutcome outcome = focus.handle(AudioFocusEvent.GAIN);

        assertEquals(FocusOutcome.FINALIZED, outcome);
        assertEquals(State.IDLE, runtime.state());
        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(1, countJsonFiles());
        assertEquals(1, backend.startedFiles().size());
        assertTrue("the committed metadata describes the one paused part",
                store.metadataFileFor(backend.startedFiles().get(0)).isFile());

        focus.handle(AudioFocusEvent.GAIN);
        assertEquals("a late gain cannot start or resume a finalized session",
                Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(1, countJsonFiles());
    }

    @Test
    public void repeatedTransientLoss_doesNotPauseTwice() {
        startRecording();
        assertEquals(FocusOutcome.PAUSED, focus.handle(AudioFocusEvent.LOSS_TRANSIENT));

        FocusOutcome second = focus.handle(AudioFocusEvent.LOSS_TRANSIENT);

        assertEquals(FocusOutcome.NONE, second);
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertEquals("both focus events are recorded; only the first pauses", 2,
                interruptions(events).size());
        assertTrue(interruptions(events).get(1).details().contains("NONE"));
    }

    @Test
    public void permanentLoss_pausesThroughTheSameDomainPath() {
        startRecording();

        FocusOutcome outcome = focus.handle(AudioFocusEvent.LOSS);

        assertEquals(FocusOutcome.PAUSED, outcome);
        assertEquals(State.SUSPENDED, runtime.state());
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertEquals(1, backend.startedFiles().size());
        assertEquals(Interruption.FOCUS_LOSS.name(), interruptions(events).get(0).reason());
    }

    @Test
    public void focusGainDoesNotResumeASessionSuspendedByAPostureLift() {
        startRecording();
        runtime.dispatch(OrientationEvent.LIFTED);
        assertEquals(Arrays.asList("start", "pause"), backend.commands());

        FocusOutcome outcome = focus.handle(AudioFocusEvent.GAIN);

        assertEquals(FocusOutcome.NONE, outcome);
        assertEquals(State.SUSPENDED, runtime.state());
        assertEquals(Arrays.asList("start", "pause"), backend.commands());
        assertFalse("a lift suspension is not an audio-focus pause",
                interruptions(events).isEmpty());
    }

    @Test
    public void debounceExpiryWithoutAnyGain_finalizesOnceAndStaysFinalized() {
        startRecording();
        focus.handle(AudioFocusEvent.LOSS_TRANSIENT);
        advanceSeconds(30);

        // The ordinary tick cadence, with no GAIN at all, closes the window.
        runtime.dispatch(TimerTick.at(domainSeconds()));

        assertEquals(Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(State.IDLE, runtime.state());
        assertEquals(1, countJsonFiles());
        focus.handle(AudioFocusEvent.GAIN);
        assertEquals("a later gain cannot reopen the finalized session",
                Arrays.asList("start", "pause", "stop"), backend.commands());
        assertEquals(1, countJsonFiles());
    }

    @Test
    public void domainSecondsComeFromTheTickBaseNotTheWallClock() throws Exception {
        startRecording();
        AtomicLong domainSeconds = new AtomicLong(BASE_SECONDS);
        AudioFocusManager productionLike = new AudioFocusManager(clock::nowEpochMillis,
                domainSeconds::get, events::recordInterruption, runtime::dispatchFocus);

        productionLike.handle(AudioFocusEvent.LOSS_TRANSIENT);
        domainSeconds.set(BASE_SECONDS + 31);
        productionLike.handle(AudioFocusEvent.GAIN);

        String metadata = new String(Files.readAllBytes(
                store.metadataFileFor(backend.startedFiles().get(0)).toPath()),
                StandardCharsets.UTF_8);
        assertTrue("no captured seconds elapsed before the pause; wall-clock seconds must not "
                + "be injected as debounce ticks: " + metadata,
                metadata.contains("\"duration\": 0"));
        assertEquals(1, countJsonFiles());
    }

    @Test
    public void androidFocusConstants_mapToThePublicDomainEvents() {
        assertEquals(AudioFocusEvent.GAIN,
                AndroidAudioFocusListener.map(AudioManager.AUDIOFOCUS_GAIN));
        assertEquals(AudioFocusEvent.GAIN,
                AndroidAudioFocusListener.map(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT));
        assertEquals(AudioFocusEvent.LOSS_TRANSIENT,
                AndroidAudioFocusListener.map(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT));
        assertEquals(AudioFocusEvent.LOSS_TRANSIENT,
                AndroidAudioFocusListener.map(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK));
        assertEquals(AudioFocusEvent.LOSS,
                AndroidAudioFocusListener.map(AudioManager.AUDIOFOCUS_LOSS));
        assertNull(AndroidAudioFocusListener.map(Integer.MIN_VALUE));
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
