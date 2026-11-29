package com.audio.lifelog.updates;

import java.util.ArrayList;
import java.util.List;

/** Shared pure-JVM fake at the install-intent boundary; records what the handoff emitted. */
public final class RecordingInstallLauncher implements InstallIntentLauncher {
    private final List<InstallIntentSpec> emitted = new ArrayList<>();

    @Override
    public void launch(InstallIntentSpec spec) {
        emitted.add(spec);
    }

    public List<InstallIntentSpec> emitted() {
        return emitted;
    }
}
