package com.audio.lifelog.updates;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Objects;

/**
 * App-private store for the single verified update. The APK and a one-line manifest sidecar are
 * written together; the handoff resolves a file only when both the versionCode and the apkName in
 * the sidecar match the {@link CheckResult} being installed. A crash between the two writes leaves
 * a mismatch, which fails closed instead of installing the wrong bytes.
 */
public final class FileSystemVerifiedApkStore implements VerifiedApkStore {
    static final String DIRECTORY = "updates";
    static final String APK_FILE = "verified.apk";
    static final String META_FILE = "verified.meta";

    private final File directory;

    public FileSystemVerifiedApkStore(File parentDirectory) {
        this.directory = new File(Objects.requireNonNull(parentDirectory, "parentDirectory"),
                DIRECTORY);
    }

    @Override
    public void save(int versionCode, String apkName, byte[] bytes) throws IOException {
        if (versionCode < 1 || bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("a verified update needs a version and APK bytes");
        }
        if (apkName == null || apkName.isEmpty() || apkName.contains("/")
                || apkName.contains("\\") || apkName.contains("..")) {
            throw new IllegalArgumentException("unsafe APK name");
        }
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("cannot create the verified update directory");
        }
        byte[] payload = bytes.clone();
        File apk = new File(directory, APK_FILE);
        File meta = new File(directory, META_FILE);
        replace(new File(directory, APK_FILE + ".tmp"), apk, payload);
        replace(new File(directory, META_FILE + ".tmp"), meta,
                metaValue(versionCode, apkName).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public File verifiedFile(CheckResult result) {
        if (result == null || !result.installMayBeOffered() || result.apkName() == null) {
            return null;
        }
        File meta = new File(directory, META_FILE);
        if (!meta.isFile()) {
            return null;
        }
        String expected = metaValue(result.remoteVersionCode(), result.apkName());
        try {
            String actual = new String(Files.readAllBytes(meta.toPath()), StandardCharsets.UTF_8)
                    .trim();
            if (!expected.equals(actual)) {
                return null;
            }
        } catch (IOException e) {
            return null;
        }
        File apk = new File(directory, APK_FILE);
        return apk.isFile() && apk.length() > 0 ? apk : null;
    }

    private static String metaValue(int versionCode, String apkName) {
        return versionCode + "|" + apkName;
    }

    private static void replace(File temporary, File target, byte[] content) throws IOException {
        Files.write(temporary.toPath(), content);
        try {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
