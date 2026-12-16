package com.audio.lifelog.sync;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Locale;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Fail-closed TLS pinning helper for self-signed Workstation certificates.
 * Validates the leaf certificate's SHA-256 DER fingerprint in constant time.
 */
public final class PinnedTlsSocketFactory {
    private static final int SHA256_HEX_LEN = 64;
    private static final int SHA256_BYTE_LEN = 32;

    private final String expectedSha256Hex;
    private final byte[] expectedSha256Bytes;
    private final X509TrustManager trustManager;
    private final SSLSocketFactory socketFactory;
    private final HostnameVerifier hostnameVerifier;

    public PinnedTlsSocketFactory(String expectedSha256Hex) {
        if (expectedSha256Hex == null) {
            throw new IllegalArgumentException("cert SHA-256 pin must not be null");
        }
        String normalized = expectedSha256Hex.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() != SHA256_HEX_LEN) {
            throw new IllegalArgumentException("cert SHA-256 pin must be 64 hex chars");
        }
        this.expectedSha256Bytes = decodeHex(normalized);
        this.expectedSha256Hex = normalized;
        this.trustManager = new PinnedTrustManager(this.expectedSha256Bytes);
        this.socketFactory = createSocketFactory(this.trustManager);
        // Leaf cert identity is pinned by exact SHA-256 DER digest, so IP/hostname changes
        // across LAN/Tailscale do not weaken trust.
        this.hostnameVerifier = (hostname, session) -> true;
    }

    public String expectedSha256Hex() {
        return expectedSha256Hex;
    }

    public X509TrustManager trustManager() {
        return trustManager;
    }

    public SSLSocketFactory socketFactory() {
        return socketFactory;
    }

    public HostnameVerifier hostnameVerifier() {
        return hostnameVerifier;
    }

    public static String sha256Hex(X509Certificate cert) throws CertificateException {
        if (cert == null) {
            throw new CertificateException("certificate is null");
        }
        return encodeHex(sha256Bytes(cert));
    }

    private static byte[] sha256Bytes(X509Certificate cert) throws CertificateException {
        try {
            byte[] encoded = cert.getEncoded();
            return MessageDigest.getInstance("SHA-256").digest(encoded);
        } catch (CertificateEncodingException | NoSuchAlgorithmException e) {
            throw new CertificateException("failed to hash certificate", e);
        }
    }

    private static SSLSocketFactory createSocketFactory(X509TrustManager tm) {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[] {tm}, null);
            return ctx.getSocketFactory();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("failed to initialize pinned SSLContext", e);
        }
    }

    private static byte[] decodeHex(String hex) {
        byte[] out = new byte[SHA256_BYTE_LEN];
        for (int i = 0; i < SHA256_BYTE_LEN; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("cert SHA-256 pin contains non-hex characters");
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static String encodeHex(byte[] bytes) {
        char[] hex = new char[bytes.length * 2];
        final char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            hex[i * 2] = alphabet[v >>> 4];
            hex[i * 2 + 1] = alphabet[v & 0x0F];
        }
        return new String(hex);
    }

    private static final class PinnedTrustManager implements X509TrustManager {
        private final byte[] expectedBytes;

        private PinnedTrustManager(byte[] expectedBytes) {
            this.expectedBytes = expectedBytes;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            throw new CertificateException("client certificates are not trusted");
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            if (chain == null || chain.length == 0 || chain[0] == null) {
                throw new CertificateException("empty server certificate chain");
            }
            byte[] actual = sha256Bytes(chain[0]);
            if (!MessageDigest.isEqual(expectedBytes, actual)) {
                throw new CertificateException("server certificate SHA-256 pin mismatch");
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
