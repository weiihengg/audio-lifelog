package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

public class PairingQrPayloadTest {
    private static final String VALID_PIN =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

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
    public void parsesEscapedSlashesAndNormalizesUppercaseCertPin() {
        PairingQrPayload payload = PairingQrPayload.parse(
                "{\"url\":\"https:\\/\\/100.64.12.34:8765\",\"token\":\"tok-1\",\"cert_sha256\":\""
                        + VALID_PIN.toUpperCase(java.util.Locale.ROOT) + "\"}");
        assertEquals("https", payload.address().scheme());
        assertEquals(VALID_PIN, payload.certSha256());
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

    @Test
    public void rejectsDuplicateKeysTrailingGarbageAndNestedStructures() {
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"http://100.64.0.1:8765\",\"url\":\"http://evil.com:8765\",\"token\":\"tok\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"http://100.64.0.1:8765\",\"token\":\"tok\"} garbage"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"http://100.64.0.1:8765\",\"token\":\"tok\",\"extra\":{\"a\":\"b\"}}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"http://100.64.0.1:8765\",\"token\":12345}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"http://100.64.0.1:8765\",\"token\":\"tok\", broken}"));
    }

    @Test
    public void rejectsEmptyOrInjectedTokenEvenOverHttp() {
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"http://100.64.0.1:8765\",\"token\":\"\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"http://100.64.0.1:8765\",\"token\":\"   \"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"http://100.64.0.1:8765\",\"token\":\"tok\\r\\nX-Evil: 1\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"http://100.64.0.1:8765\",\"token\":\"has space\"}"));
    }

    @Test
    public void rejectsUrlSmugglingAndMissingScheme() {
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"https://100.64.0.1:8765@evil.example\",\"token\":\"tok\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"https://100.64.0.1:8765?redirect=evil\",\"token\":\"tok\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"https://100.64.0.1:8765#frag\",\"token\":\"tok\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"https://100.64.0.1:8765/upload\",\"token\":\"tok\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse("{\"url\":\"100.64.0.1:8765\",\"token\":\"tok\"}"));
    }

    @Test
    public void rejectsInvalidCertPinAndOversizedPayload() {
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"https://100.64.0.1:8765\",\"token\":\"tok\",\"cert_sha256\":\"deadbeef\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"https://100.64.0.1:8765\",\"token\":\"tok\",\"cert_sha256\":\""
                                + "z".repeat(64) + "\"}"));
        String hugeToken = "a".repeat(PairingQrPayload.MAX_PAYLOAD_LENGTH + 1);
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"https://100.64.0.1:8765\",\"token\":\"" + hugeToken + "\"}"));
    }

    @Test
    public void rejectsUnpairedSurrogatesLeadingControlCharsNonAsciiTokenAndLeadingZeroIp() {
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"https://100.64.0.1:8765\",\"token\":\"abc\\uD800\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "\u0000{\"url\":\"https://100.64.0.1:8765\",\"token\":\"tok\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"https://100.64.0.1:8765\",\"token\":\"tok\\u202E\"}"));
        assertThrows(IllegalArgumentException.class, () ->
                PairingQrPayload.parse(
                        "{\"url\":\"http://100.064.000.001:8765\",\"token\":\"tok\"}"));
    }
}
