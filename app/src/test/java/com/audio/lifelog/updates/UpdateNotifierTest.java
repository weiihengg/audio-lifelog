package com.audio.lifelog.updates;

import static com.audio.lifelog.updates.CheckResult.Reason.APK_NAME_MISMATCH;
import static com.audio.lifelog.updates.CheckResult.Reason.DIGEST_MISMATCH;
import static com.audio.lifelog.updates.CheckResult.Reason.REMOTE_NOT_NEWER;
import static com.audio.lifelog.updates.CheckResult.Reason.TRANSPORT_ERROR;
import static com.audio.lifelog.updates.CheckResult.Status.ERROR;
import static com.audio.lifelog.updates.CheckResult.Status.NO_UPDATE;
import static com.audio.lifelog.updates.CheckResult.Status.REJECTED;
import static com.audio.lifelog.updates.CheckResult.Status.UPDATE_AVAILABLE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Pure JVM tests of the plain-language notification policy at the UpdateNotifier seam. */
public class UpdateNotifierTest {

    private static final class Recorder implements UpdateMessageSink {
        final List<String> titles = new ArrayList<>();
        final List<String> messages = new ArrayList<>();
        final List<CheckResult> offers = new ArrayList<>();

        @Override
        public void show(String title, String message) {
            titles.add(title);
            messages.add(message);
        }

        @Override
        public void offerInstall(CheckResult result, String title, String message) {
            offers.add(result);
            titles.add(title);
            messages.add(message);
        }
    }

    @Test
    public void launchError_isSilent() {
        Recorder sink = new Recorder();
        new UpdateNotifier(sink).notify(
                CheckResult.error(TRANSPORT_ERROR, "offline"), false);

        assertTrue(sink.titles.isEmpty());
        assertTrue(sink.messages.isEmpty());
    }

    @Test
    public void manualError_isReportedPlainly() {
        Recorder sink = new Recorder();
        new UpdateNotifier(sink).notify(
                CheckResult.error(TRANSPORT_ERROR, "offline"), true);

        assertEquals(1, sink.titles.size());
        assertTrue(sink.messages.get(0).contains("offline"));
        assertTrue(sink.messages.get(0).toLowerCase().contains("could not check"));
    }

    @Test
    public void verifiedUpdate_isOfferedOnLaunchAndOnManualCheck() {
        Recorder launch = new Recorder();
        new UpdateNotifier(launch).notify(
                CheckResult.available(42, "lifelog-release.apk"), false);
        assertEquals(1, launch.titles.size());
        assertTrue(launch.messages.get(0).contains("42"));
        assertTrue(launch.messages.get(0).toLowerCase().contains("verified"));

        Recorder manual = new Recorder();
        new UpdateNotifier(manual).notify(
                CheckResult.available(42, "lifelog-release.apk"), true);
        assertEquals(1, manual.titles.size());
    }

    @Test
    public void noUpdate_launchIsSilent_manualSaysLatest() {
        Recorder launch = new Recorder();
        new UpdateNotifier(launch).notify(CheckResult.noUpdate(41), false);
        assertTrue(launch.titles.isEmpty());

        Recorder manual = new Recorder();
        new UpdateNotifier(manual).notify(CheckResult.noUpdate(41), true);
        assertEquals(1, manual.titles.size());
        assertTrue(manual.messages.get(0).toLowerCase().contains("latest"));
    }

    @Test
    public void rejectedUpdate_launchIsSilent_manualNamesTheReason() {
        CheckResult rejected = CheckResult.rejected(REMOTE_NOT_NEWER, 41, "");
        Recorder launch = new Recorder();
        new UpdateNotifier(launch).notify(rejected, false);
        assertTrue(launch.titles.isEmpty());

        Recorder manual = new Recorder();
        new UpdateNotifier(manual).notify(rejected, true);
        assertEquals(1, manual.titles.size());
        assertTrue(manual.messages.get(0).toLowerCase().contains("newer"));

        Recorder digest = new Recorder();
        new UpdateNotifier(digest).notify(
                CheckResult.rejected(DIGEST_MISMATCH, 42, "lifelog-release.apk"), true);
        assertTrue(digest.messages.get(0).toLowerCase().contains("fingerprint"));

        Recorder name = new Recorder();
        new UpdateNotifier(name).notify(
                CheckResult.rejected(APK_NAME_MISMATCH, 42, "other.apk"), true);
        assertTrue(name.messages.get(0).toLowerCase().contains("name"));
    }

    @Test
    public void noMessageEverRequestsInstallPermission() {
        Recorder sink = new Recorder();
        new UpdateNotifier(sink).notify(
                CheckResult.available(42, "lifelog-release.apk"), true);
        String combined = sink.titles.get(0) + " " + sink.messages.get(0);
        assertTrue(!combined.toLowerCase().contains("permission"));
    }

    @Test
    public void onlyAVerifiedResultOffersAnInstall_andCarriesThatExactResult() {
        CheckResult verified = CheckResult.available(42, "lifelog-release.apk");
        Recorder sink = new Recorder();
        new UpdateNotifier(sink).notify(verified, false);
        assertEquals(1, sink.offers.size());
        assertEquals("installMayBeOffered", verified.installMayBeOffered(),
                sink.offers.get(0).installMayBeOffered());
        assertEquals(42, sink.offers.get(0).remoteVersionCode());
        assertTrue(sink.messages.get(0).toLowerCase().contains("verified"));

        Recorder other = new Recorder();
        new UpdateNotifier(other).notify(CheckResult.rejected(DIGEST_MISMATCH, 42,
                "lifelog-release.apk"), true);
        new UpdateNotifier(other).notify(CheckResult.noUpdate(41), true);
        new UpdateNotifier(other).notify(CheckResult.error(TRANSPORT_ERROR, "offline"), true);
        assertTrue("no unverified result may offer an install", other.offers.isEmpty());
    }
}
