package com.audio.lifelog.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

/**
 * Observes the foreground notification actually posted by LifelogForegroundService on the JVM
 * (no device). Answers the QA gap for channel importance and the ongoing flag.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class ForegroundNotificationTest {
    private static final String CHANNEL_ID = "lifelog_armed";

    private Application app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO);
    }

    private LifelogForegroundService startService() {
        return Robolectric.buildService(LifelogForegroundService.class)
                .create().startCommand(0, 0).get();
    }

    @Test
    public void armedService_postsOngoingNotificationOnLowImportanceChannel() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);

        LifelogForegroundService service = startService();

        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL_ID);
        assertNotNull("channel must be created", channel);
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.getImportance());

        Notification posted = shadowOf(service).getLastForegroundNotification();
        assertNotNull("a foreground notification must be posted", posted);
        assertEquals(CHANNEL_ID, posted.getChannelId());
        assertEquals(Notification.CATEGORY_SERVICE, posted.category);
        assertEquals(Notification.FLAG_ONGOING_EVENT,
                posted.flags & Notification.FLAG_ONGOING_EVENT);
        assertEquals(1, shadowOf(service).getLastForegroundNotificationId());
        assertTrue("service must still be in the foreground",
                !shadowOf(service).isForegroundStopped());
    }

    @Test
    public void notificationsDenied_noNotificationIsPostedAndServiceStops() {
        LifelogForegroundService service = startService();

        assertNull(shadowOf(service).getLastForegroundNotification());
        assertTrue(shadowOf(service).isStoppedBySelf());
    }
}
