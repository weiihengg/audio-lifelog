package com.audio.lifelog.events;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

import java.util.Objects;

/** Reads the battery percentage from the sticky battery broadcast; no permission is required. */
public final class AndroidBatteryLevelSource implements BatteryLevelSource {
    private final Context context;

    public AndroidBatteryLevelSource(Context context) {
        this.context = Objects.requireNonNull(context, "context").getApplicationContext();
    }

    @Override
    public int percent() {
        Intent battery = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery == null) {
            return UNKNOWN;
        }
        int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || scale <= 0) {
            return UNKNOWN;
        }
        return Math.max(0, Math.min(100, level * 100 / scale));
    }
}
