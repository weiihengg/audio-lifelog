package com.audio.lifelog.sync;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Pure JVM observation of the fail-closed destination policy. Android cannot express a private
 * IP range in a network security config, so this predicate is the real scope limit on cleartext.
 */
public class LocalHostPolicyTest {
    @Test
    public void privateLinkLocalAndLoopbackLiteralsAreLocalDestinations() {
        String[] allowed = {
                "192.168.1.20", "10.0.0.5", "172.16.4.9", "172.31.255.254",
                "127.0.0.1", "169.254.10.4", "::1", "fd00::1"
        };
        for (String host : allowed) {
            assertTrue(host, LocalHostPolicy.isLocalDestination(host));
        }
    }

    @Test
    public void loopbackAndMdnsNamesAreLocalDestinations() {
        assertTrue(LocalHostPolicy.isLocalDestination("localhost"));
        assertTrue(LocalHostPolicy.isLocalDestination("localhost."));
        assertTrue(LocalHostPolicy.isLocalDestination("workstation.local"));
        assertTrue(LocalHostPolicy.isLocalDestination("WorkStation.Local."));
    }

    @Test
    public void publicAddressesAndLookalikeHostnamesAreRejected() {
        String[] rejected = {
                "8.8.8.8", "1.1.1.1", "172.32.0.1", "192.169.0.1",
                "2001:4860:4860::8888",
                "example.com", "localhost.evil.com", "192.168.1.20.evil.com"
        };
        for (String host : rejected) {
            assertFalse(host, LocalHostPolicy.isLocalDestination(host));
        }
    }

    @Test
    public void blankAndNullHostsAreRejected() {
        assertFalse(LocalHostPolicy.isLocalDestination(null));
        assertFalse(LocalHostPolicy.isLocalDestination(""));
        assertFalse(LocalHostPolicy.isLocalDestination("   "));
    }

    @Test
    public void nonLiteralHostnamesAreNeverResolved() {
        // This name must be rejected without a DNS lookup, not resolved and then judged by IP.
        assertFalse(LocalHostPolicy.isLocalDestination("must-not-be-resolved.invalid"));
    }
}
