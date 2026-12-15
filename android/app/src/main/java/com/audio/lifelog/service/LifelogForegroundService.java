package com.audio.lifelog.service;

import com.audio.lifelog.R;
import com.audio.lifelog.state.ArmedStateRestorer;
import com.audio.lifelog.state.ArmedStateStore;
import com.audio.lifelog.state.SharedPreferencesArmedStateStore;
import com.audio.lifelog.ui.MainActivity;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.media.AudioManager;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.Vibrator;
import android.telephony.TelephonyManager;

import com.audio.lifelog.activityrecognition.ActivityRecognitionProducer;
import com.audio.lifelog.audiocapture.AndroidEncoderCapability;
import com.audio.lifelog.audiocapture.AndroidMediaRecorderBackend;
import com.audio.lifelog.audiocapture.AndroidContextTagSource;
import com.audio.lifelog.audiocapture.AudioCaptureCoordinator;
import com.audio.lifelog.audiocapture.RecorderConfigurationPolicy;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.audiocapture.SystemRecordingClock;
import com.audio.lifelog.call.AndroidCallStateListener;
import com.audio.lifelog.call.CallStateManager;
import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.AudioFocusEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.DomainEvent;
import com.audio.lifelog.debounce.NetworkFilterEvent;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.events.SystemEventClock;
import com.audio.lifelog.events.TriggerEventStore;
import com.audio.lifelog.focus.AndroidAudioFocusListener;
import com.audio.lifelog.focus.AudioFocusManager;
import com.audio.lifelog.focus.FocusOutcome;
import com.audio.lifelog.haptics.AndroidVibratorOutput;
import com.audio.lifelog.haptics.HapticCuePlayer;
import com.audio.lifelog.haptics.VibratorOutput;
import com.audio.lifelog.integration.LifelogRuntime;
import com.audio.lifelog.integration.LifelogStatusBus;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.integration.PostureSensorSampler;
import com.audio.lifelog.permissions.PermissionChecks;
import com.audio.lifelog.settings.Settings;
import com.audio.lifelog.settings.SettingsRepository;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.wifi.WifiNetworkObserver;

/**
 * Android adapter for the arm/disarm lifecycle and the single live construction point for the
 * v0.0.1 modules. Domain decisions stay in {@link DebounceStateMachine}; this class maps platform
 * sensor callbacks into the runtime and the resulting state into the foreground notification.
 *
 * <p><strong>Ownership:</strong> {@link LifelogRuntime} owns both lifecycle protocols. Both exit
 * paths call its one {@code finalizeOpenSession} method instead of spelling out a tick/disarm
 * sequence, and the one sink registered at construction performs the entire state-change fan-out
 * (listener gating plus notification refresh) for every command and every sensor batch. The
 * service only maps platform inputs and builds Android outputs. One shared
 * {@link TriggerEventStore} owns every append; the recorder reaches it only through the rotation
 * seam, so no second log instance can clobber an entry. The Android focus adapter maps platform
 * focus constants to the same runtime input a test uses; it owns no timer, pause or resume rule.
 *
 * <p><strong>Restart:</strong> a START_STICKY redelivery (null intent) enters the one public
 * {@code restoreAfterRestart()} seam. The single {@link ArmedStateStore} flag is the only persisted
 * armed state; {@link ArmedStateRestorer} reads it, checks the two mandatory permissions through a
 * read-only probe, appends the outcome to the one {@link TriggerEventStore} and calls the ordinary
 * arm path. No service field duplicates the flag. Boot-time auto-restore ({@code BOOT_COMPLETED})
 * is an explicit non-goal ({@code BuildPlan/INTENT.md}, PR #29 closed): after a device reboot or
 * force-stop the app stays disarmed until opened or toggled via Quick Settings.
 *
 * <p><strong>Rejoin auto-arm:</strong> when the stored opt-in is effective, the ONE existing
 * {@link WifiNetworkObserver} stays registered while disarmed and a whitelisted reconnect is
 * offered to {@link WifiRejoinAutoArmer}, which calls the SAME {@code armIfNeeded()} path an
 * explicit ARM uses. No second callback, permission or event store is introduced. The service
 * stays alive (without a foreground notice) only while the opt-in gives it a reason to watch;
 * with the opt-in off, disarming still stops it exactly as before.
 *
 * <p><strong>Cancellation:</strong> teardown and tile disarm share that finalize path; domain
 * idempotence prevents a second STOP or metadata write. <strong>Threading:</strong> sensor
 * callbacks and command intents both enter {@link LifelogRuntime}'s synchronized boundary, so
 * commands and effects are serialized. <strong>Vibration settings:</strong> cues are advisory. The
 * platform vibrator is used only when present; a missing motor degrades to a no-op rather than
 * failing the lifecycle, and the OS remains free to suppress vibration under user settings or Do
 * Not Disturb.
 */
