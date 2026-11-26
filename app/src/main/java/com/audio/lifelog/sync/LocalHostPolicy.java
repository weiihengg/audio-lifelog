package com.audio.lifelog.sync;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Fail-closed destination policy for the local cleartext upload. Android's network security
 * config can permit cleartext per literal host, but has no CIDR/prefix/range syntax — its
 * includeSubdomains option is a right-anchored DNS-suffix match, not an IP range — and the
 * workstation host is user-configured. This predicate is therefore the effective scope limit and
 * is checked before any request is opened.
 */
public final class LocalHostPolicy {
    private LocalHostPolicy() {
    }

    /**
     * True only for RFC1918 / link-local / loopback literals, IPv6 unique-local literals and
     * link-local names (localhost, mDNS {@code *.local}). No DNS lookup is performed: a hostname
     * that is not explicitly local is rejected rather than resolved and inspected.
     */
    public static boolean isLocalDestination(String host) {
        if (host == null) {
            return false;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        if (value.isEmpty()) {
            return false;
        }
        if (value.equals("localhost") || value.equals("localhost.")
                || value.endsWith(".local") || value.endsWith(".local.")) {
            return true;
        }
        if (!isIpLiteral(value)) {
            return false;
        }
        try {
            InetAddress address = InetAddress.getByName(value);
            return address.isLoopbackAddress()
                    || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress()
                    || isUniqueLocalIpv6(address);
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static boolean isIpLiteral(String value) {
        if (value.indexOf(':') >= 0) {
            return value.matches("[0-9a-f:.]+(%[0-9a-z]+)?");
        }
        return value.matches("[0-9]+(\\.[0-9]+){3}");
    }

    private static boolean isUniqueLocalIpv6(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }
}
