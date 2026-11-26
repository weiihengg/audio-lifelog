package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * JVM inspection of the configuration AGP actually packaged for the app under test. Both the
 * manifest and the security config come from build outputs, so a missing or different packaged
 * config fails the test. This is configuration evidence only: no device, socket or live
 * workstation is involved.
 */
public class ManifestCleartextTest {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    @Test
    public void packagedManifestReferencesANetworkSecurityConfigInsteadOfABlanketAttribute()
            throws Exception {
        Document manifest = readMergedManifest();
        Element application = (Element) manifest.getElementsByTagName("application").item(0);
        assertNotNull(application);

        assertEquals("@xml/network_security_config",
                application.getAttributeNS(ANDROID_NS, "networkSecurityConfig"));
        assertFalse("a blanket cleartext attribute must not replace the config resource",
                application.hasAttributeNS(ANDROID_NS, "usesCleartextTraffic"));

        Element usesSdk = (Element) manifest.getElementsByTagName("uses-sdk").item(0);
        assertEquals("34", usesSdk.getAttributeNS(ANDROID_NS, "targetSdkVersion"));
    }

    @Test
    public void packagedSecurityConfigPermitsCleartextAtTheOnlyScopeAndroidCanExpress()
            throws Exception {
        Element config = parse(packagedConfig()).getDocumentElement();
        assertEquals("network-security-config", config.getTagName());

        NodeList base = config.getElementsByTagName("base-config");
        assertEquals(1, base.getLength());
        assertEquals("true", ((Element) base.item(0)).getAttribute("cleartextTrafficPermitted"));
        // Android has no CIDR/range syntax for <domain>; no unenforceable per-domain scope is
        // claimed. The app-side policy is the real limiter (next test).
        assertEquals(0, config.getElementsByTagName("domain-config").getLength());
    }

    @Test
    public void destinationScopeIsEnforcedInCodeBecauseThePlatformCannotScopeIt() {
        assertTrue(LocalHostPolicy.isLocalDestination("192.168.1.20"));
        assertFalse(LocalHostPolicy.isLocalDestination("8.8.8.8"));
    }

    private static Document readMergedManifest() throws Exception {
        return parse(mergedManifestFile());
    }

    private static File mergedManifestFile() {
        Properties config = new Properties();
        try (InputStream in = ManifestCleartextTest.class.getClassLoader()
                .getResourceAsStream("com/android/tools/test_config.properties")) {
            assertNotNull("AGP unit-test config must be on the test classpath", in);
            config.load(in);
        } catch (Exception e) {
            throw new AssertionError("cannot read AGP unit-test config", e);
        }
        String path = config.getProperty("android_merged_manifest");
        assertNotNull("android_merged_manifest must be set by AGP", path);
        return resolve(path);
    }

    /** Gradle runs unit tests from the module dir; tolerate a project-root working dir too. */
    private static File resolve(String path) {
        File direct = new File(path);
        if (direct.isFile()) {
            return direct;
        }
        File fromProjectRoot = new File("app/" + path);
        if (fromProjectRoot.isFile()) {
            return fromProjectRoot;
        }
        return direct;
    }

    /** Locate the config in AGP's packaged resources rather than trusting the source tree. */
    private static File packagedConfig() {
        File intermediates = mergedManifestFile();
        while (intermediates != null && !"intermediates".equals(intermediates.getName())) {
            intermediates = intermediates.getParentFile();
        }
        assertNotNull("cannot locate AGP build intermediates", intermediates);
        File packagedRes = new File(intermediates, "packaged_res/debug");
        assertTrue("packaged resources not built: " + packagedRes, packagedRes.isDirectory());

        List<File> found = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(packagedRes.toPath())) {
            paths.filter(path -> path.getFileName().toString().equals("network_security_config.xml"))
                    .forEach(path -> found.add(path.toFile()));
        } catch (Exception e) {
            throw new AssertionError("cannot scan packaged resources", e);
        }
        assertEquals("exactly one packaged security config", 1, found.size());
        return found.get(0);
    }

    private static Document parse(File file) throws Exception {
        assertTrue("missing configuration artifact: " + file, file.isFile());
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (InputStream in = new FileInputStream(file)) {
            return factory.newDocumentBuilder().parse(in);
        }
    }
}
