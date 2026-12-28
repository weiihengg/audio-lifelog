package com.audio.lifelog.updates;

import static com.audio.lifelog.updates.CheckResult.Reason.APK_NAME_MISMATCH;
import static com.audio.lifelog.updates.CheckResult.Reason.DIGEST_MISMATCH;
import static com.audio.lifelog.updates.CheckResult.Reason.MALFORMED_MANIFEST;
import static com.audio.lifelog.updates.CheckResult.Reason.MALFORMED_RELEASE;
import static com.audio.lifelog.updates.CheckResult.Reason.REMOTE_NOT_NEWER;
import static com.audio.lifelog.updates.CheckResult.Reason.TRANSPORT_ERROR;
import static com.audio.lifelog.updates.CheckResult.Status.ERROR;
import static com.audio.lifelog.updates.CheckResult.Status.REJECTED;
import static com.audio.lifelog.updates.CheckResult.Status.UPDATE_AVAILABLE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

/** Pure JVM tests at the agreed UpdateChecker seam: controlled responses, no socket, no device. */
public class UpdateCheckerTest {

    private static FakeReleaseFeed verifiedFeed(int remoteVersionCode, int installed) {
        byte[] apk = ReleaseFixtures.apk();
        return new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(remoteVersionCode,
                        ReleaseFixtures.sha256(apk), "lifelog-release.apk"))
                .apk(apk);
    }

    @Test
    public void numericComparison_offersOnlyWhenRemoteIsStrictlyGreater() {
        CheckResult higher = new UpdateChecker(ReleaseFixtures.contract(), 41,
                verifiedFeed(42, 41)).check();
        assertEquals(UPDATE_AVAILABLE, higher.status());
        assertTrue(higher.installMayBeOffered());
        assertEquals(42, higher.remoteVersionCode());

        CheckResult equal = new UpdateChecker(ReleaseFixtures.contract(), 42,
                verifiedFeed(42, 42)).check();
        assertEquals(REJECTED, equal.status());
        assertEquals(REMOTE_NOT_NEWER, equal.reason());

        CheckResult lower = new UpdateChecker(ReleaseFixtures.contract(), 42,
                verifiedFeed(41, 42)).check();
        assertEquals(REJECTED, lower.status());
        assertEquals(REMOTE_NOT_NEWER, lower.reason());
    }

    @Test
    public void numericComparison_isNotStringOrder() {
        // "9" > "10" as strings but 9 < 10 numerically: a downgrade must be rejected.
        CheckResult asStrings = new UpdateChecker(ReleaseFixtures.contract(), 10,
                verifiedFeed(9, 10)).check();
        assertEquals(REJECTED, asStrings.status());
        assertEquals(REMOTE_NOT_NEWER, asStrings.reason());

        // "100" < "99" as strings but 100 > 99 numerically: an update must be offered.
        CheckResult asNumbers = new UpdateChecker(ReleaseFixtures.contract(), 99,
                verifiedFeed(100, 99)).check();
        assertEquals(UPDATE_AVAILABLE, asNumbers.status());
    }

    @Test
    public void task14DowngradeRisk_remoteCodeEqualToOrBelowInstalled_rejectsBeforeApkDownload() {
        FakeReleaseFeed feed = verifiedFeed(7, 8);
        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 8, feed).check();

        assertEquals(REJECTED, result.status());
        assertEquals(REMOTE_NOT_NEWER, result.reason());
        assertFalse("no APK bytes are fetched when the version is not newer",
                feed.apkUrls().contains(ReleaseFixtures.APK_URL));
        assertEquals(Collections.singletonList(ReleaseFixtures.MANIFEST_URL), feed.textUrls());
    }

    @Test
    public void digestMismatch_rejectsTheUpdate() {
        byte[] published = ReleaseFixtures.apk();
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(42, ReleaseFixtures.sha256(published),
                        "lifelog-release.apk"))
                .apk("tampered-apk".getBytes(StandardCharsets.UTF_8));

        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 41, feed).check();

        assertEquals(REJECTED, result.status());
        assertEquals(DIGEST_MISMATCH, result.reason());
        assertFalse(result.installMayBeOffered());
    }

    @Test
    public void digestMatch_offersUpdateAndExposesManifestFacts() {
        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 41,
                verifiedFeed(42, 41)).check();

        assertEquals(UPDATE_AVAILABLE, result.status());
        assertEquals(42, result.remoteVersionCode());
        assertEquals("lifelog-release.apk", result.apkName());
        assertTrue(result.installMayBeOffered());
    }

    @Test
    public void manifestApkNameMismatch_rejectsBeforeApkDownload() {
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(42,
                        ReleaseFixtures.sha256(ReleaseFixtures.apk()), "other.apk"))
                .apk(ReleaseFixtures.apk());

        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 41, feed).check();

        assertEquals(REJECTED, result.status());
        assertEquals(APK_NAME_MISMATCH, result.reason());
        assertTrue(feed.apkUrls().isEmpty());
    }

    @Test
    public void missingVersionJsonAsset_rejectsWithoutFetchingAnythingElse() {
        String releases = "{\"assets\":[{\"name\":\"lifelog-release.apk\","
                + "\"browser_download_url\":\"" + ReleaseFixtures.APK_URL + "\"}]}";
        FakeReleaseFeed feed = new FakeReleaseFeed().releaseJson(releases);

        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 41, feed).check();

        assertEquals(REJECTED, result.status());
        assertFalse(result.installMayBeOffered());
        assertTrue("the release contract owns the asset name, not a hardcoded string",
                feed.textUrls().isEmpty() && feed.apkUrls().isEmpty());
    }

    @Test
    public void malformedDocuments_areRejectedWithAPlainReason() {
        FakeReleaseFeed brokenRelease = new FakeReleaseFeed().releaseJson("not json");
        CheckResult releaseResult = new UpdateChecker(ReleaseFixtures.contract(), 41,
                brokenRelease).check();
        assertEquals(REJECTED, releaseResult.status());
        assertEquals(MALFORMED_RELEASE, releaseResult.reason());

        FakeReleaseFeed brokenManifest = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson("{\"versionCode\":\"not-a-number\"}");
        CheckResult manifestResult = new UpdateChecker(ReleaseFixtures.contract(), 41,
                brokenManifest).check();
        assertEquals(REJECTED, manifestResult.status());
        assertEquals(MALFORMED_MANIFEST, manifestResult.reason());
    }

    @Test
    public void transportFailures_areErrorsNotRejectionsAndNeverOfferAnInstall() {
        FakeReleaseFeed offline = new FakeReleaseFeed().failRelease(ReleaseFixtures.offline());
        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 41, offline).check();
        assertEquals(ERROR, result.status());
        assertEquals(TRANSPORT_ERROR, result.reason());
        assertFalse(result.installMayBeOffered());
        assertEquals("offline", result.detail());

        FakeReleaseFeed apkOffline = verifiedFeed(42, 41).failApk(ReleaseFixtures.offline());
        CheckResult apkResult = new UpdateChecker(ReleaseFixtures.contract(), 41,
                apkOffline).check();
        assertEquals(ERROR, apkResult.status());
    }

    @Test
    public void onlyThreeDeclaredReadsAreMade_noAudioMetadataOrTelemetryIsSent() {
        FakeReleaseFeed feed = verifiedFeed(42, 41);
        new UpdateChecker(ReleaseFixtures.contract(), 41, feed).check();

        assertEquals("one release document read", 1, feed.releaseCalls());
        assertEquals(Arrays.asList(ReleaseFixtures.MANIFEST_URL), feed.textUrls());
        assertEquals(Arrays.asList(ReleaseFixtures.APK_URL), feed.apkUrls());
        // The ReleaseFeed interface has no upload/write method, so no payload can be sent.
        assertEquals(0, ReleaseFeed.class.getDeclaredMethods().length - 3);
    }

    @Test
    public void betaReleaseArray_picksNewestNonDraftUnifiedReleaseAndVerifiesDigest() {
        byte[] apk = ReleaseFixtures.apk();
        String arrayJson = "["
                + "{\"tag_name\":\"latest-main\",\"draft\":false,\"prerelease\":false,\"assets\":[]},"
                + "{\"tag_name\":\"v0.0.12-beta.1\",\"draft\":true,\"prerelease\":true,\"assets\":[]},"
                + "{\"tag_name\":\"v0.0.9\",\"draft\":false,\"prerelease\":false,\"assets\":[]},"
                + "{\"tag_name\":\"v0.0.10-beta.2\",\"draft\":false,\"prerelease\":true,\"assets\":["
                + "{\"name\":\"version.json\",\"browser_download_url\":\"" + ReleaseFixtures.MANIFEST_URL + "\"},"
                + "{\"name\":\"lifelog-release.apk\",\"browser_download_url\":\"" + ReleaseFixtures.APK_URL + "\"}"
                + "]},"
                + "{\"tag_name\":\"v0.0.10-beta.1\",\"draft\":false,\"prerelease\":true,\"assets\":[]}"
                + "]";
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(arrayJson)
                .manifestJson(ReleaseFixtures.manifest(100010,
                        ReleaseFixtures.sha256(apk), "lifelog-release.apk"))
                .apk(apk);

        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 100009, feed).check();

        assertEquals(UPDATE_AVAILABLE, result.status());
        assertEquals(100010, result.remoteVersionCode());
        assertTrue(result.installMayBeOffered());
    }

    @Test
    public void emptyOrDraftOnlyReleaseArray_reportsNoUpdate() {
        String onlyDrafts = "[{\"tag_name\":\"v0.0.10-beta.1\",\"draft\":true,\"prerelease\":true,\"assets\":[]}]";
        FakeReleaseFeed feed = new FakeReleaseFeed().releaseJson(onlyDrafts);

        CheckResult result = new UpdateChecker(ReleaseFixtures.contract(), 100009, feed).check();

        assertEquals(CheckResult.Status.NO_UPDATE, result.status());
        assertFalse(result.installMayBeOffered());
        assertTrue(feed.textUrls().isEmpty() && feed.apkUrls().isEmpty());
    }
}
