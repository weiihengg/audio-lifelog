package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.math.BigInteger;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.Principal;
import java.security.PublicKey;
import java.security.SignatureException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.Set;
import org.junit.Test;

public class PinnedTlsSocketFactoryTest {

    @Test
    public void rejectsMalformedOrBlankPin() {
        assertThrows(IllegalArgumentException.class, () -> new PinnedTlsSocketFactory(null));
        assertThrows(IllegalArgumentException.class, () -> new PinnedTlsSocketFactory("   "));
        assertThrows(IllegalArgumentException.class, () -> new PinnedTlsSocketFactory("abcd"));
        assertThrows(IllegalArgumentException.class,
                () -> new PinnedTlsSocketFactory("z".repeat(64)));
    }

    @Test
    public void acceptsMatchingCertAndRejectsMismatchedOrEmptyChain() throws Exception {
        X509Certificate certA = new StubX509Certificate(new byte[] {1, 2, 3, 4});
        X509Certificate certB = new StubX509Certificate(new byte[] {5, 6, 7, 8});
        String pinA = PinnedTlsSocketFactory.sha256Hex(certA);
        assertEquals(64, pinA.length());

        PinnedTlsSocketFactory pinned = new PinnedTlsSocketFactory(pinA.toUpperCase());
        assertEquals(pinA, pinned.expectedSha256Hex());

        // Matching leaf cert succeeds
        pinned.trustManager().checkServerTrusted(new X509Certificate[] {certA}, "RSA");

        // Mismatched leaf cert fails closed
        assertThrows(CertificateException.class,
                () -> pinned.trustManager().checkServerTrusted(new X509Certificate[] {certB}, "RSA"));

        // Empty chain fails closed
        assertThrows(CertificateException.class,
                () -> pinned.trustManager().checkServerTrusted(new X509Certificate[0], "RSA"));

        assertTrue(pinned.socketFactory() != null);
    }

    private static final class StubX509Certificate extends X509Certificate {
        private final byte[] encoded;

        StubX509Certificate(byte[] encoded) {
            this.encoded = encoded;
        }

        @Override
        public byte[] getEncoded() throws CertificateEncodingException {
            return encoded.clone();
        }

        @Override public void checkValidity() {}
        @Override public void checkValidity(Date date) {}
        @Override public int getVersion() { return 3; }
        @Override public BigInteger getSerialNumber() { return BigInteger.ONE; }
        @Override public Principal getIssuerDN() { return () -> "CN=test"; }
        @Override public Principal getSubjectDN() { return () -> "CN=test"; }
        @Override public Date getNotBefore() { return new Date(0); }
        @Override public Date getNotAfter() { return new Date(Long.MAX_VALUE); }
        @Override public byte[] getTBSCertificate() { return new byte[0]; }
        @Override public byte[] getSignature() { return new byte[0]; }
        @Override public String getSigAlgName() { return "SHA256withRSA"; }
        @Override public String getSigAlgOID() { return "1.2.840.113549.1.1.11"; }
        @Override public byte[] getSigAlgParams() { return new byte[0]; }
        @Override public boolean[] getIssuerUniqueID() { return null; }
        @Override public boolean[] getSubjectUniqueID() { return null; }
        @Override public boolean[] getKeyUsage() { return null; }
        @Override public int getBasicConstraints() { return -1; }
        @Override public void verify(PublicKey key) throws CertificateException, NoSuchAlgorithmException, InvalidKeyException, NoSuchProviderException, SignatureException {}
        @Override public void verify(PublicKey key, String sigProvider) {}
        @Override public String toString() { return "StubX509Certificate"; }
        @Override public PublicKey getPublicKey() { return null; }
        @Override public boolean hasUnsupportedCriticalExtension() { return false; }
        @Override public Set<String> getCriticalExtensionOIDs() { return null; }
        @Override public Set<String> getNonCriticalExtensionOIDs() { return null; }
        @Override public byte[] getExtensionValue(String oid) { return null; }
    }
}
