package com.audio.lifelog;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.os.Vibrator;
import android.telephony.TelephonyManager;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.EventEntry;
import com.audio.lifelog.events.EventType;
import com.audio.lifelog.events.Interruption;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.testing.FileCreatingMediaRecorder;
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
import org.robolectric.shadows.ShadowTelephonyManager;
import org.robolectric.shadows.ShadowVibrator;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * FRAMEWORK WIRING EVIDENCE — JVM/Robolectric only, NOT an emulator or device run. Real Android
 * SensorEvents are injected into the service's registered listener; the production Audio backend
 * and Vibrator adapter are observed through Robolectric shadows. The MediaRecorder double creates
 * an empty file but encodes no audio. Device-only behaviour is listed in README.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class ServiceLifecycleIntegrationTest {
    private static final int NOTIFICATION_ID = 1;

    private Application app;
    private ShadowSensorManager sensors;
    private Sensor accelerometer;
    private Sensor gravity;
    private Sensor proximity;
    private long baseNanos;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS);
        SensorManager manager = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        sensors = shadowOf(manager);
        accelerometer = addSensor(Sensor.TYPE_ACCELEROMETER);
        gravity = addSensor(Sensor.TYPE_GRAVITY);
        proximity = addSensor(Sensor.TYPE_PROXIMITY);
        FileCreatingMediaRecorder.resetCommands();
        Vibrator vibrator = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
        ShadowVibrator shadowVibrator = shadowOf(vibrator);
        shadowVibrator.setHasVibrator(true);
        shadowVibrator.reset();
    }

    @Test
    public void fullSequenceWithInjectedSensorEvents_wiresServiceThroughAllModules() throws IOException {
        LifelogForegroundService service = startArmed();
        baseNanos = SystemClock.elapsedRealtimeNanos() + 1_000_000_000L;
        assertEquals(State.IDLE, service.state());

        injectRange(0.0, 3.0, true, true);
        trace("face-down", service);
        assertEquals(State.RECORDING, service.state());
        assertEquals(Arrays.asList("start"), FileCreatingMediaRecorder.COMMANDS);
        assertEquals(1, files(".opus").size());
        assertEquals(app.getString(R.string.notification_recording), notificationText());
        assertArrayEquals(new long[] {0, 120, 120, 120},
                shadowOf((Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE)).getPattern());

        injectReading(3.5, false, false);
        injectRange(4.0, 10.0, false, false);
        trace("lifted", service);
        assertEquals(State.SUSPENDED, service.state());
        assertEquals(Arrays.asList("start", "pause"), FileCreatingMediaRecorder.COMMANDS);
        assertEquals("no file on lift", 1, files(".opus").size());

        injectRange(10.5, 14.0, true, true);
        trace("replaced", service);
        assertEquals(State.RECORDING, service.state());
        assertEquals(Arrays.asList("start", "pause", "resume"), FileCreatingMediaRecorder.COMMANDS);
        assertEquals("resume stays in the same file", 1, files(".opus").size());
        assertArrayEquals(new long[] {0, 120},
                shadowOf((Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE)).getPattern());

        Intent disarm = new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_DISARM);
        service.onStartCommand(disarm, 0, 2);
        trace("finalized", service);
        assertEquals(State.DISARMED, service.state());
        assertEquals(Arrays.asList("start", "pause", "resume", "stop"),
                FileCreatingMediaRecorder.COMMANDS);
        assertEquals(1, files(".opus").size());
        assertEquals(1, files(".json").size());
        String json = new String(Files.readAllBytes(files(".json").get(0).toPath()),
                StandardCharsets.UTF_8);
        assertTrue("the JSON session id comes from the committed part filename",
                json.contains("\"sessionId\": \"" + PartFileName.sessionIdOf(files(".opus").get(0)) + "\""));
        assertArrayEquals(new long[] {0, 600},
                shadowOf((Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE)).getPattern());
        assertFalse(service.isSensorListenerRegistered());
    }

    @Test
    public void focusAdapter_isRegisteredOnlyWhileArmed() {
        LifelogForegroundService service = startArmed();

        assertTrue("the production adapter requests focus on arm",
                service.isAudioFocusListenerRegistered());

        Intent disarm = new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_DISARM);
        service.onStartCommand(disarm, 0, 2);

        assertFalse("focus is abandoned on disarm", service.isAudioFocusListenerRegistered());
    }

    @Test
    public void callAdapter_deliversPlatformCallStateToTheSharedStoreOnlyWhileArmed() {
        LifelogForegroundService service = startArmed();
        assertTrue("the production telephony observer registers on arm",
                service.isCallListenerRegistered());
        TelephonyManager telephony =
                (TelephonyManager) app.getSystemService(Context.TELEPHONY_SERVICE);
        ShadowTelephonyManager shadow = shadowOf(telephony);
        int baseline = callEventCount();

        shadow.setCallState(TelephonyManager.CALL_STATE_OFFHOOK);

        assertEquals("the production callback reached the one event owner", baseline + 1,
                callEventCount());
        assertEquals(Interruption.CALL_STARTED.name(), lastCallReason());

        shadow.setCallState(TelephonyManager.CALL_STATE_IDLE);

        assertEquals("call end uses the same owner", baseline + 2, callEventCount());
        assertEquals(Interruption.CALL_ENDED.name(), lastCallReason());

        Intent disarm = new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_DISARM);
        service.onStartCommand(disarm, 0, 2);
        assertFalse("the telephony observer is detached on disarm",
                service.isCallListenerRegistered());
        int afterDisarm = callEventCount();
        shadow.setCallState(TelephonyManager.CALL_STATE_OFFHOOK);

        assertEquals("no call callback is consumed while disarmed", afterDisarm,
                callEventCount());
    }

    @Test
    public void absencePastThirtySecondsWithInjectedEvents_finalizesExactlyOnce() {
        LifelogForegroundService service = startArmed();
        baseNanos = SystemClock.elapsedRealtimeNanos() + 1_000_000_000L;
        injectRange(0.0, 3.0, true, true);
        assertEquals(State.RECORDING, service.state());

        injectReading(3.5, false, false);
        injectRange(4.0, 47.0, false, false);
        trace("timed out", service);

        assertEquals(State.IDLE, service.state());
        assertEquals(Arrays.asList("start", "pause", "stop"), FileCreatingMediaRecorder.COMMANDS);
        assertEquals(1, files(".opus").size());
        assertEquals(1, files(".json").size());
        assertArrayEquals(new long[] {0, 600},
                shadowOf((Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE)).getPattern());
    }

    @Test
    public void onDestroy_finalizesOpenSessionWithoutAThirdFileOrDuplicateMetadata() {
        LifelogForegroundService service = startArmed();
        baseNanos = SystemClock.elapsedRealtimeNanos() + 1_000_000_000L;
        injectRange(0.0, 3.0, true, true);
        assertEquals(State.RECORDING, service.state());

        service.onDestroy();
        trace("destroyed", service);

        assertEquals(State.DISARMED, service.state());
        assertEquals(Arrays.asList("start", "stop"), FileCreatingMediaRecorder.COMMANDS);
        assertEquals(1, files(".opus").size());
        assertEquals(1, files(".json").size());
        assertFalse(service.isSensorListenerRegistered());
    }

    @Test
    public void disarmThenDestroy_reusesSharedFinalizeWithoutASecondWrite() {
        LifelogForegroundService service = startArmed();
        baseNanos = SystemClock.elapsedRealtimeNanos() + 1_000_000_000L;
        injectRange(0.0, 3.0, true, true);
        assertEquals(State.RECORDING, service.state());

        Intent disarm = new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_DISARM);
        service.onStartCommand(disarm, 0, 2);
        assertEquals(app.getString(R.string.notification_disarmed), notificationText());
        service.onDestroy();
        trace("disarm then destroy", service);

        assertEquals(State.DISARMED, service.state());
        assertEquals(Arrays.asList("start", "stop"), FileCreatingMediaRecorder.COMMANDS);
        assertEquals(1, files(".opus").size());
        assertEquals(1, files(".json").size());
        assertFalse(service.isSensorListenerRegistered());
    }

    // --- helpers -----------------------------------------------------------------------------

    private Sensor addSensor(int type) {
        Sensor sensor = ShadowSensor.newInstance(type);
        sensors.addSensor(sensor);
        return sensor;
    }

    private LifelogForegroundService startArmed() {
        Intent intent = new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_ARM);
        return Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(intent).create().startCommand(0, 0).get();
    }

    private void injectRange(double from, double to, boolean faceDown, boolean near) {
        for (double t = from; t <= to + 1e-9; t += 0.5) {
            injectReading(t, faceDown, near);
        }
    }

    private void injectReading(double t, boolean faceDown, boolean near) {
        long timestamp = baseNanos + (long) (t * 1_000_000_000L);
        send(accelerometer, Sensor.TYPE_ACCELEROMETER,
                new float[] {0f, 0f, 9.81f}, timestamp);
        send(gravity, Sensor.TYPE_GRAVITY,
                new float[] {0f, 0f, faceDown ? -9.81f : 2f}, timestamp);
        send(proximity, Sensor.TYPE_PROXIMITY, new float[] {near ? 0f : 5f}, timestamp);
    }

    private void send(Sensor sensor, int type, float[] values, long timestamp) {
        SensorEvent event = ShadowSensorManager.createSensorEvent(3, type);
        event.sensor = sensor;
        event.timestamp = timestamp;
        System.arraycopy(values, 0, event.values, 0,
                Math.min(values.length, event.values.length));
        sensors.sendSensorEventToListeners(event);
    }

    private List<EventEntry> callEntries() {
        List<EventEntry> matches = new ArrayList<>();
        for (EventEntry entry : TriggerEventStore.forApp(app).entries()) {
            if (entry.eventType() == EventType.INTERRUPTION
                    && (Interruption.CALL_STARTED.name().equals(entry.reason())
                    || Interruption.CALL_ENDED.name().equals(entry.reason()))) {
                matches.add(entry);
            }
        }
        return matches;
    }

    private int callEventCount() {
        return callEntries().size();
    }

    private String lastCallReason() {
        List<EventEntry> matches = callEntries();
        return matches.isEmpty() ? null : matches.get(matches.size() - 1).reason();
    }

    private List<File> files(String suffix) {
        File directory = new File(app.getFilesDir(), "lifelog_recordings");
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

    private CharSequence notificationText() {
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        Notification posted = shadowOf(manager).getNotification(NOTIFICATION_ID);
        return posted == null ? null : posted.extras.getCharSequence(Notification.EXTRA_TEXT);
    }

    private void trace(String label, LifelogForegroundService service) {
        System.out.println("TRACE service " + label + " | state=" + service.state()
                + " | commands=" + FileCreatingMediaRecorder.COMMANDS
                + " | opus=" + files(".opus").size()
                + " | json=" + files(".json").size()
                + " | notification=" + notificationText());
    }
}
