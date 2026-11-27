package com.audio.lifelog.updates;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Pure JVM tests of the app-private verified-APK store. Real temp files, no Android framework and
 * no re-check of the release: the check result is supplied directly, as task 15 produces it.
 */
public class FileSystemVerifiedApkStoreTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static final CheckResult AVAILABLE =
            CheckResult.available(42, "lifelog-release.apk");

    @Test
    public void beforeAnyVerifiedSave_noFileCanBeInstalled() {
        FileSystemVerifiedApkStore store = new FileSystemVerifiedApkStore(folder.getRoot());
        assertNull(store.verifiedFile(AVAILABLE));
    }

    @Test
    public void savedBytesAreServedOnlyForTheVersionAndNameThatWasVerified() throws Exception {
        FileSystemVerifiedApkStore store = new FileSystemVerifiedApkStore(folder.getRoot());
        byte[] apk = ReleaseFixtures.apk();
        store.save(42, "lifelog-release.apk", apk);

        File file = store.verifiedFile(AVAILABLE);
        assertNotNull("the verified bytes must be on disk for the install handoff", file);
        assertArrayEquals("the exact bytes task 15 verified are served", apk,
                Files.readAllBytes(file.toPath()));

        assertNull("a different version must never reach the installer",
                store.verifiedFile(CheckResult.available(43, "lifelog-release.apk")));
        assertNull("a different APK name must never reach the installer",
                store.verifiedFile(CheckResult.available(42, "other.apk")));
        assertNull("an unverified result must never reach the installer",
                store.verifiedFile(CheckResult.rejected(
                        CheckResult.Reason.DIGEST_MISMATCH, 42, "lifelog-release.apk")));
    }

    @Test
    public void aSecondVerifiedCheck_replacesTheCachedBytes() throws Exception {
        FileSystemVerifiedApkStore store = new FileSystemVerifiedApkStore(folder.getRoot());
        byte[] first = "first-verified-apk".getBytes(StandardCharsets.UTF_8);
        byte[] second = "second-verified-apk".getBytes(StandardCharsets.UTF_8);
        store.save(42, "lifelog-release.apk", first);
        store.save(43, "lifelog-release.apk", second);

        assertArrayEquals(second, Files.readAllBytes(
                store.verifiedFile(CheckResult.available(43, "lifelog-release.apk")).toPath()));
        assertNull(store.verifiedFile(AVAILABLE));
        assertEquals(1, new File(folder.getRoot(), "updates/verified.apk").exists() ? 1 : 0);
    }

    @Test
    public void anEmptyFileIsNeverServed() throws Exception {
        FileSystemVerifiedApkStore store = new FileSystemVerifiedApkStore(folder.getRoot());
        // A truncated cache (empty APK, valid sidecar) must fail closed rather than be installed.
        File updates = new File(folder.getRoot(), FileSystemVerifiedApkStore.DIRECTORY);
        assertTrue(updates.mkdirs() || updates.isDirectory());
        java.nio.file.Files.write(
                new File(updates, FileSystemVerifiedApkStore.APK_FILE).toPath(), new byte[0]);
        java.nio.file.Files.write(
                new File(updates, FileSystemVerifiedApkStore.META_FILE).toPath(),
                "42|lifelog-release.apk".getBytes(StandardCharsets.UTF_8));
        assertFalse("an empty cached file is not an APK",
                store.verifiedFile(CheckResult.available(42, "lifelog-release.apk")) != null);
    }

    @Test
    public void theCheckerPersistsOnlyDigestVerifiedBytesForTheHandoff() throws Exception {
        byte[] apk = ReleaseFixtures.apk();
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(42, ReleaseFixtures.sha256(apk),
                        "lifelog-release.apk"))
                .apk(apk);
        FileSystemVerifiedApkStore store = new FileSystemVerifiedApkStore(folder.getRoot());

        CheckResult result = new UpdateChecker(
                ReleaseFixtures.contract(), 41, feed, store).check();

        assertTrue(result.installMayBeOffered());
        assertArrayEquals("the exact bytes task 15 verified are cached for the installer", apk,
                Files.readAllBytes(store.verifiedFile(result).toPath()));
    }

    @Test
    public void aDigestMismatchCachesNothingForTheHandoff() throws Exception {
        byte[] published = ReleaseFixtures.apk();
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(42, ReleaseFixtures.sha256(published),
                        "lifelog-release.apk"))
                .apk("tampered-apk".getBytes(StandardCharsets.UTF_8));
        FileSystemVerifiedApkStore store = new FileSystemVerifiedApkStore(folder.getRoot());

        CheckResult result = new UpdateChecker(
                ReleaseFixtures.contract(), 41, feed, store).check();

        assertFalse(result.installMayBeOffered());
        assertNull("a rejected APK must never be cached for the installer",
                store.verifiedFile(CheckResult.available(42, "lifelog-release.apk")));
    }
}
