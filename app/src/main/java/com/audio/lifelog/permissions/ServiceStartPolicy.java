package com.audio.lifelog.permissions;

/**
 * Decides whether the microphone foreground service may start. The audio path is unreachable
 * unless RECORD_AUDIO has already been granted; a denied request leaves the app disarmed.
 */
public final class ServiceStartPolicy {
    public enum Decision {
        REQUEST_RECORD_AUDIO,
        START_FOREGROUND_SERVICE,
        STAY_DISARMED
    }

    private ServiceStartPolicy() {
    }

    public static Decision decide(boolean recordAudioGranted, boolean requestInFlight) {
        if (recordAudioGranted) {
            return Decision.START_FOREGROUND_SERVICE;
        }
        return requestInFlight ? Decision.STAY_DISARMED : Decision.REQUEST_RECORD_AUDIO;
    }
}
