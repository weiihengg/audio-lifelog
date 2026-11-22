package com.audio.lifelog.permissions;

/**
 * Decides whether the microphone foreground service may start. The audio path is unreachable
 * unless RECORD_AUDIO has already been granted; a denied request leaves the app disarmed.
 * On API 33+ a denied POST_NOTIFICATIONS also leaves it disarmed: the persistent notification
 * this app promises would not appear in the drawer, so starting anyway would be silent arming.
 */
public final class ServiceStartPolicy {
    public enum Decision {
        REQUEST_RECORD_AUDIO,
        START_FOREGROUND_SERVICE,
        STAY_DISARMED,
        NOTIFICATIONS_DENIED
    }

    private ServiceStartPolicy() {
    }

    /**
     * @param notificationsAllowed true when POST_NOTIFICATIONS is granted, or implicitly on
     *                             API &lt; 33 where the permission does not exist
     */
    public static Decision decide(boolean recordAudioGranted, boolean requestInFlight,
            boolean notificationsAllowed) {
        if (!recordAudioGranted) {
            return requestInFlight ? Decision.STAY_DISARMED : Decision.REQUEST_RECORD_AUDIO;
        }
        if (!notificationsAllowed) {
            return Decision.NOTIFICATIONS_DENIED;
        }
        return Decision.START_FOREGROUND_SERVICE;
    }
}
