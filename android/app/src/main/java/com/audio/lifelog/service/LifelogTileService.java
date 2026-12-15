package com.audio.lifelog.service;

import android.service.quicksettings.TileService;

/**
 * One-gesture arm/disarm from the OS Quick Settings panel. The tile deliberately holds no armed
 * state and never opens the app: it issues one TOGGLE command, and the lifecycle service asks the
 * domain state machine whether that means arm or disarm. There is no third arming rule here.
 */
public final class LifelogTileService extends TileService {

    @Override
    public void onClick() {
        LifelogCommands.toggle(this);
    }
}
