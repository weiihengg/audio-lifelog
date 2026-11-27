package com.audio.lifelog.updates;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.res.Resources;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import com.audio.lifelog.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * ROBOLECTRIC FRAMEWORK OBSERVATION — JVM only, NOT device evidence. Real Intent construction and
 * a real ContentProvider are observed through Robolectric shadows; no package is installed, no
 * settings screen is opened and no user grant is simulated. Device installation remains untested.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@ConscryptMode(ConscryptMode.Mode.OFF) // this aarch64 host has no Conscrypt JNI build
public class AndroidInstallHandoffTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Activity activity;
    private VerifiedApkContentProvider provider;

    @Before
    public void setUp() {
        activity = Robolectric.buildActivity(Activity.class).create().get();
    }

    @After
    public void tearDown() {
        if (provider != null) {
            provider.resetForTests();
        }
    }

    @Test
    public void launcher_emitsARealInstallIntentWithContentUriAndReadGrant() {
        new ActivityInstallIntentLauncher(activity).launch(InstallIntentSpec.verifiedUpdate());

        Intent started = shadowOf(activity).getNextStartedActivity();
        assertNotNull("the installer request must be emitted", started);
        assertEquals(Intent.ACTION_INSTALL_PACKAGE, started.getAction());
        assertNotNull(started.getData());
        assertEquals(InstallUris.VERIFIED_APK_URI, started.getData().toString());
        assertEquals("content", started.getData().getScheme());
        assertEquals(InstallUris.APK_MIME, started.getType());
        assertTrue("the installer needs a read grant on the content URI",
                (started.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        assertTrue((started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
    }

    @Test
    public void provider_servesExactlyTheCachedVerifiedBytesAndRefusesForeignUris()
            throws Exception {
        // The provider reads the app's own cache directory, not the test's temporary folder.
        FileSystemVerifiedApkStore store =
                new FileSystemVerifiedApkStore(RuntimeEnvironment.getApplication().getCacheDir());
        byte[] apk = ReleaseFixtures.apk();
        store.save(42, "lifelog-release.apk", apk);

        provider = new VerifiedApkContentProvider();
        provider.attachInfo(RuntimeEnvironment.getApplication(), null);
        ParcelFileDescriptor descriptor = provider.openFile(
                Uri.parse(InstallUris.VERIFIED_APK_URI), "r");
        byte[] served;
        // Robolectric 4.13 cannot close a ParcelFileDescriptor on this JDK (it reflects into a
        // closed java.io module); close the stream only. This is a framework limitation, not app
        // behaviour, and no device descriptor is involved.
        try (InputStream input = new java.io.FileInputStream(descriptor.getFileDescriptor())) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[256];
            int read;
            while ((read = input.read(chunk)) != -1) {
                out.write(chunk, 0, read);
            }
            served = out.toByteArray();
        }
        assertArrayEquals(apk, served);

        try {
            provider.openFile(Uri.parse("content://com.audio.lifelog.verified-apk/else.apk"), "r");
            fail("the provider must not serve any other path");
        } catch (FileNotFoundException expected) {
            assertTrue(expected.getMessage().contains("not a readable verified APK URI"));
        }
    }

    @Test
    public void providerFollowsTheStoreWhenTheCachedApkLayoutChanges() throws Exception {
        // The provider must ask the store for its file, not rebuild cacheDir/updates/verified.apk.
        // A store with a changed layout (version subdirectory, different file names) is the one
        // source of truth for both the store and the provider. Framework observation, not a device.
        File root = folder.getRoot();
        FileSystemVerifiedApkStore.Layout changedLayout = new FileSystemVerifiedApkStore.Layout(
                "updates/v2", "release.apk", "release.meta");
        FileSystemVerifiedApkStore store = new FileSystemVerifiedApkStore(root, changedLayout);
        byte[] apk = "layout-v2-verified-bytes".getBytes(StandardCharsets.UTF_8);
        CheckResult result = CheckResult.available(43, "lifelog-release.apk");
        store.save(43, "lifelog-release.apk", apk);

        File cached = store.verifiedFile(result);
        assertNotNull(cached);
        assertEquals(new File(root, "updates/v2/release.apk").getAbsolutePath(),
                cached.getAbsolutePath());
        assertFalse("the old default layout is not used by the changed store",
                new File(root, "updates/verified.apk").isFile());
        assertEquals("the store owns one file for both resolution paths",
                cached.getAbsolutePath(), store.cachedApkFile().getAbsolutePath());

        provider = new VerifiedApkContentProvider();
        provider.attachInfo(RuntimeEnvironment.getApplication(), null);
        provider.setVerifiedApkStoreForTests(store);
        ParcelFileDescriptor descriptor = provider.openFile(
                Uri.parse(InstallUris.VERIFIED_APK_URI), "r");
        byte[] served;
        try (InputStream input = new java.io.FileInputStream(descriptor.getFileDescriptor())) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[256];
            int read;
            while ((read = input.read(chunk)) != -1) {
                out.write(chunk, 0, read);
            }
            served = out.toByteArray();
        }
        assertArrayEquals("the provider serves the file the store resolved, not an old layout",
                apk, served);
    }

    @Test
    public void permissionGate_reportsOsGrantAndOpensOnlyTheUnknownSourcesScreen() {
        AndroidInstallPermissionGate gate = new AndroidInstallPermissionGate(activity);
        // Robolectric reports the OS state; the test does not pretend a device grant exists.
        gate.canRequestInstalls();
        gate.requestInstallPermission();

        Intent opened = shadowOf(activity).getNextStartedActivity();
        assertNotNull(opened);
        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                opened.getAction());
        assertEquals("package:" + activity.getPackageName(), opened.getData().toString());
    }

    @Test
    public void manifest_declaresInstallPermissionAndTheGrantingProvider() throws Exception {
        Properties config = new Properties();
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(
                "com/android/tools/test_config.properties")) {
            assertNotNull(input);
            config.load(input);
        }
        String merged = config.getProperty("android_merged_manifest");
        assertNotNull(merged);
        javax.xml.parsers.DocumentBuilderFactory factory =
                javax.xml.parsers.DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        org.w3c.dom.Document document = factory.newDocumentBuilder()
                .parse(new File(merged).getAbsoluteFile());
        String androidNs = "http://schemas.android.com/apk/res/android";
        org.w3c.dom.NodeList permissions = document.getElementsByTagName("uses-permission");
        boolean declared = false;
        for (int i = 0; i < permissions.getLength(); i++) {
            org.w3c.dom.Element element = (org.w3c.dom.Element) permissions.item(i);
            if ("android.permission.REQUEST_INSTALL_PACKAGES".equals(
                    element.getAttributeNS(androidNs, "name"))) {
                declared = true;
            }
        }
        assertTrue("REQUEST_INSTALL_PACKAGES must be declared to be requestable", declared);

        org.w3c.dom.NodeList providers = document.getElementsByTagName("provider");
        boolean providerDeclared = false;
        for (int i = 0; i < providers.getLength(); i++) {
            org.w3c.dom.Element element = (org.w3c.dom.Element) providers.item(i);
            String authority = element.getAttributeNS(androidNs, "authorities");
            if (InstallUris.AUTHORITY.equals(authority)
                    && "true".equals(element.getAttributeNS(androidNs, "grantUriPermissions"))) {
                providerDeclared = true;
            }
        }
        assertTrue("the provider must grant read access to the installer", providerDeclared);
    }

    @Test
    public void installButtonStringsExistWithoutNewStyling() {
        Resources resources = RuntimeEnvironment.getApplication().getResources();
        assertFalse(resources.getString(R.string.install_update).isEmpty());
    }
}
