package com.audio.lifelog.updates;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure JVM tests at the public install-handoff seam. Fakes observe exactly what the handoff emits;
 * no Android framework type is touched and no install is performed. The real Intent and content
 * provider are observed separately in AndroidInstallHandoffTest and labelled as framework
 * observation, not device evidence.
 */
public class ApkInstallHandoffTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static final CheckResult AVAILABLE = CheckResult.available(42, "lifelog-release.apk");

    private static final class Gate implements InstallPermissionGate {
        boolean granted = true;
        int canCalls;
        int requestCalls;

        @Override
        public boolean canRequestInstalls() {
            canCalls++;
            return granted;
        }

        @Override
        public void requestInstallPermission() {
            requestCalls++;
        }
    }

    private static final class Launcher implements InstallIntentLauncher {
        final List<InstallIntentSpec> emitted = new ArrayList<>();

        @Override
        public void launch(InstallIntentSpec spec) {
            emitted.add(spec);
        }
    }

    private static final class Store implements VerifiedApkStore {
        File file;

        @Override
        public void save(int versionCode, String apkName, byte[] bytes) {
            throw new UnsupportedOperationException("the handoff never re-verifies or saves");
        }

        @Override
        public File verifiedFile(CheckResult result) {
            return file;
        }
    }

    private File apkFile() throws Exception {
        File apk = folder.newFile("verified.apk");
        java.nio.file.Files.write(apk.toPath(), ReleaseFixtures.apk());
        return apk;
    }

    @Test
    public void nothingIsTouchedBeforeAnAcceptIsHandedToThisSeam() {
        Gate gate = new Gate();
        Launcher launcher = new Launcher();
        new ApkInstallHandoff(new Store(), gate, launcher);
        assertEquals("no permission check at launch or during the update check", 0, gate.canCalls);
        assertEquals("no permission request at launch or during the update check", 0,
                gate.requestCalls);
        assertTrue(launcher.emitted.isEmpty());
    }

    @Test
    public void unverifiedResult_neverTouchesPermissionOrLauncher() throws Exception {
        Gate gate = new Gate();
        Launcher launcher = new Launcher();
        Store store = new Store();
        store.file = apkFile();
        ApkInstallHandoff handoff = new ApkInstallHandoff(store, gate, launcher);

        ApkInstallHandoff.HandoffOutcome outcome = handoff.handoff(
                CheckResult.rejected(CheckResult.Reason.DIGEST_MISMATCH, 42, "lifelog-release.apk"));

        assertEquals(ApkInstallHandoff.HandoffOutcome.NO_VERIFIED_UPDATE, outcome);
        assertEquals(0, gate.canCalls);
        assertEquals(0, gate.requestCalls);
        assertTrue(launcher.emitted.isEmpty());
    }

    @Test
    public void missingApk_neverTouchesPermissionOrLauncher() {
        Gate gate = new Gate();
        Launcher launcher = new Launcher();
        ApkInstallHandoff handoff = new ApkInstallHandoff(new Store(), gate, launcher);

        ApkInstallHandoff.HandoffOutcome outcome = handoff.handoff(AVAILABLE);

        assertEquals(ApkInstallHandoff.HandoffOutcome.APK_UNAVAILABLE, outcome);
        assertEquals(0, gate.canCalls);
        assertEquals(0, gate.requestCalls);
        assertTrue(launcher.emitted.isEmpty());
    }

    @Test
    public void verifiedApkWithPermission_emitsOneInstallRequestWithTheFileGrant()
            throws Exception {
        Gate gate = new Gate();
        Launcher launcher = new Launcher();
        Store store = new Store();
        store.file = apkFile();
        ApkInstallHandoff handoff = new ApkInstallHandoff(store, gate, launcher);

        ApkInstallHandoff.HandoffOutcome outcome = handoff.handoff(AVAILABLE);

        assertEquals(ApkInstallHandoff.HandoffOutcome.HANDED_OFF, outcome);
        assertEquals("the permission is checked only at the install moment", 1, gate.canCalls);
        assertEquals("an already-granted permission is not requested again", 0, gate.requestCalls);
        assertEquals(1, launcher.emitted.size());
        InstallIntentSpec spec = launcher.emitted.get(0);
        assertEquals("android.intent.action.INSTALL_PACKAGE", spec.action());
        assertEquals("content://com.audio.lifelog.verified-apk/update.apk", spec.contentUri());
        assertEquals("application/vnd.android.package-archive", spec.mimeType());
        assertTrue("the installer needs a read grant on the content URI",
                spec.grantReadUriPermission());
        assertTrue("the installer is launched from outside the app task", spec.newTask());
        assertSame("the exact verified file is handed over", store.file, spec.apkFile());
    }

    @Test
    public void verifiedApkWithoutPermission_requestsOnlyAtHandoffAndEmitsNothingYet()
            throws Exception {
        Gate gate = new Gate();
        gate.granted = false;
        Launcher launcher = new Launcher();
        Store store = new Store();
        store.file = apkFile();
        ApkInstallHandoff handoff = new ApkInstallHandoff(store, gate, launcher);

        assertEquals("nothing may request before the user accepts", 0, gate.requestCalls);
        ApkInstallHandoff.HandoffOutcome outcome = handoff.handoff(AVAILABLE);

        assertEquals(ApkInstallHandoff.HandoffOutcome.PERMISSION_REQUESTED, outcome);
        assertEquals(1, gate.canCalls);
        assertEquals("the install permission is requested at the moment of install", 1,
                gate.requestCalls);
        assertTrue("no install is attempted before the grant", launcher.emitted.isEmpty());

        gate.granted = true;
        assertEquals(ApkInstallHandoff.HandoffOutcome.HANDED_OFF, handoff.handoff(AVAILABLE));
        assertEquals("no second request after the grant", 1, gate.requestCalls);
        assertEquals(1, launcher.emitted.size());
    }

    @Test
    public void cancelledOrFailedHandoff_leavesTheAppUsableAndNeverMarksInstalled()
            throws Exception {
        Gate gate = new Gate();
        Launcher launcher = new Launcher();
        Store store = new Store();
        store.file = apkFile();
        ApkInstallHandoff handoff = new ApkInstallHandoff(store, gate, launcher);

        assertEquals(ApkInstallHandoff.HandoffOutcome.HANDED_OFF, handoff.handoff(AVAILABLE));
        handoff.onInstallFinished(InstallResult.CANCELLED);
        assertFalse(handoff.installed());
        assertEquals(InstallResult.CANCELLED, handoff.lastInstallResult());
        assertEquals("a cancelled handoff leaves the seam reusable",
                ApkInstallHandoff.HandoffOutcome.HANDED_OFF, handoff.handoff(AVAILABLE));

        handoff.onInstallFinished(InstallResult.FAILED);
        assertFalse(handoff.installed());
        assertEquals(InstallResult.FAILED, handoff.lastInstallResult());
        assertEquals(2, launcher.emitted.size());
    }

    @Test
    public void onlyAnOkInstallResultMarksTheUpdateInstalled() throws Exception {
        Gate gate = new Gate();
        Launcher launcher = new Launcher();
        Store store = new Store();
        store.file = apkFile();
        ApkInstallHandoff handoff = new ApkInstallHandoff(store, gate, launcher);

        assertNull(handoff.lastInstallResult());
        handoff.onInstallFinished(InstallResult.INSTALLED);
        assertTrue(handoff.installed());
        assertEquals(InstallResult.INSTALLED, handoff.lastInstallResult());
    }
}