public final class LifelogForegroundService extends Service {
    public static final String ACTION_ARM = "com.audio.lifelog.action.ARM";
    public static final String ACTION_DISARM = "com.audio.lifelog.action.DISARM";
    public static final String ACTION_TOGGLE = "com.audio.lifelog.action.TOGGLE";
    /** Settings sends this after saving so an armed session sees the new Wi-Fi policy at once. */
    public static final String ACTION_SETTINGS_CHANGED =
            "com.audio.lifelog.action.SETTINGS_CHANGED";

    private static final String CHANNEL_ID = "lifelog_armed";
    private static final int NOTIFICATION_ID = 1;
    static final String LIFT_GRACE_CHANNEL_ID = "lifelog_lift_grace";
    static final int LIFT_GRACE_NOTIFICATION_ID = 2;

    private SettingsRepository settings;
    private LifelogRuntime runtime;
    /** The one durable armed flag; no service field duplicates it. */
    private ArmedStateStore armedState;
    /** The one sticky-restart decision; its re-arm callback is the ordinary arm path below. */
    private ArmedStateRestorer restorer;
    /** The one opt-in rejoin decision; its re-arm callback is the same ordinary arm path. */
    private WifiRejoinAutoArmer autoArmer;
    /** The one shared event owner; the first producer is the coordinator's chunk rotation. */
    private TriggerEventStore eventStore;
    /** The platform focus adapter; the manager it holds is the one focus input boundary. */
    private AndroidAudioFocusListener focusListener;
    /** The platform call observer; its manager shares the focus decision boundary and store. */
    private AndroidCallStateListener callListener;
    private SensorListenerController sensors;
    private PostureSensorSampler sampler;
    private ActivityRecognitionProducer activityProducer;
    private WifiNetworkObserver wifiObserver;
    private boolean foregrounded;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        long originNanos = SystemClock.elapsedRealtimeNanos();
        sampler = new PostureSensorSampler(originNanos, SystemClock::elapsedRealtimeNanos);
        sensors = new SensorListenerController(this, this::onPostureEvent);

