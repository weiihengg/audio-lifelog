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

    /**
     * The names that make up the cache layout. Production uses {@link #DEFAULT}; an alternate
     * layout can be supplied for a layout-change test without teaching any other class the paths.
     */
    static final class Layout {
        static final Layout DEFAULT = new Layout(DIRECTORY, APK_FILE, META_FILE);

        private final String directory;
        private final String apk;
        private final String meta;

        Layout(String directory, String apk, String meta) {
            this.directory = directory;
            this.apk = apk;
            this.meta = meta;
        }
    }

    private final File apkFile;
    private final File metaFile;
    private final File apkTemporary;
    private final File metaTemporary;

    public FileSystemVerifiedApkStore(File parentDirectory) {
        this(parentDirectory, Layout.DEFAULT);
    }

    FileSystemVerifiedApkStore(File parentDirectory, Layout layout) {
        File directory = new File(Objects.requireNonNull(parentDirectory, "parentDirectory"),
                layout.directory);
        this.apkFile = new File(directory, layout.apk);
        this.metaFile = new File(directory, layout.meta);
        this.apkTemporary = new File(directory, layout.apk + ".tmp");
        this.metaTemporary = new File(directory, layout.meta + ".tmp");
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
        if (!apkFile.getParentFile().isDirectory() && !apkFile.getParentFile().mkdirs()) {
            throw new IOException("cannot create the verified update directory");
        }
        byte[] payload = bytes.clone();
        replace(apkTemporary, apkFile, payload);
        replace(metaTemporary, metaFile,
                metaValue(versionCode, apkName).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public File cachedApkFile() {
        return apkFile.isFile() && apkFile.length() > 0 ? apkFile : null;
    }

    @Override
    public File verifiedFile(CheckResult result) {
        if (result == null || !result.installMayBeOffered() || result.apkName() == null) {
            return null;
        }
        if (!metaFile.isFile()) {
            return null;
        }
        String expected = metaValue(result.remoteVersionCode(), result.apkName());
        try {
            String actual = new String(Files.readAllBytes(metaFile.toPath()), StandardCharsets.UTF_8)
                    .trim();
            if (!expected.equals(actual)) {
                return null;
            }
        } catch (IOException e) {
            return null;
        }
        return cachedApkFile();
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
