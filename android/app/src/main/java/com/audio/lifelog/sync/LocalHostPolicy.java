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
            return isValidIpv6Literal(value);
        }
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            if (part.length() > 1 && part.charAt(0) == '0') {
                return false;
            }
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') {
                    return false;
                }
            }
            int octet = Integer.parseInt(part);
            if (octet < 0 || octet > 255) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidIpv6Literal(String value) {
        if (!value.matches("[0-9a-f:.]+(%[0-9a-z]+)?")) {
            return false;
        }
        int zoneIdx = value.indexOf('%');
        String core = zoneIdx >= 0 ? value.substring(0, zoneIdx) : value;
        int doubleColon = core.indexOf("::");
        if (doubleColon >= 0 && core.indexOf("::", doubleColon + 2) >= 0) {
            return false;
        }
        if (core.startsWith(":") && !core.startsWith("::")) {
            return false;
        }
        if (core.endsWith(":") && !core.endsWith("::")) {
            return false;
        }
        return true;
    }

    private static boolean isUniqueLocalIpv6(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }
}
