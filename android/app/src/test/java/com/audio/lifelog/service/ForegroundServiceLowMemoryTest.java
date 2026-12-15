package com.audio.lifelog.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorManager;

import com.audio.lifelog.debounce.State;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowSensor;
import org.robolectric.shadows.ShadowSensorManager;

/**
 * Verifies the survival CONTRACT that lets the OS restart a low-memory-killed foreground service:
 * sticky restart, an ongoing low-importance notice, idempotent re-arm on a null restart intent,
 * and clean sensor release on teardown/disarm.
 *
 * <p>This is Robolectric framework observation on the JVM, NOT a real low-memory kill. A shadow
 * cannot evict a process or prove the OS honoured the sticky flag. The device-only proof is
 * recorded in the build summary with the exact {@code adb shell am send-trim-memory ...} and
 * {@code dumpsys activity processes} steps still to run.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class ForegroundServiceLowMemoryTest {

    private Application app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS);
        // Robolectric's default SensorManager has no sensors; add the three posture sensors so
        // the production registration path has something to listen to.
        ShadowSensorManager sensors = shadowOf(
                (SensorManager) app.getSystemService(Context.SENSOR_SERVICE));
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER));
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_GRAVITY));
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_PROXIMITY));
    }

    @Test
    public void armedService_returnsStartStickySoTheOsCanRestartItAfterAKill() {
        LifelogForegroundService service =
                Robolectric.buildService(LifelogForegroundService.class).create().get();

        int result = service.onStartCommand(
                new Intent(LifelogForegroundService.ACTION_ARM), 0, 0);

        assertEquals("only START_STICKY makes a killed FGS a restart candidate",
                Service.START_STICKY, result);
        assertNotNull(shadowOf(service).getLastForegroundNotification());
        int flags = shadowOf(service).getLastForegroundNotification().flags;
        assertEquals("the notice must be ongoing so the OS keeps the service alive",
                android.app.Notification.FLAG_ONGOING_EVENT,
                flags & android.app.Notification.FLAG_ONGOING_EVENT);
    }

    @Test
    public void stickyRestartWithNullIntent_reArmsWithoutStoppingOrDoublingTheForegroundState() {
        LifelogForegroundService service =
                Robolectric.buildService(LifelogForegroundService.class).create().get();
        service.onStartCommand(new Intent(LifelogForegroundService.ACTION_ARM), 0, 0);

        // A restarted START_STICKY service receives a null intent and a fresh startId.
        int result = service.onStartCommand(null, 0, 42);

        assertEquals(Service.START_STICKY, result);
        assertEquals(State.IDLE, service.state());
        assertTrue("restart must not stop the service", !shadowOf(service).isStoppedBySelf());
        assertEquals(1, shadowOf(service).getLastForegroundNotificationId());
        assertTrue(service.isSensorListenerRegistered());
    }

    @Test
    public void teardownAfterKill_finalizesAndReleasesTheMicrophoneSensorPath() {
        ServiceController<LifelogForegroundService> controller =
                Robolectric.buildService(LifelogForegroundService.class)
                        .create().startCommand(0, 0);
        LifelogForegroundService service = controller.get();
        assertTrue("an armed service must have listeners registered",
                service.isSensorListenerRegistered());

        controller.destroy();

        assertEquals(State.DISARMED, service.state());
        assertFalse("no sensor listener may survive teardown",
                service.isSensorListenerRegistered());
        assertTrue("the foreground notice must be removed on teardown",
                shadowOf(service).isForegroundStopped());
    }

    @Test
    public void disarmIntent_stopsServiceAndReleasesListenersImmediately() {
        LifelogForegroundService service =
                Robolectric.buildService(LifelogForegroundService.class).create().get();
        service.onStartCommand(new Intent(LifelogForegroundService.ACTION_ARM), 0, 0);
        assertTrue(service.isSensorListenerRegistered());

        int result = service.onStartCommand(
                new Intent(LifelogForegroundService.ACTION_DISARM), 0, 0);

        assertEquals(Service.START_NOT_STICKY, result);
        assertEquals(State.DISARMED, service.state());
        assertFalse(service.isSensorListenerRegistered());
        assertTrue(shadowOf(service).isStoppedBySelf());
    }
}
