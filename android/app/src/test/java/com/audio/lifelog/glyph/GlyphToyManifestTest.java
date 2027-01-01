package com.audio.lifelog.glyph;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Verifies the exact {@code Nothing-Developer-Programme/GlyphMatrix-Developer-Kit}
 * AndroidManifest contract so Audio-Lifelog remains discoverable in
 * Settings → Glyph Interface → Glyph Toys / Always-on Glyph Toy.
 */
public class GlyphToyManifestTest {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    @Test
    public void glyphToyServiceMatchesOfficialNothingManifestContract() throws Exception {
        File manifest = new File("src/main/AndroidManifest.xml");
        assertTrue("Expected AndroidManifest.xml at " + manifest.getAbsolutePath(), manifest.isFile());

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document doc = factory.newDocumentBuilder().parse(manifest);

        NodeList services = doc.getElementsByTagName("service");
        Element toyService = null;
        for (int i = 0; i < services.getLength(); i++) {
            Element el = (Element) services.item(i);
            if (".glyph.LifelogGlyphToyService".equals(el.getAttributeNS(ANDROID_NS, "name"))) {
                toyService = el;
                break;
            }
        }
        assertNotNull("LifelogGlyphToyService must be declared in AndroidManifest.xml", toyService);
        assertEquals("true", toyService.getAttributeNS(ANDROID_NS, "exported"));
        assertFalse(
                "Do not gate the toy service with android:permission (blocks Nothing OS discovery)",
                toyService.hasAttributeNS(ANDROID_NS, "permission"));

        boolean hasOfficialAction = false;
        NodeList actions = toyService.getElementsByTagName("action");
        for (int i = 0; i < actions.getLength(); i++) {
            Element action = (Element) actions.item(i);
            if ("com.nothing.glyph.TOY".equals(action.getAttributeNS(ANDROID_NS, "name"))) {
                hasOfficialAction = true;
            }
        }
        assertTrue("Intent filter must declare exact action com.nothing.glyph.TOY", hasOfficialAction);

        Map<String, Element> meta = new HashMap<>();
        NodeList metaNodes = toyService.getElementsByTagName("meta-data");
        for (int i = 0; i < metaNodes.getLength(); i++) {
            Element m = (Element) metaNodes.item(i);
            meta.put(m.getAttributeNS(ANDROID_NS, "name"), m);
        }

        assertNotNull(meta.get("com.nothing.glyph.toy.name"));
        assertTrue(
                "com.nothing.glyph.toy.name must use android:resource",
                meta.get("com.nothing.glyph.toy.name").hasAttributeNS(ANDROID_NS, "resource"));
        assertNotNull(meta.get("com.nothing.glyph.toy.summary"));
        assertTrue(
                "com.nothing.glyph.toy.summary must use android:resource",
                meta.get("com.nothing.glyph.toy.summary").hasAttributeNS(ANDROID_NS, "resource"));
        assertNotNull(meta.get("com.nothing.glyph.toy.image"));
        assertTrue(
                "com.nothing.glyph.toy.image must use android:resource",
                meta.get("com.nothing.glyph.toy.image").hasAttributeNS(ANDROID_NS, "resource"));
        assertEquals("1", meta.get("com.nothing.glyph.toy.aod_support").getAttributeNS(ANDROID_NS, "value"));
        assertEquals("1", meta.get("com.nothing.glyph.toy.longpress").getAttributeNS(ANDROID_NS, "value"));
    }
}
