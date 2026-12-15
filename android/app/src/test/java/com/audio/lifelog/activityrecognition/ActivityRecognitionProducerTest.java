package com.audio.lifelog.activityrecognition;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorManager;

import com.audio.lifelog.service.LifelogForegroundService;
import com.audio.lifelog.debounce.ActivityEvent;
import com.audio.lifelog.debounce.ActivityEvent.Kind;
import com.audio.lifelog.debounce.MotionVariance;
import com.audio.lifelog.debounce.OrientationEvent;
import com.audio.lifelog.debounce.ProximityEvent;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.TimerTick;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SettingsActivity;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;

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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. A real
 * {@link ActivityRecognitionProducer} is registered against Robolectric's {@link SensorManager}
 * shadow, and real {@code SensorEvent} objects are delivered to its listener. The producer's
 * output travels through the service's public {@code dispatch(DomainEvent)} seam to the domain.
 * Robolectric supplies no physical motion and loads no Google Play Services binary.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class ActivityRecognitionProducerTest {
    private static final long S = 1_000_000_000L;

    private Application app;
    private Activity contextActivity;
    private ShadowSensorManager sensors;
    private SharedPreferencesSettingsRepository repository;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.ACTIVITY_RECOGNITION);
        SensorManager manager = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        sensors = shadowOf(manager);
        sensors.addSensor(Sensor.TYPE_LINEAR_ACCELERATION,
                ShadowSensor.newInstance(Sensor.TYPE_LINEAR_ACCELERATION));
        sensors.addSensor(Sensor.TYPE_STEP_DETECTOR,
                ShadowSensor.newInstance(Sensor.TYPE_STEP_DETECTOR));
        contextActivity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        repository = new SharedPreferencesSettingsRepository(app);
    }

    @Test
    public void inactiveProducer_registersNothing_andRequestsNoPermission() {
        List<ActivityEvent> emitted = new ArrayList<>();
        ActivityRecognitionProducer producer = new ActivityRecognitionProducer(contextActivity, emitted::add);

        assertFalse(producer.isActive());
        assertTrue("an inactive producer must not register a sensor listener",
                sensors.getListeners().isEmpty());
        producer.setActive(false); // idempotent, never a request
        assertNull("the producer never requests a permission; Settings is the only requester",
                shadowOf(contextActivity).getLastRequestedPermission());
        emitMotion(Kind.WALKING, 1 * S);
        assertTrue(emitted.isEmpty());
    }

    @Test
    public void activeProducer_classifiesWalkingFromDeviceSensorEvents() {
        List<ActivityEvent> emitted = new ArrayList<>();
        ActivityRecognitionProducer producer = new ActivityRecognitionProducer(contextActivity, emitted::add);
        producer.setActive(true);

        assertTrue(producer.isActive());
        assertFalse("activating the guard must register on-device sensors",
                sensors.getListeners().isEmpty());

        emitMotion(Kind.WALKING, 1 * S);

        assertEquals("the producer, not a test-injected event, classified WALKING",
                Kind.WALKING, emitted.get(0).kind());
        assertTrue("a continuing trip re-asserts its classification: " + emitted.size(),
                emitted.size() >= 2);
        for (ActivityEvent event : emitted) {
            assertTrue("every re-assertion keeps the guard latched: " + event,
                    event.meansInTransit());
        }
        assertNull("classification uses the already-granted permission; it requests nothing",
                shadowOf(contextActivity).getLastRequestedPermission());

        producer.setActive(false);
        assertFalse(producer.isActive());
        assertTrue("deactivation unregisters the listener", sensors.getListeners().isEmpty());
        int before = emitted.size();
        emitMotion(Kind.WALKING, 8 * S);
        assertEquals("an inactive producer emits nothing", before, emitted.size());
    }

    @Test
    public void producerThroughService_suspendsFlatCoveredPhone_andFinalizesCaptureBoundary() {
        repository.save(Settings.defaults().toBuilder().transitInhibitEnabled(true).build());
        LifelogForegroundService service = armService();
        assertTrue("the guarded service owns a live producer", service.isActivityProducerActive());
        driveToRecording(service);
        service.dispatch(TimerTick.at(14));

        // The phone still looks face-down and covered; only the on-device motion signal says the
        // user is walking. The producer emits ActivityEvent into service.dispatch itself.
        emitMotion(Kind.WALKING, 10 * S);

        assertEquals(State.SUSPENDED, service.state());
        assertNull("no capture boundary was crossed by the walking seconds",
                service.lastFinalizedSession());

        // Debounce expiry finalizes the suspended session exactly once.
        service.dispatch(TimerTick.at(44));

        assertEquals(State.IDLE, service.state());
        SessionMetadata metadata = service.lastFinalizedSession();
        assertNotNull(metadata);
        assertEquals(1, metadata.pauseCount());
        assertEquals("only the pre-transit 10..14 s segment is inside the capture boundary",
                4, metadata.recordedSeconds());
        assertEquals(44, metadata.finalizedAtSecond());
    }

    @Test
    public void afterProducerDrivenFinalization_aQuietSourceStillLetsDeskPlacementStartFresh() {
        repository.save(Settings.defaults().toBuilder().transitInhibitEnabled(true).build());
        LifelogForegroundService service = armService();
        driveToRecording(service);
        service.dispatch(TimerTick.at(14));
        emitMotion(Kind.WALKING, 10 * S);
        assertEquals(State.SUSPENDED, service.state());
        service.dispatch(TimerTick.at(44)); // 30 s expiry finalizes the walk segment
        assertEquals(State.IDLE, service.state());
        SessionMetadata first = service.lastFinalizedSession();
        assertNotNull(first);

        // The producer reports on change and goes quiet after the trip; no ActivityEvent is
        // injected here. A valid desk placement must open a new session without a fresh STILL.
        service.dispatch(TimerTick.at(45));
        service.dispatch(OrientationEvent.FACE_DOWN);
        service.dispatch(ProximityEvent.COVERED);
        service.dispatch(MotionVariance.sample(0.01, 3));

        assertEquals(State.RECORDING, service.state());
        assertSame("starting a session writes no second metadata record", first,
                service.lastFinalizedSession());
    }

    @Test
    public void allFourTransitKinds_fromDeviceSensorEvents_suspendAFlatCoveredRecording() {
        for (Kind kind : Arrays.asList(Kind.WALKING, Kind.RUNNING, Kind.ON_BICYCLE,
                Kind.IN_VEHICLE)) {
            repository.save(Settings.defaults().toBuilder().transitInhibitEnabled(true).build());
            LifelogForegroundService service = armService();
            driveToRecording(service);
            service.dispatch(TimerTick.at(14));

            emitMotion(kind, 10 * S);

            assertEquals(kind + " from real sensor events must suspend a flat covered phone",
                    State.SUSPENDED, service.state());
        }
    }

    @Test
    public void aContinuingTrip_reassertsAfterFinalization_andBlocksANewRecording() {
        repository.save(Settings.defaults().toBuilder().transitInhibitEnabled(true).build());
        LifelogForegroundService service = armService();
        driveToRecording(service);
        service.dispatch(TimerTick.at(14));
        emitMotion(Kind.IN_VEHICLE, 10 * S);
        assertEquals(State.SUSPENDED, service.state());
        service.dispatch(TimerTick.at(44)); // the suspended session finalizes
        assertEquals(State.IDLE, service.state());
        assertNotNull(service.lastFinalizedSession());

        // The ride is still on. The producer re-asserts IN_VEHICLE from ongoing sensor samples;
        // this test injects no ActivityEvent. A flat/covered desk-looking phone must stay blocked.
        emitMotion(Kind.IN_VEHICLE, 15 * S);
        service.dispatch(TimerTick.at(46));
        service.dispatch(OrientationEvent.FACE_DOWN);
        service.dispatch(ProximityEvent.COVERED);
        service.dispatch(MotionVariance.sample(0.01, 3));

        assertEquals("finalization does not re-open capture while the trip continues",
                State.IDLE, service.state());
    }

    @Test
    public void guardOff_serviceHasNoProducer_andSensorMotionDoesNotStopDeskCapture() {
        repository.save(Settings.defaults());
        LifelogForegroundService service = armService();
        assertFalse("with the guard off no producer exists", service.isActivityProducerActive());
        driveToRecording(service);

        emitMotion(Kind.WALKING, 10 * S);

        assertEquals(State.RECORDING, service.state());
        assertNull("no permission prompt is shown while the guard is off",
                shadowOf(contextActivity).getLastRequestedPermission());
    }

    // --- helpers -----------------------------------------------------------------------------

    private LifelogForegroundService armService() {
        return Robolectric.buildService(LifelogForegroundService.class)
                .withIntent(new android.content.Intent(app, LifelogForegroundService.class)
                        .setAction(LifelogForegroundService.ACTION_ARM))
                .create().startCommand(0, 0).get();
    }

    private void driveToRecording(LifelogForegroundService service) {
        service.dispatch(TimerTick.at(10));
        service.dispatch(OrientationEvent.FACE_DOWN);
        service.dispatch(ProximityEvent.COVERED);
        service.dispatch(MotionVariance.sample(0.01, 3));
        assertEquals(State.RECORDING, service.state());
    }

    /**
     * Delivers one of the four transit signatures as real step-detector and linear-acceleration
     * events. Each signature uses a worked numeric pattern from {@link ActivityHeuristicTest}.
     */
    private void emitMotion(Kind kind, long fromNanos) {
        int steps = kind == Kind.RUNNING ? 6 : kind == Kind.WALKING ? 3 : 0;
        long stepSpacing = kind == Kind.RUNNING ? 200_000_000L : 500_000_000L;
        for (int i = 0; i < steps; i++) {
            SensorEvent step = ShadowSensorManager.createSensorEvent(
                    Sensor.TYPE_STEP_DETECTOR, Sensor.TYPE_STEP_DETECTOR);
            step.values[0] = 1f;
            step.timestamp = fromNanos + i * stepSpacing;
            sensors.sendSensorEventToListeners(step);
        }
        double magnitude = kind == Kind.RUNNING ? 4.5
                : kind == Kind.ON_BICYCLE ? 3.0 : kind == Kind.IN_VEHICLE ? 0.8 : 2.5;
        for (int i = 0; i < 12; i++) {
            SensorEvent acceleration = ShadowSensorManager.createSensorEvent(
                    Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_LINEAR_ACCELERATION);
            acceleration.values[0] = (float) magnitude;
            acceleration.values[1] = 0f;
            // Pedalling shows a pronounced vertical bounce; a vehicle is smooth.
            acceleration.values[2] = kind == Kind.ON_BICYCLE
                    ? (i % 2 == 0 ? -2f : 2f) : 0.05f;
            acceleration.timestamp = fromNanos + 1_100_000_000L + i * 200_000_000L;
            sensors.sendSensorEventToListeners(acceleration);
        }
    }
}
