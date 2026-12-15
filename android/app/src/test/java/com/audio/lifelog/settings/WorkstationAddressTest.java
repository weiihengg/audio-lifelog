package com.audio.lifelog.settings;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

public class WorkstationAddressTest {
    @Test
    public void parsesHostPortWithoutSchemeAsHttp() {
        WorkstationAddress addr = WorkstationAddress.parse("100.64.10.5:8765");
        assertFalse(addr.autoMdns());
        assertEquals("http", addr.scheme());
        assertEquals("100.64.10.5", addr.host());
        assertEquals(8765, addr.port());
    }

    @Test
    public void parsesHttpsWithDefaultPort443() {
        WorkstationAddress addr = WorkstationAddress.parse("https://workstation.example.com");
        assertEquals("https", addr.scheme());
        assertEquals("workstation.example.com", addr.host());
        assertEquals(443, addr.port());
    }

    @Test
    public void parsesPairingQrJson() {
        WorkstationAddress.PairingPayload payload = WorkstationAddress.parsePairingQr(
                "{\"url\":\"http://my-mac.ts.net:8765\",\"token\":\"tok-123\"}");
        assertEquals("http", payload.address.scheme());
        assertEquals("my-mac.ts.net", payload.address.host());
        assertEquals(8765, payload.address.port());
        assertEquals("tok-123", payload.token);
    }

    @Test
    public void rejectsIncompletePairingQr() {
        assertThrows(IllegalArgumentException.class,
                () -> WorkstationAddress.parsePairingQr("{\"url\":\"http://100.64.0.1:8765\"}"));
    }
}
