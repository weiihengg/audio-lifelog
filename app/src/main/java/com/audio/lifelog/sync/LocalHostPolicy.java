package com.audio.lifelog.sync;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Fail-closed destination policy for workstation transfers. Permits {@code https://} for any valid
 * host when paired with a non-empty {@code X-Lifelog-Token}, and permits {@code http://} only for
 * encrypted tunnels (Tailscale CGNAT {@code 100.64.0.0/10} and MagicDNS {@code *.ts.net}) or
 * local networks (RFC1918, link-local, loopback, unique-local IPv6, {@code *.local}).
 */
public final class LocalHostPolicy {
    private LocalHostPolicy() {
    }

    /**
     * Evaluates whether the transport scheme, destination host, and Ingestion Token satisfy the
     * transit security policy.
     */
    public static boolean isAllowed(String scheme, String host, String token) {
        if (scheme == null || host == null) {
            return false;
        }
        String normalizedScheme = scheme.trim().toLowerCase(Locale.ROOT);
        String trimmedHost = host.trim();
        if (trimmedHost.isEmpty()) {
            return false;
        }
        if ("https".equals(normalizedScheme)) {
            return token != null && !token.trim().isEmpty();
        }
        if ("http".equals(normalizedScheme)) {
            return isLocalDestination(trimmedHost);
        }
        return false;
    }

    /**
     * True only for RFC1918 / link-local / loopback / Tailscale CGNAT ({@code 100.64.0.0/10})
     * literals, IPv6 unique-local literals, and local/Tailscale names ({@code localhost},
     * {@code *.local}, {@code *.ts.net}). No DNS lookup is performed.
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
                || value.endsWith(".local") || value.endsWith(".local.")
                || value.endsWith(".ts.net") || value.endsWith(".ts.net.")) {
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
                    || isTailscaleCgnat(address)
                    || isUniqueLocalIpv6(address);
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static boolean isTailscaleCgnat(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length != 4) {
            return false;
        }
        int first = bytes[0] & 0xff;
        int second = bytes[1] & 0xff;
        return first == 100 && second >= 64 && second <= 127;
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