        settings = new SharedPreferencesSettingsRepository(this);
        eventStore = TriggerEventStore.forApp(this);
        armedState = new SharedPreferencesArmedStateStore(this);
        // The one state-change fan-out: the runtime calls this after every command and every
        // sensor batch, so listener gating and notification state can never drift apart.
        runtime = newRuntime();
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audio != null) {
            // The one focus manager: event timestamps use the wall clock, while debounce seconds
            // come from the sampler's elapsed-realtime base, exactly like ordinary TimerTicks.
            // It appends through the shared event owner and calls back into the CURRENT runtime.
            AudioFocusManager manager = new AudioFocusManager(new SystemEventClock(),
                    sampler::nowSeconds, eventStore::recordInterruption, this::dispatchFocusEvent);
            focusListener = new AndroidAudioFocusListener(audio, manager);
        }
        TelephonyManager telephony = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
        if (telephony != null) {
            // The same two time bases as focus: UTC for the call event record, elapsed-realtime
            // seconds for the debounce tick. Call states are translated into the focus inputs and
            // appended to the one event owner; no second decision path is created.
            CallStateManager callManager = new CallStateManager(new SystemEventClock(),
                    sampler::nowSeconds, eventStore::recordInterruption, this::dispatchFocusEvent);
            callListener = new AndroidCallStateListener(telephony, callManager);
        }
        // The one restart owner. Its read-only permission probe cannot request anything; its
        // re-arm callback is the SAME path ACTION_ARM uses, so listeners and the foreground notice
        // are established by one owner exactly once.
        restorer = new ArmedStateRestorer(armedState, new ArmedStateRestorer.Permissions() {
            @Override
            public boolean recordAudioGranted() {
                return PermissionChecks.hasRecordAudio(LifelogForegroundService.this);
            }

            @Override
            public boolean postNotificationsGranted() {
                return PermissionChecks.hasPostNotifications(LifelogForegroundService.this);
            }
        }, eventStore, this::armIfNeeded);
        // Suppliers resolve the CURRENT runtime: armIfNeeded() rebuilds it on a re-arm, so no
        // captured stale settings or state can gate an auto-arm. The callback is the ordinary
        // arm path shared with ACTION_ARM and restart restoration.
        autoArmer = new WifiRejoinAutoArmer(
                () -> runtime.settings(),
                () -> runtime.state(),
                eventStore,
                this::armIfNeeded);
    }

    /**
     * Builds one session's domain from the single stored settings record. Called at creation and
     * again whenever a disarmed service is armed, so every preference changed in Settings is
     * available to the domain on the next session without a parallel copy of any value.
     */
    private LifelogRuntime newRuntime() {
        Settings current = settings.load();
        // The activity source is optional and exists only while the guard is stored on. It feeds
        // the same public dispatch seam a test uses; no permission request happens here.
        if (current.transitInhibitEnabled()) {
            if (activityProducer == null) {
                activityProducer = new ActivityRecognitionProducer(this, this::dispatch);
            }
        } else if (activityProducer != null) {
            activityProducer.setActive(false);
            activityProducer = null;
        }
        // The on-device network source exists only while the stored filter is on. Like the
        // activity source it feeds the same public dispatch seam; it never requests location.
        if (current.wifiFilterEnabled()) {
            if (wifiObserver == null) {
                wifiObserver = new WifiNetworkObserver(this, this::dispatch);
            }
        } else if (wifiObserver != null) {
            wifiObserver.setActive(false);
            wifiObserver = null;
        }
        RecordingStore store = new RecordingStore(getFilesDir());
        // The chunk limit and desk-trigger mode come from the one stored Settings record; the
        // same shared event owner is the sole producer seam for rotations across every runtime
        // this service builds, and the platform half reads SSID/charging without requesting any
        // permission.
        AudioCaptureCoordinator audio = new AudioCaptureCoordinator(store,
                new AndroidMediaRecorderBackend(),
                RecorderConfigurationPolicy.configure(new AndroidEncoderCapability()),
                new SystemRecordingClock(), current.deskTriggerMode(),
                new AndroidContextTagSource(this), current.chunkDuration(),
                eventStore::recordChunkRotated);
        return new LifelogRuntime(current, new DebounceStateMachine(current),
                sampler, audio,
                new HapticCuePlayer(vibratorOutput()),
                state -> {
                    // The stored flag is the single source of truth for a restart. The store
                    // de-duplicates itself, so no second "is armed" boolean exists in this class.
                    armedState.setArmed(state != State.DISARMED);
                    sensors.setArmed(state != State.DISARMED);
                    if (activityProducer != null) {
                        activityProducer.setActive(state != State.DISARMED);
                    }
                    syncWifiObserver(state != State.DISARMED);
                    refreshNotification();
                    if (runtime != null) {
                        LifelogStatusBus.publish(runtime.statusSnapshot());
                    }
                },
                eventStore);
    }

    /**
     * Ensures the ONE network callback exists while the applied filter is on and either the app is
     * armed or the rejoin opt-in is effective — auto-arm needs a listener while disarmed. Called
     * from the single state fan-out and after a saved-settings change, so gating cannot be
     * duplicated in the disarm, teardown or arm paths. With the opt-in off this is exactly the
     * armed-only rule the whitelist ticket established.
     */
    private void syncWifiObserver(boolean armed) {
        boolean shouldObserve = runtime != null && runtime.settings().wifiFilterEnabled()
                && (armed || runtime.settings().wifiAutoArmEffective());
        if (shouldObserve) {
            if (wifiObserver == null) {
                wifiObserver = new WifiNetworkObserver(this, this::dispatch);
            }
            wifiObserver.setActive(true);
        } else if (wifiObserver != null) {
            wifiObserver.setActive(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            // START_STICKY redelivery after an OS kill: there is no user action and no UI. The
            // persisted flag decides whether this service arms again.
            ArmedStateRestorer.Outcome outcome = restoreAfterRestart();
            return outcome == ArmedStateRestorer.Outcome.RESTORED
                    ? START_STICKY : START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_SETTINGS_CHANGED.equals(action)) {
            // A saved change reaches an already-running session without an arm/disarm cycle. The
            // repository remains the owner; the runtime copies only its Wi-Fi policy (keeping the
            // saved list when the master toggle goes off).
            if (runtime != null) {
                Settings reloaded = settings.load();
                runtime.applyWifiFilter(reloaded);
                runtime.applyQuietSchedules(reloaded);
                runtime.onQuietScheduleActive(com.audio.lifelog.settings.QuietScheduleEvaluator
                        .isQuietAt(reloaded.quietSchedules(), java.time.ZonedDateTime.now()));
                syncWifiObserver(runtime.state() != State.DISARMED);
                if (wifiObserver != null) {
                    wifiObserver.publishCurrent();
                }
                if (runtime.state() == State.DISARMED
                        && !runtime.settings().wifiAutoArmEffective()) {
                    // The last reason to stay alive while disarmed was just turned off.
                    unregisterObservers();
                    stopSelf();
                }
            }
            return START_NOT_STICKY;
        }
        // API 34 throws SecurityException when a microphone FGS starts without RECORD_AUDIO.
        if (!PermissionChecks.hasRecordAudio(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        // No foreground notice in the drawer without POST_NOTIFICATIONS (API 33+): do not arm.
        if (!PermissionChecks.hasPostNotifications(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        boolean disarm = ACTION_DISARM.equals(action)
                || (ACTION_TOGGLE.equals(action) && runtime.state() != State.DISARMED);
        if (disarm) {
            // The tile sends TOGGLE; the domain decides what that means from the current state.
            // The shared owner ticks the clock and disarms; its sink unregisters and refreshes.
            runtime.finalizeOpenSession(sampler.nowSeconds());
            armedState.setArmed(false);
            LifelogStatusBus.publish(
                    LifelogStatusSnapshot.disarmed(runtime.settings().deskTriggerMode()));
            unregisterObservers();
            if (runtime.settings().wifiAutoArmEffective()) {
                // Opt-in rejoin arming needs the ONE existing observer to stay live while
                // disarmed. Leave the foreground state (no stale notice) but keep the service
                // alive so the callback can deliver the next rejoin. With the opt-in off this
                // remains the original stop-on-disarm behaviour.
                leaveForeground();
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        return armIfNeeded() != ArmedStateRestorer.RearmResult.REFUSED
                ? START_STICKY : START_NOT_STICKY;
    }

    /**
     * Public restart seam. The START_STICKY null-intent branch above calls this same method, so a
     * test injecting a restart exercises the production path. The outcome is a derived result, not
     * a second state copy; the flag store remains the only persisted owner. A refused restore also
     * disarms a live instance whose flag was flipped out of band, so public state and flag agree.
     */
    public ArmedStateRestorer.Outcome restoreAfterRestart() {
        ArmedStateRestorer.Outcome outcome = restorer.restore();
        if (outcome != ArmedStateRestorer.Outcome.RESTORED) {
            if (runtime.state() != State.DISARMED) {
                runtime.finalizeOpenSession(sampler.nowSeconds());
            }
            unregisterObservers();
            // Consistent with every other "do not arm" path in this service.
            stopSelf();
        }
        return outcome;
    }

    /**
     * The one arm path, shared by an explicit ARM command and a restored restart. Sensor listeners,
     * focus/call observers and the foreground notice are therefore established by one owner. An
     * already-armed instance is left untouched, so a repeated restart callback cannot double-wire.
     */
    private ArmedStateRestorer.RearmResult armIfNeeded() {
        if (runtime.state() != State.DISARMED) {
            return ArmedStateRestorer.RearmResult.ALREADY_ARMED;
        }
        // A new session starts with the whole record currently stored in Settings, even if the
        // service object survived the previous session. The repository is the only owner.
        runtime = newRuntime();
        runtime.dispatch(ArmEvent.ARM);
        registerFocus();
        registerCall();
        if (!foregrounded) {
            try {
                startForeground(NOTIFICATION_ID, buildNotification(runtime.state()),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
                foregrounded = true;
            } catch (SecurityException e) {
                unregisterObservers();
                sensors.setArmed(false);
                // Keep the durable flag consistent with the fact that no notice was established.
                armedState.setArmed(false);
                stopSelf();
                return ArmedStateRestorer.RearmResult.REFUSED;
            }
        }
        return ArmedStateRestorer.RearmResult.ARMED;
    }

    /**
     * The single public input seam for domain events; all effects and fan-out flow inside the
     * runtime. Network events are offered to the one opt-in rejoin decision first (which may call
     * the ordinary arm path on a DISARMED instance), then delivered to the CURRENT runtime so its
     * whitelist latch is set exactly as it is for an observer event during an armed session.
     */
    public void dispatch(DomainEvent event) {
        if (event instanceof NetworkFilterEvent) {
            autoArmer.onNetworkEvent((NetworkFilterEvent) event);
        }
        runtime.dispatch(event);
    }

    /** Leaves foreground state without stopping a service that is still watching for a rejoin. */
    private void leaveForeground() {
        if (foregrounded) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            foregrounded = false;
        }
    }

    /**
     * The runtime's focus decision boundary, invoked only by the one platform focus adapter.
     * This delegate is deliberate: the runtime is rebuilt on re-arm, so the adapter must resolve
     * the current instance at callback time rather than capture a stale one at construction.
     */
    private FocusOutcome dispatchFocusEvent(AudioFocusEvent event, long nowSeconds) {
        return runtime.dispatchFocus(event, nowSeconds);
    }

    private void registerFocus() {
        if (focusListener != null) {
            focusListener.register();
        }
    }

    private void unregisterFocus() {
        if (focusListener != null) {
            focusListener.unregister();
        }
    }

    private void registerCall() {
        if (callListener != null) {
            callListener.register();
        }
    }

    private void unregisterCall() {
        if (callListener != null) {
            callListener.unregister();
        }
    }

    /** One teardown path for every platform observer; each adapter still owns its own state. */
    private void unregisterObservers() {
        unregisterFocus();
        unregisterCall();
    }

    /** Framework observation: whether the platform call observer is currently registered. */
    public boolean isCallListenerRegistered() {
        return callListener != null && callListener.isRegistered();
    }

    /** Framework observation: whether the platform focus listener is currently registered. */
    public boolean isAudioFocusListenerRegistered() {
        return focusListener != null && focusListener.isRegistered();
    }

    /** Public state dump for status/tile callers and JVM observation; no internals exposed. */
    public State state() {
        return runtime.state();
    }

    /** Public safety observation: there must be no listener while {@link State#DISARMED}. */
    public boolean isSensorListenerRegistered() {
        return sensors.isRegistered();
    }

    /**
     * Whether the optional on-device activity source exists and is registered. False whenever the
     * guard is off or the service is disarmed; observable for status/framework tests only.
     */
    public boolean isActivityProducerActive() {
        return activityProducer != null && activityProducer.isActive();
    }

    /**
     * Whether the optional on-device network source exists and is registered. False whenever the
     * filter is off or the service is disarmed; observable for status/framework tests only.
     */
    public boolean isWifiObserverActive() {
        return wifiObserver != null && wifiObserver.isActive();
    }

    /** The domain's finalized-session record from the latest transition, if there was one. */
    public SessionMetadata lastFinalizedSession() {
        return runtime.lastFinalizedSession();
    }

    /**
     * The domain-side snapshot of the single settings record, for observation only. The service
     * holds no copy: every preference is read from the one immutable record the runtime received.
     */
    public Settings domainSettings() {
        return runtime.settings();
    }

    private void onPostureEvent(SensorEvent event) {
        long timestampNanos = event.timestamp;
        switch (event.sensor.getType()) {
            case Sensor.TYPE_ACCELEROMETER:
                sampler.onAccelerometer(event.values, timestampNanos);
                break;
            case Sensor.TYPE_GRAVITY:
                sampler.onGravity(event.values, timestampNanos);
                break;
            case Sensor.TYPE_PROXIMITY:
                sampler.onProximity(event.values, timestampNanos);
                break;
            case Sensor.TYPE_LIGHT:
                sampler.onLight(event.values);
                break;
            default:
                return;
        }
        runtime.onQuietScheduleActive(com.audio.lifelog.settings.QuietScheduleEvaluator
                .isQuietAt(runtime.settings().quietSchedules(), java.time.ZonedDateTime.now()));
        runtime.pumpSensors();
        LifelogStatusBus.publish(runtime.statusSnapshot());
    }

    private VibratorOutput vibratorOutput() {
        Vibrator vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator == null || !vibrator.hasVibrator()) {
            return pattern -> { };
        }
        return new AndroidVibratorOutput(vibrator);
    }

    private void refreshNotification() {
        if (!foregrounded) {
            return;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.notify(NOTIFICATION_ID, buildNotification(runtime.state()));
        syncLiftGraceNotification(runtime.isInLiftGrace(), runtime.liftGraceRemainingSeconds());
    }

    @Override
    public void onDestroy() {
        try {
            if (runtime != null && runtime.state() != State.DISARMED) {
                // Same owner as the tile disarm: teardown cannot invent a second finalize path.
                runtime.finalizeOpenSession(sampler.nowSeconds());
            }
        } finally {
            // Teardown safety net only; the state-change fan-out itself lives in the runtime's
            // sink. This guarantees no listener survives even if a dispatch throws.
            unregisterObservers();
            sensors.setArmed(false);
            if (activityProducer != null) {
                activityProducer.setActive(false);
            }
            if (wifiObserver != null) {
                wifiObserver.setActive(false);
            }
            leaveForeground();
            super.onDestroy();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.app_name),
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Persistent state while the lifelog service is armed");
            manager.createNotificationChannel(channel);
            createLiftGraceChannel();
        }
    }

    void createLiftGraceChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            NotificationChannel graceChannel = new NotificationChannel(
                    LIFT_GRACE_CHANNEL_ID,
                    "Lift Grace",
                    NotificationManager.IMPORTANCE_HIGH);
            graceChannel.setDescription("Silent heads-up notice while recording continues during Lift Grace");
            graceChannel.setSound(null, null);
            graceChannel.enableVibration(false);
            manager.createNotificationChannel(graceChannel);
        }
    }

    void syncLiftGraceNotification(boolean inLiftGrace, long remainingSeconds) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!inLiftGrace) {
            manager.cancel(LIFT_GRACE_NOTIFICATION_ID);
            return;
        }
        Intent openApp = new Intent(this, MainActivity.class);
        int pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pendingIntentFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openApp, pendingIntentFlags);
        Notification notice = new Notification.Builder(this, LIFT_GRACE_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Recording continuing (Lift Grace)")
                .setContentText("Put phone back on desk within " + remainingSeconds + "s to avoid pausing")
                .setContentIntent(contentIntent)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build();
        manager.notify(LIFT_GRACE_NOTIFICATION_ID, notice);
    }

    private Notification buildNotification(State state) {
        Intent openApp = new Intent(this, MainActivity.class);
        int pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pendingIntentFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openApp, pendingIntentFlags);

        int text;
        switch (state) {
            case RECORDING:
                text = R.string.notification_recording;
                break;
            case SUSPENDED:
                text = R.string.notification_suspended;
                break;
            case DISARMED:
                text = R.string.notification_disarmed;
                break;
            default:
                text = R.string.notification_armed;
                break;
        }

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(text))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build();
    }
}
