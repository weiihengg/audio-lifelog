package com.audio.lifelog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.InputStream;
import java.util.Properties;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * PURE JVM packaging check on AGP's real merged manifest, the same classpath resource ticket 02
 * already uses. A test-only receiver or a missing boot permission fails here, not on a device.
 */
public class BootReceiverManifestTest {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String RECEIVER_NAME = "com.audio.lifelog.BootAndRestartReceiver";

    private static boolean isBootReceiverName(String name) {
        // The source manifest uses a relative name; AGP's merged manifest fully qualifies it.
        return RECEIVER_NAME.equals(name) || ".BootAndRestartReceiver".equals(name);
    }

    @Test
    public void mergedManifest_declaresTheBootReceiverAndOnlyTheRequiredBootPermission()
            throws Exception {
        Properties config = new Properties();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(
                "com/android/tools/test_config.properties")) {
            assertNotNull("AGP test config must be on the classpath", in);
            config.load(in);
        }
        String manifestPath = config.getProperty("android_merged_manifest");
        assertNotNull(manifestPath);
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder().parse(new File(manifestPath));

        NodeList receivers = document.getElementsByTagName("receiver");
        Element bootReceiver = null;
        for (int i = 0; i < receivers.getLength(); i++) {
            Element candidate = (Element) receivers.item(i);
            if (isBootReceiverName(candidate.getAttributeNS(ANDROID_NS, "name"))) {
                bootReceiver = candidate;
                break;
            }
        }
        assertNotNull("a production receiver must be packaged in app/src/main", bootReceiver);

        boolean bootAction = false;
        NodeList actions = bootReceiver.getElementsByTagName("action");
        for (int i = 0; i < actions.getLength(); i++) {
            if ("android.intent.action.BOOT_COMPLETED".equals(
                    ((Element) actions.item(i)).getAttributeNS(ANDROID_NS, "name"))) {
                bootAction = true;
            }
        }
        assertTrue("the receiver must listen for the platform boot event", bootAction);

        NodeList permissions = document.getElementsByTagName("uses-permission");
        boolean receiveBoot = false;
        for (int i = 0; i < permissions.getLength(); i++) {
            String name = ((Element) permissions.item(i)).getAttributeNS(ANDROID_NS, "name");
            receiveBoot |= "android.permission.RECEIVE_BOOT_COMPLETED".equals(name);
            assertFalse("the task-6 call-state decision stays a human decision",
                    "android.permission.READ_PHONE_STATE".equals(name));
            assertFalse("no cloud/telemetry transport may be declared",
                    "android.permission.INTERNET".equals(name));
        }
        assertTrue("BOOT_COMPLETED needs its normal platform permission", receiveBoot);
        assertEquals("exactly one boot receiver declaration", 1, bootReceivers(receivers));
    }

    private static int bootReceivers(NodeList receivers) {
        int count = 0;
        for (int i = 0; i < receivers.getLength(); i++) {
            if (isBootReceiverName(
                    ((Element) receivers.item(i)).getAttributeNS(ANDROID_NS, "name"))) {
                count++;
            }
        }
        return count;
    }
}
