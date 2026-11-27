package com.audio.lifelog.updates;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.Button;

import com.audio.lifelog.R;
import com.audio.lifelog.settings.SettingsActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowAlertDialog;

import java.io.File;
import java.nio.file.Files;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Real SettingsActivity widgets
 * and a real AlertDialog are driven; the install handoff is injected as a fake at the public seam.
 * No install permission is requested and no APK is installed.
 */
@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
public class InstallOfferUiTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static final class GrantedGate implements InstallPermissionGate {
        boolean granted = true;
        int requests;

        @Override
        public boolean canRequestInstalls() {
            return granted;
        }

        @Override
        public void requestInstallPermission() {
            requests++;
        }
    }

    private static final class FixedStore implements VerifiedApkStore {
        private final File apk;

        FixedStore(File apk) {
            this.apk = apk;
        }

        @Override
        public void save(int versionCode, String apkName, byte[] bytes) {
            throw new UnsupportedOperationException("the handoff never re-verifies");
        }

        @Override
        public File verifiedFile(CheckResult result) {
            return apk;
        }
    }

    @Before
    public void setUp() {
        System.clearProperty(LaunchUpdateCheck.PROPERTY_DISABLE);
    }

    @After
    public void tearDown() {
        System.setProperty(LaunchUpdateCheck.PROPERTY_DISABLE, "true");
        LaunchUpdateCheck.resetForTests();
    }

    @Test
    public void theCheckPathNeverHandsOff_onlyTheAcceptSeamDoes() throws Exception {
        byte[] apkBytes = ReleaseFixtures.apk();
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(999,
                        ReleaseFixtures.sha256(apkBytes), "lifelog-release.apk"))
                .apk(apkBytes);
        LaunchUpdateCheck.setFeedFactoryForTests(context -> feed);
        LaunchUpdateCheck.setBackgroundExecutorForTests(Runnable::run);
        File apk = folder.newFile("verified.apk");
        Files.write(apk.toPath(), apkBytes);
        RecordingInstallLauncher launcher = new RecordingInstallLauncher();
        LaunchUpdateCheck.setInstallHandoffForTests(
                new ApkInstallHandoff(new FixedStore(apk), new GrantedGate(), launcher));

        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        ((Button) activity.findViewById(R.id.check_updates_button)).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();

        assertEquals("checking for updates must not emit an install", 0, launcher.emitted().size());
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("a verified update is offered", dialog);
        Button install = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        assertNotNull("the offer has an explicit accept action", install);
        assertEquals("Install", install.getText().toString());

        // Robolectric does not dispatch AlertDialog button listeners on this host; call the public
        // accept seam the button is wired to and observe the handoff, without claiming a UI click.
        LaunchUpdateCheck.acceptVerifiedUpdate(activity,
                CheckResult.available(999, "lifelog-release.apk"));
        assertEquals("only an accepted verified result hands off", 1, launcher.emitted().size());
    }

    @Test
    public void aDisabledFeatureCannotHandOffEvenWhenGivenAVerifiedResult() throws Exception {
        File apk = folder.newFile("verified.apk");
        Files.write(apk.toPath(), ReleaseFixtures.apk());
        RecordingInstallLauncher launcher = new RecordingInstallLauncher();
        LaunchUpdateCheck.setInstallHandoffForTests(
                new ApkInstallHandoff(new FixedStore(apk), new GrantedGate(), launcher));
        System.setProperty(LaunchUpdateCheck.PROPERTY_DISABLE, "true");

        LaunchUpdateCheck.acceptVerifiedUpdate(
                Robolectric.buildActivity(Activity.class).create().get(),
                CheckResult.available(999, "lifelog-release.apk"));

        assertTrue("a disabled feature never reaches the installer", launcher.emitted().isEmpty());
    }

    @Test
    public void acceptedHandoffResumesAfterThePermissionIsGranted() throws Exception {
        File apk = folder.newFile("verified.apk");
        Files.write(apk.toPath(), ReleaseFixtures.apk());
        RecordingInstallLauncher launcher = new RecordingInstallLauncher();
        GrantedGate gate = new GrantedGate();
        gate.granted = false;
        LaunchUpdateCheck.setInstallHandoffForTests(
                new ApkInstallHandoff(new FixedStore(apk), gate, launcher));
        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();

        LaunchUpdateCheck.acceptVerifiedUpdate(activity,
                CheckResult.available(999, "lifelog-release.apk"));
        assertEquals("the install permission is requested only at this accept", 1, gate.requests);
        assertTrue("no install before the grant", launcher.emitted().isEmpty());

        gate.granted = true;
        LaunchUpdateCheck.retryPendingInstall(activity);
        assertEquals("the accepted handoff completes after the grant", 1, launcher.emitted().size());
        assertEquals("the settings screen is not reopened", 1, gate.requests);

        LaunchUpdateCheck.retryPendingInstall(activity);
        assertEquals("a completed handoff is not repeated", 1, launcher.emitted().size());
    }

    @Test
    public void theCheckPathDoesNotAskForInstallPermission() {
        byte[] apk = ReleaseFixtures.apk();
        FakeReleaseFeed feed = new FakeReleaseFeed()
                .releaseJson(ReleaseFixtures.releaseJson())
                .manifestJson(ReleaseFixtures.manifest(999,
                        ReleaseFixtures.sha256(apk), "lifelog-release.apk"))
                .apk(apk);
        LaunchUpdateCheck.setFeedFactoryForTests(context -> feed);
        LaunchUpdateCheck.setBackgroundExecutorForTests(Runnable::run);

        Activity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
        ((Button) activity.findViewById(R.id.check_updates_button)).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();

        assertFalse(shadowOf(activity).getLastRequestedPermission() != null
                && java.util.Arrays.asList(
                        shadowOf(activity).getLastRequestedPermission().requestedPermissions)
                        .contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES));
    }
}
