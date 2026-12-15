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

    public static boolean isTailscaleDestination(String host) {
        if (host == null) {
            return false;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return false;
        }
        if (value.endsWith(".ts.net") || value.endsWith(".ts.net.")) {
            return true;
        }
        if (!value.matches("[0-9]+(\\.[0-9]+){3}")) {
            return false;
        }
        String[] parts = value.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        try {
            int first = Integer.parseInt(parts[0]);
            int second = Integer.parseInt(parts[1]);
            int third = Integer.parseInt(parts[2]);
            int fourth = Integer.parseInt(parts[3]);
            if (first < 0 || first > 255 || second < 0 || second > 255
                    || third < 0 || third > 255 || fourth < 0 || fourth > 255) {
                return false;
            }
            return first == 100 && second >= 64 && second <= 127;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** True for local LAN/loopback destinations or encrypted Tailscale tunnels. */
    public static boolean isCleartextPermitted(String host) {
        return isLocalDestination(host) || isTailscaleDestination(host);
    }

    /**
     * Permits {@code https://} for any non-empty host with a non-empty token, and permits
     * {@code http://} only for local or Tailscale destinations. Fails closed otherwise.
     */
    public static boolean isRequestPermitted(String scheme, String host, String token) {
        if (scheme == null || host == null || host.trim().isEmpty()) {
            return false;
        }
        String normalizedScheme = scheme.trim().toLowerCase(Locale.ROOT);
        if ("https".equals(normalizedScheme)) {
            return token != null && !token.trim().isEmpty();
        }
        if ("http".equals(normalizedScheme)) {
            return isCleartextPermitted(host);
        }
        return false;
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
