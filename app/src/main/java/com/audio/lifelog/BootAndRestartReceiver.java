package com.audio.lifelog;

import android.app.ForegroundServiceStartNotAllowedException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.audio.lifelog.events.TriggerEventStore;

import java.util.Objects;

/**
 * Platform adapter for the normal {@code BOOT_COMPLETED} broadcast. It owns no armed state and no
 * restore rule: it builds the one flag store, the one read-only permission probe and the one event
 * store, then delegates to {@link BootRestoreCoordinator}. Critique 07 established that a boot
 * entry cannot reuse the service's {@code Rearm} callback (no service instance exists at boot), so
 * its re-arm is the ordinary {@code ACTION_ARM} service start — the same arm path an explicit arm
 * and a sticky restart use. No new permission is asked at runtime: {@code RECEIVE_BOOT_COMPLETED}
 * is a normal manifest permission required to receive the broadcast.
 */
public final class BootAndRestartReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        Context app = Objects.requireNonNull(context, "context").getApplicationContext();
        ArmedStateStore stored = new SharedPreferencesArmedStateStore(app);
        ArmedStateRestorer.Permissions permissions = new LifecyclePermissions(app);
        TriggerEventStore events = TriggerEventStore.forApp(app);
        ArmedStateRestorer.Rearm rearm = () -> startOrdinaryArm(app);
        new BootRestoreCoordinator(stored, permissions, events, rearm).onBootCompleted();
    }

    /**
     * Engages the ordinary ARM path in a new process. The service re-checks the grants itself, so
     * this callback reports only whether the start was accepted. API 31+ can refuse a background
     * foreground-service start; that refusal is a real restore refusal and is recorded as one by
     * {@link ArmedStateRestorer}, never silently treated as success.
     */
    static ArmedStateRestorer.RearmResult startOrdinaryArm(Context app) {
        Intent arm = new Intent(app, LifelogForegroundService.class)
                .setAction(LifelogForegroundService.ACTION_ARM);
        try {
            app.startForegroundService(arm);
            return ArmedStateRestorer.RearmResult.ARMED;
        } catch (SecurityException | ForegroundServiceStartNotAllowedException refused) {
            // The two platform refusals; an unrelated IllegalStateException is a bug, not a refusal.
            return ArmedStateRestorer.RearmResult.REFUSED;
        }
    }
}
