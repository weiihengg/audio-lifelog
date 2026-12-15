package com.audio.lifelog.service;

import android.content.Context;
import android.content.Intent;

/**
 * The lifecycle service's command protocol, in one place: what action each request carries and
 * whether it must start a foreground service (ARM/TOGGLE may find the service stopped; DISARM is
 * delivered to the running instance). Callers here are the Activity and the Quick Settings tile;
 * none of them owns the armed/disarmed rule — they only choose which request to send.
 */
public final class LifelogCommands {
    private LifelogCommands() {
    }

    public static void arm(Context context) {
        context.startForegroundService(intent(context, LifelogForegroundService.ACTION_ARM));
    }

    public static void disarm(Context context) {
        context.startService(intent(context, LifelogForegroundService.ACTION_DISARM));
    }

    public static void toggle(Context context) {
        context.startForegroundService(intent(context, LifelogForegroundService.ACTION_TOGGLE));
    }

    private static Intent intent(Context context, String action) {
        return new Intent(context, LifelogForegroundService.class).setAction(action);
    }
}
