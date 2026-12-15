package com.audio.lifelog.updates;

import java.io.File;
import java.io.IOException;

/**
 * Holds the exact APK bytes task 15 verified, and resolves them only for the {@link CheckResult}
 * that produced them. No verification happens here: this is persistence of an already-checked
 * digest, never a second check. Implementations must be app-private and must not serve a file
 * whose versionCode or apkName differs from the result asking for it.
 */
public interface VerifiedApkStore {
    void save(int versionCode, String apkName, byte[] bytes) throws IOException;

    /**
     * @return the single cached APK {@link File}, or null when it is absent or empty. This is the
     *         layout-owning seam: callers that only serve bytes use this; installers must instead
     *         use {@link #verifiedFile(CheckResult)}, which also matches the verified result.
     */
    File cachedApkFile();

    /** @return the verified file, or null when it is absent, empty or does not match the result. */
    File verifiedFile(CheckResult result);

    /** No-persistence implementation for callers that only exercise the check logic. */
    VerifiedApkStore NO_OP = new VerifiedApkStore() {
        @Override
        public void save(int versionCode, String apkName, byte[] bytes) {
        }

        @Override
        public File cachedApkFile() {
            return null;
        }

        @Override
        public File verifiedFile(CheckResult result) {
            return null;
        }
    };
}
