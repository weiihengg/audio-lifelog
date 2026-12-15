package com.audio.lifelog.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadows.ShadowNotificationManager;

/**
 * Verifies the silent heads-up notification channel and banner lifecycle during Lift Grace.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class LiftGraceNotificationTest {

    @Test
    public void liftGraceChannel_isHighImportanceAndSilent() {
        LifelogForegroundService service = Robolectric.setupService(LifelogForegroundService.class);
        service.createLiftGraceChannel();

        NotificationManager manager = RuntimeEnvironment.getApplication()
                .getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(
                LifelogForegroundService.LIFT_GRACE_CHANNEL_ID);

        assertNotNull(channel);
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.getImportance());
        assertNull("Lift Grace channel must be silent", channel.getSound());
        assertFalse("Lift Grace channel must not vibrate", channel.shouldVibrate());
    }

    @Test
    public void syncLiftGraceNotification_postsAndCancelsSilentHeadsUpBanner() {
        LifelogForegroundService service = Robolectric.setupService(LifelogForegroundService.class);
        service.createLiftGraceChannel();

        NotificationManager manager = RuntimeEnvironment.getApplication()
                .getSystemService(NotificationManager.class);
        ShadowNotificationManager shadowManager = shadowOf(manager);

        service.syncLiftGraceNotification(true, 25L);
        Notification posted = shadowManager.getNotification(
                LifelogForegroundService.LIFT_GRACE_NOTIFICATION_ID);
        assertNotNull("heads-up notification must be posted during Lift Grace", posted);
        assertEquals(LifelogForegroundService.LIFT_GRACE_CHANNEL_ID, posted.getChannelId());

        service.syncLiftGraceNotification(false, 0L);
        assertNull("heads-up notification must cancel when Lift Grace ends",
                shadowManager.getNotification(LifelogForegroundService.LIFT_GRACE_NOTIFICATION_ID));
    }
}
