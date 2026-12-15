package com.audio.lifelog.service;

import com.audio.lifelog.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorManager;

import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.testing.PartFileName;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowSensor;
import org.robolectric.shadows.ShadowSensorManager;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * JVM FRAMEWORK OBSERVATION — NOT on-device evidence.
 *
 * <p>Acceptance evidence for AUD-001-04 obtained through Robolectric shadows of public Android
 * interfaces: the tile's click intent, the service's public state dump, ShadowSensorManager's
 * registered listeners, and ShadowNotificationManager's posted text. Robolectric does not render
 * the Quick Settings panel, deliver hardware samples or show the notification drawer; see README
 * "Evidence status" for the checks that still require a device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class QuickSettingsLifecycleTest {
    private static final int NOTIFICATION_ID = 1;

    private Application app;
    private SensorManager sensorManager;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS);
        sensorManager = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        ShadowSensorManager shadow = shadowOf(sensorManager);
        shadow.addSensor(ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER));
        shadow.addSensor(ShadowSensor.newInstance(Sensor.TYPE_GRAVITY));
        shadow.addSensor(ShadowSensor.newInstance(Sensor.TYPE_PROXIMITY));
    }

    private LifelogForegroundService startWith(String action) {
        Intent intent = new Intent(app, LifelogForegroundService.class).setAction(action);
        return Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(intent).create().startCommand(0, 0).get();
    }

    private Intent commandIntent(String action) {
        return new Intent(app, LifelogForegroundService.class).setAction(action);
    }

    private static CharSequence textOf(Notification notification) {
        return notification.extras.getCharSequence(Notification.EXTRA_TEXT);
    }

    private Notification postedNotification() {
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        return shadowOf(manager).getNotification(NOTIFICATION_ID);
    }

    /** Drives the public domain-event seam; outcomes are read at the service's output seams. */
    private void dispatch(LifelogForegroundService service,
            com.audio.lifelog.debounce.DomainEvent event) {
        service.dispatch(event);
    }

    private void reachRecording(LifelogForegroundService service) {
        dispatch(service, TimerTick.at(10));
        dispatch(service, OrientationEvent.FACE_DOWN);
        dispatch(service, ProximityEvent.COVERED);
        dispatch(service, MotionVariance.sample(0.01, 3));
        assertEquals(State.RECORDING, service.state());
    }

    @Test
    public void tileClick_sendsToggleToService_andNeverOpensTheApp() {
        LifelogTileService tile = Robolectric.buildService(LifelogTileService.class).create().get();

        tile.onClick();

        Intent started = shadowOf(app).getNextStartedService();
        assertNotNull("a tile tap must start the lifecycle service", started);
        assertEquals(LifelogForegroundService.ACTION_TOGGLE, started.getAction());
        assertEquals(LifelogForegroundService.class.getName(), started.getComponent().getClassName());
        assertNull("tapping the tile must not launch an Activity",
                shadowOf(app).getNextStartedActivity());
    }

    @Test
    public void stateDump_beforeAndAfterTileToggle_goesArmedThenDisarmed() {
        LifelogForegroundService service = startWith(LifelogForegroundService.ACTION_ARM);

        // "Before": the tile is armed and listening.
        assertEquals("service state dump before the tap: armed", State.IDLE, service.state());

        // The tap the tile issues.
        service.onStartCommand(commandIntent(LifelogForegroundService.ACTION_TOGGLE), 0, 1);

        // "After": the same service, same instance, now dormant.
        assertEquals("service state dump after the tap: disarmed",
                State.DISARMED, service.state());
        assertTrue(shadowOf(service).isStoppedBySelf());
    }

    @Test
    public void stateDump_whileDisarmed_registersNoSensorListener() {
        LifelogForegroundService service =
                Robolectric.buildService(LifelogForegroundService.class).create().get();

        assertEquals(State.DISARMED, service.state());
        assertFalse(service.isSensorListenerRegistered());
        assertTrue("ShadowSensorManager must show no registered listener while DISARMED",
                shadowOf(sensorManager).getListeners().isEmpty());
    }

    @Test
    public void arming_registersListeners_andDisarmingUnregistersThem() {
        LifelogForegroundService service = startWith(LifelogForegroundService.ACTION_ARM);

        assertTrue("sensors must be active while armed", service.isSensorListenerRegistered());
        // One listener object is registered against the three posture sensors; ShadowSensorManager
        // reports distinct listeners, so the guarantee is "non-empty", not a sensor count.
        assertFalse("at least one sensor listener must be registered while armed",
                shadowOf(sensorManager).getListeners().isEmpty());

        service.onStartCommand(commandIntent(LifelogForegroundService.ACTION_DISARM), 0, 1);

        assertFalse(service.isSensorListenerRegistered());
        assertTrue("no listener may remain after disarm",
                shadowOf(sensorManager).getListeners().isEmpty());
    }

    @Test
    public void notificationText_distinguishesArmedFromRecording() {
        LifelogForegroundService service = startWith(LifelogForegroundService.ACTION_ARM);
        Notification armed = shadowOf(service).getLastForegroundNotification();
        assertNotNull(armed);
        assertEquals(app.getString(R.string.notification_armed), textOf(armed).toString());
        assertNotNull("the armed notification must also reach NotificationManager",
                postedNotification());

        reachRecording(service);

        Notification recording = postedNotification();
        assertNotNull(recording);
        assertEquals(app.getString(R.string.notification_recording),
                textOf(recording).toString());
        assertNotEquals("text must change when recording starts",
                textOf(armed).toString(), textOf(recording).toString());
    }

    @Test
    public void disarmWhileRecording_publishesSessionMetadataAndStopsListening() throws IOException {
        LifelogForegroundService service = startWith(LifelogForegroundService.ACTION_ARM);
        reachRecording(service);
        assertEquals("nothing is committed while recording", 0, files(".json").size());

        service.onStartCommand(commandIntent(LifelogForegroundService.ACTION_DISARM), 0, 2);

        assertEquals(State.DISARMED, service.state());
        assertEquals("one committed JSON after disarm", 1, files(".json").size());
        String content = new String(Files.readAllBytes(files(".json").get(0).toPath()),
                StandardCharsets.UTF_8);
        String session = PartFileName.sessionIdOf(files(".opus").get(0));
        assertFalse("the committed session id must not be empty", session.isEmpty());
        assertTrue("the JSON carries the session id from the part filename",
                content.contains("\"sessionId\": \"" + session + "\""));
        assertTrue("the interrupted session is finalized without a pause",
                content.contains("\"pauseCount\": 0"));
        assertFalse(service.isSensorListenerRegistered());
        assertTrue(shadowOf(sensorManager).getListeners().isEmpty());
        assertEquals("notification must not keep recording text after disarm",
                app.getString(R.string.notification_disarmed),
                textOf(postedNotification()).toString());
    }

    private List<File> files(String suffix) {
        File directory = new File(app.getFilesDir(), RecordingStore.DIRECTORY_NAME);
        List<File> matches = new ArrayList<>();
        File[] listed = directory.listFiles();
        if (listed != null) {
            for (File file : listed) {
                if (file.isFile() && file.getName().endsWith(suffix)) {
                    matches.add(file);
                }
            }
        }
        return matches;
    }
}
