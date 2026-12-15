package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

public class PairingQrPayloadTest {
    @Test
    public void parsesValidTailscalePayload() {
        PairingQrPayload payload = PairingQrPayload.parse(
                "{\"url\":\"http://100.64.12.34:8765\",\"token\":\"secret-token-123\"}");
        assertEquals("http", payload.address().scheme());
        assertEquals("100.64.12.34", payload.address().host());
        assertEquals(8765, payload.address().port());
        assertEquals("secret-token-123", payload.token());
    }

    @Test
    public void parsesValidHttpsPayloadWithToken() {
        PairingQrPayload payload = PairingQrPayload.parse(
                "{\"url\":\"https://lifelog.example.com:8443\",\"token\":\"tok-xyz\"}");
        assertEquals("https", payload.address().scheme());
        assertEquals("lifelog.example.com", payload.address().host());
        assertEquals(8443, payload.address().port());
        assertEquals("tok-xyz", payload.token());
    }

    @Test
    public void rejectsPublicHttpAndHttpsWithoutTokenAndMalformedJson() {
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"http://example.com:8765\",\"token\":\"tok\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"https://example.com:443\",\"token\":\"\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("not-json"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"token\":\"only-token\"}"));
    }
}
