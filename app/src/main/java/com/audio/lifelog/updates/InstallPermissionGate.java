package com.audio.lifelog.updates;

/**
 * The install-only permission boundary. Production checks the OS grant and opens the system
 * unknown-app-sources screen to request it; both calls must happen only inside an install handoff.
 */
public interface InstallPermissionGate {
    boolean canRequestInstalls();

    void requestInstallPermission();
}
