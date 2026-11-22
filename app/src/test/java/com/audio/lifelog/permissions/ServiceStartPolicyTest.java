package com.audio.lifelog.permissions;

import static com.audio.lifelog.permissions.ServiceStartPolicy.Decision.NOTIFICATIONS_DENIED;
import static com.audio.lifelog.permissions.ServiceStartPolicy.Decision.REQUEST_RECORD_AUDIO;
import static com.audio.lifelog.permissions.ServiceStartPolicy.Decision.STAY_DISARMED;
import static com.audio.lifelog.permissions.ServiceStartPolicy.Decision.START_FOREGROUND_SERVICE;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** No audio path becomes reachable until RECORD_AUDIO has been granted. */
public class ServiceStartPolicyTest {

    private static final boolean NOTIFICATIONS_GRANTED = true;

    @Test
    public void permissionNotYetAsked_requestsRecordAudio() {
        assertEquals(
                REQUEST_RECORD_AUDIO,
                ServiceStartPolicy.decide(
                        /* recordAudioGranted= */ false,
                        /* requestInFlight= */ false,
                        /* notificationsAllowed= */ NOTIFICATIONS_GRANTED));
    }

    @Test
    public void denialLeavesServiceDisarmed() {
        assertEquals(
                STAY_DISARMED,
                ServiceStartPolicy.decide(
                        /* recordAudioGranted= */ false,
                        /* requestInFlight= */ true,
                        /* notificationsAllowed= */ NOTIFICATIONS_GRANTED));
    }

    @Test
    public void grantedPermission_allowsForegroundServiceToStart() {
        assertEquals(
                START_FOREGROUND_SERVICE,
                ServiceStartPolicy.decide(
                        /* recordAudioGranted= */ true,
                        /* requestInFlight= */ false,
                        /* notificationsAllowed= */ NOTIFICATIONS_GRANTED));
    }

    @Test
    public void notificationsDenied_keepsServiceDisarmedInsteadOfArmingSilently() {
        assertEquals(
                NOTIFICATIONS_DENIED,
                ServiceStartPolicy.decide(
                        /* recordAudioGranted= */ true,
                        /* requestInFlight= */ false,
                        /* notificationsAllowed= */ false));
    }

    @Test
    public void recordAudioDenied_takesPrecedenceOverNotificationsDenied() {
        assertEquals(
                STAY_DISARMED,
                ServiceStartPolicy.decide(
                        /* recordAudioGranted= */ false,
                        /* requestInFlight= */ true,
                        /* notificationsAllowed= */ false));
    }
}
