package com.audio.lifelog.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

public class WorkstationAddressTest {
    @Test
    public void parseAcceptsTailscaleIpWithAndWithoutScheme() {
        WorkstationAddress bare = WorkstationAddress.parse("100.64.12.34:8765");
        assertFalse(bare.autoMdns());
        assertEquals("http", bare.scheme());
        assertEquals("100.64.12.34", bare.host());
        assertEquals(8765, bare.port());

        WorkstationAddress explicit = WorkstationAddress.parse("http://100.101.2.3:9000");
        assertEquals("http", explicit.scheme());
        assertEquals("100.101.2.3", explicit.host());
        assertEquals(9000, explicit.port());
    }

    @Test
    public void parseAcceptsMagicDnsAndHttpsWithDefaultOrExplicitPort() {
        WorkstationAddress magicDns = WorkstationAddress.parse("mac-studio.tail1234.ts.net:8765");
        assertEquals("http", magicDns.scheme());
        assertEquals("mac-studio.tail1234.ts.net", magicDns.host());
        assertEquals(8765, magicDns.port());

        WorkstationAddress httpsExplicit = WorkstationAddress.parse("https://lifelog.example.com:8443");
        assertEquals("https", httpsExplicit.scheme());
        assertEquals("lifelog.example.com", httpsExplicit.host());
        assertEquals(8443, httpsExplicit.port());

        WorkstationAddress httpsDefaultPort = WorkstationAddress.parse("https://lifelog.example.com");
        assertEquals("https", httpsDefaultPort.scheme());
        assertEquals("lifelog.example.com", httpsDefaultPort.host());
        assertEquals(443, httpsDefaultPort.port());
    }

    @Test
    public void parseRejectsInvalidSchemesBlankInputAndBadPorts() {
        assertThrows(IllegalArgumentException.class, () -> WorkstationAddress.parse(""));
        assertThrows(IllegalArgumentException.class, () -> WorkstationAddress.parse("ftp://192.168.1.20:8765"));
        assertThrows(IllegalArgumentException.class, () -> WorkstationAddress.parse("192.168.1.20:99999"));
        assertThrows(IllegalArgumentException.class, () -> WorkstationAddress.parse("192.168.1.20"));
    }
}
