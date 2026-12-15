package com.audio.lifelog.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.content.Intent;

import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.settings.DebounceWindow;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.settings.SettingsRepository;
import com.audio.lifelog.testing.FileCreatingMediaRecorder;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * ROBOLECTRIC FRAMEWORK WIRING EVIDENCE — JVM only, NOT device evidence. The saved preference is
 * observed through the service's public event input and the recorder command log / metadata files.
 * Robolectric's MediaRecorder double logs commands and creates an empty file; it encodes no audio.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class SettingsDebounceWiringTest {
    private SettingsRepository repository;

    @Before
    public void setUp() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS);
        repository = new SharedPreferencesSettingsRepository(RuntimeEnvironment.getApplication());
        repository.save(Settings.defaults().toBuilder().liftGraceSeconds(0L).build());
        FileCreatingMediaRecorder.resetCommands();
    }

    @Test
    public void storedFifteenSecondWindow_finalizesAtFifteenSecondsInTheNextSession() {
        repository.save(Settings.defaults().toBuilder()
                .liftGraceSeconds(0L)
                .debounceWindow(DebounceWindow.SECONDS_15).build());
        LifelogForegroundService service = startArmed();

        startSession(service, 10);
        suspend(service);
        service.dispatch(TimerTick.at(24));
        assertFalse("14 s is inside a 15 s window", stopped());
        service.dispatch(TimerTick.at(25));
        assertTrue("15 s must finalize", stopped());
        assertEquals(State.IDLE, service.state());
        assertEquals(1, metadataFiles().length);
    }

    @Test
    public void storedSixtySecondWindow_ignoresThirtySecondsAndFinalizesAtSixty() {
        repository.save(Settings.defaults().toBuilder()
                .liftGraceSeconds(0L)
                .debounceWindow(DebounceWindow.SECONDS_60).build());
        LifelogForegroundService service = startArmed();

        startSession(service, 10);
        suspend(service);
        service.dispatch(TimerTick.at(40));
        assertFalse("30 s is inside a 60 s window", stopped());
        service.dispatch(TimerTick.at(69));
        assertFalse("59 s is inside a 60 s window", stopped());
        service.dispatch(TimerTick.at(70));
        assertTrue("60 s must finalize", stopped());
    }

    @Test
    public void noStoredPreference_keepsTheThirtySecondBoundary() {
        LifelogForegroundService service = startArmed();

        startSession(service, 10);
        suspend(service);
        service.dispatch(TimerTick.at(39));
        assertFalse("29 s is inside the default window", stopped());
        service.dispatch(TimerTick.at(40));
        assertTrue("30 s must finalize by default", stopped());
    }

    @Test
    public void choosingAnotherWindowBetweenSessions_changesOnlyTheNextSessionBoundary() {
        LifelogForegroundService service = startArmed();
        startSession(service, 0);
        suspend(service);
        service.dispatch(TimerTick.at(29));
        assertFalse(stopped());
        service.dispatch(TimerTick.at(30));
        assertTrue("the first session uses 30 s", stopped());

        service.onStartCommand(intent(LifelogForegroundService.ACTION_DISARM), 0, 2);
        repository.save(Settings.defaults().toBuilder()
                .liftGraceSeconds(0L)
                .debounceWindow(DebounceWindow.SECONDS_15).build());
        FileCreatingMediaRecorder.resetCommands();
        service.onStartCommand(intent(LifelogForegroundService.ACTION_ARM), 0, 3);
        assertEquals(State.IDLE, service.state());

        startSession(service, 100);
        suspend(service);
        service.dispatch(TimerTick.at(114));
        assertFalse("the next session uses 15 s", stopped());
        service.dispatch(TimerTick.at(115));
        assertTrue("the next session finalizes at 15 s", stopped());
    }

    // --- helpers -----------------------------------------------------------------------------

    private Intent intent(String action) {
        return new Intent(RuntimeEnvironment.getApplication(), LifelogForegroundService.class)
                .setAction(action);
    }

    private LifelogForegroundService startArmed() {
        return Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(intent(LifelogForegroundService.ACTION_ARM))
                .create().startCommand(0, 0).get();
    }

    private static void startSession(LifelogForegroundService service, long second) {
        service.dispatch(TimerTick.at(second));
        service.dispatch(OrientationEvent.FACE_DOWN);
        service.dispatch(ProximityEvent.COVERED);
        service.dispatch(MotionVariance.sample(0.01, 3));
        assertEquals(State.RECORDING, service.state());
        assertEquals("session start", 1, count("start"));
    }

    private static void suspend(LifelogForegroundService service) {
        service.dispatch(OrientationEvent.LIFTED);
        assertEquals(State.SUSPENDED, service.state());
        assertEquals("one pause on lift", 1, count("pause"));
    }

    private static boolean stopped() {
        return count("stop") == 1;
    }

    private static int count(String command) {
        int n = 0;
        for (String logged : FileCreatingMediaRecorder.COMMANDS) {
            if (command.equals(logged)) {
                n++;
            }
        }
        return n;
    }

    private static java.io.File[] metadataFiles() {
        java.io.File directory = new java.io.File(
                RuntimeEnvironment.getApplication().getFilesDir(), "lifelog_recordings");
        java.io.File[] found = directory.listFiles((dir, name) -> name.endsWith(".json"));
        return found == null ? new java.io.File[0] : found;
    }
}
