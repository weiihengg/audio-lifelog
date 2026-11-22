package com.audio.lifelog;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.audio.lifelog.debounce.ArmEvent;
import com.audio.lifelog.debounce.DebounceStateMachine;
import com.audio.lifelog.debounce.DisarmEvent;
import com.audio.lifelog.debounce.DomainEvent;
import com.audio.lifelog.debounce.Effect;
import com.audio.lifelog.debounce.SessionMetadata;
import com.audio.lifelog.debounce.State;
import com.audio.lifelog.debounce.Transition;
import com.audio.lifelog.permissions.PermissionChecks;

/**
 * Android adapter for the arm/disarm lifecycle. It owns one {@code DebounceStateMachine} and maps
 * each returned {@link Transition} to framework side effects. It is the only place that maps
 * domain state to "is the service in the foreground / are sensors registered / what does the
 * notification say"; arm and disarm decisions themselves stay in the pure domain module.
 */
public final class LifelogForegroundService extends Service {
    public static final String ACTION_ARM = "com.audio.lifelog.action.ARM";
    public static final String ACTION_DISARM = "com.audio.lifelog.action.DISARM";
    public static final String ACTION_TOGGLE = "com.audio.lifelog.action.TOGGLE";

    private static final String CHANNEL_ID = "lifelog_armed";
    private static final int NOTIFICATION_ID = 1;

    private DebounceStateMachine machine;
    private SensorListenerController sensors;
    private SessionMetadata lastFinalizedSession;
    private boolean foregrounded;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        machine = new DebounceStateMachine();
        sensors = new SensorListenerController(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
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

        String action = intent == null ? ACTION_ARM : intent.getAction();
        boolean disarm = ACTION_DISARM.equals(action)
                || (ACTION_TOGGLE.equals(action) && machine.state() != State.DISARMED);
        if (disarm) {
            // The tile sends TOGGLE; the domain decides what that means from the current state.
            dispatch(DisarmEvent.DISARM);
            stopSelf();
            return START_NOT_STICKY;
        }

        dispatch(ArmEvent.ARM);
        if (!foregrounded) {
            try {
                startForeground(NOTIFICATION_ID, buildNotification(machine.state()),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
                foregrounded = true;
            } catch (SecurityException e) {
                sensors.setArmed(false);
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        return START_STICKY;
    }

    /**
     * The single public input seam for domain events. Callers (service actions today, posture
     * readings in a later ticket) inject events; all state changes and side effects flow from the
     * returned transition through {@link #apply}.
     */
    public Transition dispatch(DomainEvent event) {
        Transition transition = machine.onEvent(event);
        apply(transition);
        return transition;
    }

    /** Public state dump for status/tile callers and JVM observation; no internals exposed. */
    public State state() {
        return machine.state();
    }

    /** Public safety observation: there must be no listener while {@link State#DISARMED}. */
    public boolean isSensorListenerRegistered() {
        return sensors.isRegistered();
    }

    /** The domain's finalized-session record from the latest transition, if there was one. */
    public SessionMetadata lastFinalizedSession() {
        return lastFinalizedSession;
    }

    private void apply(Transition transition) {
        for (Effect effect : transition.effects()) {
            if (effect instanceof Effect.MetadataWritten) {
                lastFinalizedSession = ((Effect.MetadataWritten) effect).metadata();
            }
            // Recorder commands and haptic cues are owned by tickets 05 and 06.
        }
        sensors.setArmed(machine.state() != State.DISARMED);
        if (foregrounded) {
            // Refresh on DISARMED too: never leave recording text on screen after a disarm,
            // even for the instant before the service removes its notification in onDestroy.
            refreshNotification();
        }
    }

    private void refreshNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.notify(NOTIFICATION_ID, buildNotification(machine.state()));
    }

    @Override
    public void onDestroy() {
        sensors.setArmed(false);
        if (foregrounded) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            foregrounded = false;
        }
        super.onDestroy();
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
        }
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
