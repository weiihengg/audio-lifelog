package com.audio.lifelog.updates;

/** Emits the install request described by an {@link InstallIntentSpec}. */
public interface InstallIntentLauncher {
    void launch(InstallIntentSpec spec);
}
