package com.audio.lifelog;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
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

    // --- sticky-restart restore (ticket 07) -------------------------------------------------

    @Test
    public void armPersistsTheSingleFlag_andDisarmClearsIt() {
        SharedPreferencesArmedStateStore flag = new SharedPreferencesArmedStateStore(app);
        assertFalse("a fresh install starts disarmed", flag.isArmed());

        LifelogForegroundService service = startArmed();
        assertTrue("the arm path persists the flag", flag.isArmed());

        Intent disarm = new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_DISARM);
        service.onStartCommand(disarm, 0, 2);

        assertFalse("the disarm path clears the same flag", flag.isArmed());
    }

    @Test
    public void storedArmed_restartEstablishesListenersAndNoticeExactlyOnce() {
        new SharedPreferencesArmedStateStore(app).setArmed(true);
        int before = sensors.getListeners().size();

        LifelogForegroundService restarted = freshService();
        assertEquals(ArmedStateRestorer.Outcome.RESTORED, restarted.restoreAfterRestart());

        assertEquals(State.IDLE, restarted.state());
        assertTrue(restarted.isSensorListenerRegistered());
        assertTrue(restarted.isAudioFocusListenerRegistered());
        assertTrue(restarted.isCallListenerRegistered());
        assertEquals("one sensor listener added by the restart", before + 1,
                sensors.getListeners().size());
        assertEquals("one foreground notice", 1, notificationCount());
        assertEquals(app.getString(R.string.notification_armed), notificationText());
        assertEquals("one restore outcome recorded", 1, restoreEntries().size());
        Notification firstNotice = postedNotification();

        restarted.restoreAfterRestart();

        assertEquals("a repeated restart callback adds no second listener", before + 1,
                sensors.getListeners().size());
        assertEquals("a repeated restart callback posts no second notice", 1, notificationCount());
        assertSame("the foreground notice was not re-posted", firstNotice, postedNotification());
        assertEquals("a repeated callback invents no second restore transition", 1,
                restoreEntries().size());
    }

    @Test
    public void storedDisarmed_restartStaysDisarmedWithoutListenersOrNotice() {
        new SharedPreferencesArmedStateStore(app).setArmed(false);

        LifelogForegroundService restarted = freshService();
        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, restarted.restoreAfterRestart());

        assertEquals(State.DISARMED, restarted.state());
        assertFalse(restarted.isSensorListenerRegistered());
        assertFalse(restarted.isAudioFocusListenerRegistered());
        assertFalse(restarted.isCallListenerRegistered());
        assertEquals(0, sensors.getListeners().size());
        assertEquals(0, notificationCount());
        assertEquals(State.DISARMED, restoreEntries().get(0).toState());
    }

    @Test
    public void recordAudioRevokedAcrossRestart_staysDisarmedAndRecordsWhy() {
        new SharedPreferencesArmedStateStore(app).setArmed(true);
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);

        LifelogForegroundService restarted = freshService();
        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, restarted.restoreAfterRestart());

        assertEquals(State.DISARMED, restarted.state());
        assertFalse(restarted.isSensorListenerRegistered());
        assertEquals(0, sensors.getListeners().size());
        assertEquals(0, notificationCount());
        assertTrue("the revoked permission is named, not silently requested",
                restoreEntries().get(0).details().contains(Manifest.permission.RECORD_AUDIO));
    }

    @Test
    public void postNotificationsRevokedAcrossRestart_staysDisarmedAndRecordsWhy() {
        new SharedPreferencesArmedStateStore(app).setArmed(true);
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);

        LifelogForegroundService restarted = freshService();
        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, restarted.restoreAfterRestart());

        assertEquals(State.DISARMED, restarted.state());
        assertEquals(0, sensors.getListeners().size());
        assertTrue(restoreEntries().get(0).details().contains(Manifest.permission.POST_NOTIFICATIONS));
    }

    @Test
    public void flagFlippedDisarmedOnALiveArmedService_restoreDisarmsItToo() {
        LifelogForegroundService service = startArmed();
        assertTrue(service.isSensorListenerRegistered());
        new SharedPreferencesArmedStateStore(app).setArmed(false);

        assertEquals(ArmedStateRestorer.Outcome.STAYED_DISARMED, service.restoreAfterRestart());

        assertEquals("public state agrees with the stored flag", State.DISARMED, service.state());
        assertFalse(service.isSensorListenerRegistered());
        assertFalse(service.isAudioFocusListenerRegistered());
        assertFalse(service.isCallListenerRegistered());
        assertEquals(app.getString(R.string.notification_disarmed), notificationText());
    }

    @Test
    public void outOfBandFlagChange_isReadOnEachFreshServiceInstance() {
        SharedPreferencesArmedStateStore flag = new SharedPreferencesArmedStateStore(app);
        flag.setArmed(true);

        LifelogForegroundService first = freshService();
        assertEquals(ArmedStateRestorer.Outcome.RESTORED, first.restoreAfterRestart());
        assertEquals(State.IDLE, first.state());

        flag.setArmed(false);
        LifelogForegroundService second = freshService();
        assertEquals("a service field cannot override the stored flag",
                ArmedStateRestorer.Outcome.STAYED_DISARMED, second.restoreAfterRestart());
        assertEquals(State.DISARMED, second.state());
    }

    // --- boot restore (ticket 08) ------------------------------------------------------------

    @Test
    public void bootIntent_storedArmed_startsOrdinaryArmIntentAndRecordsBothOutcomes() {
        new SharedPreferencesArmedStateStore(app).setArmed(true);
        int before = sensors.getListeners().size();

        new BootAndRestartReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));

        Intent started = shadowOf(app).getNextStartedService();
        assertNotNull("boot must re-arm through the ordinary service ARM path", started);
        assertEquals(LifelogForegroundService.class.getName(),
                started.getComponent().getClassName());
        assertEquals(LifelogForegroundService.ACTION_ARM, started.getAction());
        assertEquals("the receiver itself establishes no sensor listener", before,
                sensors.getListeners().size());
        assertEquals("one boot observation", 1,
                entriesWith(BootRestoreCoordinator.BOOT_MARKER).size());
        List<EventEntry> restored = entriesWith(BootRestoreCoordinator.RESTORE_MARKER);
        assertEquals("one boot restore outcome", 1, restored.size());
        assertEquals(State.IDLE, restored.get(0).toState());

        LifelogForegroundService armed = Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(started).create().startCommand(0, 0).get();

        assertEquals(State.IDLE, armed.state());
        assertTrue(armed.isSensorListenerRegistered());
        assertTrue(armed.isAudioFocusListenerRegistered());
        assertTrue(armed.isCallListenerRegistered());
        assertEquals(1, notificationCount());
        assertEquals("the ARM path invents no second boot restore outcome", 1,
                entriesWith(BootRestoreCoordinator.RESTORE_MARKER).size());
    }

    @Test
    public void bootIntent_storedDisarmed_startsNoServiceAndRecordsRefusal() {
        new SharedPreferencesArmedStateStore(app).setArmed(false);

        new BootAndRestartReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));

        assertNull("a stored-disarmed flag must not start the service",
                shadowOf(app).getNextStartedService());
        assertEquals(1, entriesWith(BootRestoreCoordinator.BOOT_MARKER).size());
        List<EventEntry> refusal = entriesWith(BootRestoreCoordinator.RESTORE_MARKER);
        assertEquals(1, refusal.size());
        assertEquals(State.DISARMED, refusal.get(0).toState());
        assertEquals(0, notificationCount());
    }

    @Test
    public void bootIntent_recordAudioRevoked_startsNoServiceAndNamesTheReason() {
        new SharedPreferencesArmedStateStore(app).setArmed(true);
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);

        new BootAndRestartReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));

        assertNull("a revoked grant must not start the service",
                shadowOf(app).getNextStartedService());
        List<EventEntry> refusal = entriesWith(BootRestoreCoordinator.RESTORE_MARKER);
        assertEquals(1, refusal.size());
        assertEquals(State.DISARMED, refusal.get(0).toState());
        assertTrue("the refusal names the revoked grant, not a silent request",
                refusal.get(0).details().contains(Manifest.permission.RECORD_AUDIO));
    }

    @Test
    public void bootIntent_postNotificationsRevoked_startsNoServiceAndNamesTheReason() {
        new SharedPreferencesArmedStateStore(app).setArmed(true);
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);

        new BootAndRestartReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));

        assertNull(shadowOf(app).getNextStartedService());
        assertTrue(entriesWith(BootRestoreCoordinator.RESTORE_MARKER).get(0).details()
                .contains(Manifest.permission.POST_NOTIFICATIONS));
        assertEquals(0, notificationCount());
    }

    @Test
    public void platformRefusalOfTheOrdinaryArmStart_isReportedAsRefused() {
        Context refusing = new ContextWrapper(app) {
            @Override
            public ComponentName startForegroundService(Intent service) {
                throw new SecurityException("simulated platform refusal");
            }
        };

        assertEquals("a refused ARM start must not be reported as a restore",
                ArmedStateRestorer.RearmResult.REFUSED,
                BootAndRestartReceiver.startOrdinaryArm(refusing));
    }

    @Test
    public void nonBootIntent_isIgnoredWithoutServiceStartOrEvent() {
        new SharedPreferencesArmedStateStore(app).setArmed(true);
        int before = TriggerEventStore.forApp(app).entries().size();

        new BootAndRestartReceiver().onReceive(app, new Intent(Intent.ACTION_TIME_TICK));

        assertNull("only the platform boot event may re-arm",
                shadowOf(app).getNextStartedService());
        assertEquals(before, TriggerEventStore.forApp(app).entries().size());
    }

    // --- helpers -----------------------------------------------------------------------------

    private List<EventEntry> entriesWith(String marker) {
        List<EventEntry> matches = new ArrayList<>();
        for (EventEntry entry : TriggerEventStore.forApp(app).entries()) {
            if (entry.details() != null && entry.details().contains(marker)) {
                matches.add(entry);
            }
        }
        return matches;
    }

    private LifelogForegroundService freshService() {
        return Robolectric.buildService(LifelogForegroundService.class).create().get();
    }

    private int notificationCount() {
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        return shadowOf(manager).size();
    }

    private List<EventEntry> restoreEntries() {
        List<EventEntry> matches = new ArrayList<>();
        for (EventEntry entry : TriggerEventStore.forApp(app).entries()) {
            if (entry.eventType() == EventType.STATE_TRANSITION && entry.details() != null
                    && entry.details().contains(ArmedStateRestorer.EVENT_MARKER)) {
                matches.add(entry);
            }
        }
        return matches;
    }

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

    private Notification postedNotification() {
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        return shadowOf(manager).getNotification(NOTIFICATION_ID);
    }

    private CharSequence notificationText() {
        Notification posted = postedNotification();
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
