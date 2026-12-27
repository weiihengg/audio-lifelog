package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure JVM observation of the PRODUCTION {@link HttpSyncTransport}: the fake sits at the narrow
 * HTTP-connection seam, so multipart bytes, headers, status mapping and timeout mapping are all
 * exercised without a socket, workstation or device.
 */
public class HttpSyncTransportTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private FakeOpener opener;
    private UploadRequest request;

    @Before
    public void setUp() throws Exception {
        File audio = write("part-01.opus", "abc");
        File metadata = write("part-01.json", "{}");
        opener = new FakeOpener();
        request = new UploadRequest("192.168.1.20", 8765, "local-secret", "session-1", 1,
                audio, metadata,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                "44136fa355b3678a1146ad16f7e8649b934ca495991b7852b855");
    }

    @Test
    public void uploadSendsMultipartPartsAndTheAgreedHeaders() throws Exception {
        opener.connection.response = verifiedJson(request.audioSha256(), request.metadataSha256());

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000).upload(request);

        assertEquals("http://192.168.1.20:8765/api/v1/sessions/upload", opener.url);
        assertEquals("POST", opener.connection.method);
        assertEquals("local-secret", header("X-Lifelog-Token"));
        assertEquals(request.audioSha256(), header("X-Lifelog-SHA256"));
        assertEquals(request.metadataSha256(), header("X-Lifelog-Metadata-SHA256"));
        assertEquals("session-1", header("X-Lifelog-Session-ID"));
        assertTrue(header("Content-Type").startsWith("multipart/form-data; boundary="));
        String body = opener.connection.out.toString(StandardCharsets.ISO_8859_1.name());
        assertTrue("audio part name and filename", body.contains(
                "Content-Disposition: form-data; name=\"audio\"; filename=\"part-01.opus\""));
        assertTrue("metadata part name and filename", body.contains(
                "Content-Disposition: form-data; name=\"metadata\"; filename=\"part-01.json\""));
        assertTrue("audio bytes", body.contains("abc"));
        assertTrue("metadata bytes", body.contains("{}"));
        assertTrue("closed boundary", body.endsWith("--\r\n"));
        assertTrue(response.verified());
        assertEquals(request.audioSha256(), response.sha256());
        assertTrue("connection is always released", opener.connection.disconnected);
    }

    @Test
    public void verifiedResponseCarriesBothDigestsFromTheReceiver() throws Exception {
        opener.connection.response = verifiedJson(request.audioSha256(), request.metadataSha256());

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000).upload(request);

        assertTrue(response.verified());
        assertEquals(request.audioSha256(), response.sha256());
        assertEquals(request.metadataSha256(), response.metadataSha256());
    }

    @Test
    public void verifiedResponseWithoutMetadataDigestExposesNoDigest() throws Exception {
        opener.connection.response = ("{\"status\":\"verified\",\"sha256\":\""
                + request.audioSha256() + "\"}").getBytes(StandardCharsets.UTF_8);

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000).upload(request);

        assertTrue("the adapter reports what the receiver sent", response.verified());
        assertNull(response.metadataSha256());
    }

    @Test
    public void http500IsReturnedAsARetryableResponse() throws Exception {
        opener.connection.code = 500;
        opener.connection.response = "temporary failure".getBytes(StandardCharsets.UTF_8);

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000).upload(request);

        assertEquals(500, response.statusCode());
        assertNull(response.sha256());
        assertFalse(response.verified());
    }

    @Test
    public void http200WithNonVerifiedStatusIsNotVerified() throws Exception {
        opener.connection.response = ("{\"status\":\"queued\",\"sha256\":\""
                + request.audioSha256() + "\"}").getBytes(StandardCharsets.UTF_8);

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000).upload(request);

        assertEquals(200, response.statusCode());
        assertFalse(response.verified());
    }

    @Test
    public void http401IsReturnedWithoutThrowing() throws Exception {
        opener.connection.code = 401;
        opener.connection.response = "invalid pre-shared token".getBytes(StandardCharsets.UTF_8);

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000).upload(request);

        assertEquals(401, response.statusCode());
        assertFalse(response.verified());
    }

    @Test(expected = TransportTimeoutException.class)
    public void readTimeoutMapsToTheRetryableTimeoutException() throws Exception {
        opener.connection.throwTimeout = true;

        new HttpSyncTransport(opener, 5000, 150).upload(request);
    }

    @Test
    public void publicIpIsRejectedBeforeAnyConnectionIsOpened() throws Exception {
        assertRejectedBeforeOpen("8.8.8.8");
    }

    @Test
    public void publicHostnameIsRejectedBeforeAnyConnectionIsOpened() throws Exception {
        assertRejectedBeforeOpen("upload.example.com");
    }

    @Test
    public void mdnsLocalNameKeepsTheSameUrlAndHeaderContract() throws Exception {
        opener.connection.response = verifiedJson(request.audioSha256(), request.metadataSha256());

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000)
                .upload(requestWithHost("workstation.local"));

        assertEquals("http://workstation.local:8765/api/v1/sessions/upload", opener.url);
        assertEquals("local-secret", header("X-Lifelog-Token"));
        assertEquals(request.audioSha256(), header("X-Lifelog-SHA256"));
        assertEquals(request.metadataSha256(), header("X-Lifelog-Metadata-SHA256"));
        assertTrue(response.verified());
    }

    @Test
    public void ipv6LocalHostIsBracketedInTheUrl() throws Exception {
        opener.connection.response = verifiedJson(request.audioSha256(), request.metadataSha256());

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000)
                .upload(requestWithHost("fd00::1"));

        assertEquals("http://[fd00::1]:8765/api/v1/sessions/upload", opener.url);
        assertEquals("local-secret", header("X-Lifelog-Token"));
        assertTrue(response.verified());
    }

    @Test
    public void httpsUploadAllowsPublicHostWithTokenAndRejectsBlankToken() throws Exception {
        opener.connection.response = verifiedJson(request.audioSha256(), request.metadataSha256());
        UploadRequest httpsReq = new UploadRequest("https", "lifelog.example.com", 443,
                "local-secret", request.sessionId(), request.partNumber(),
                request.audioFile(), request.metadataFile(),
                request.audioSha256(), request.metadataSha256());

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000).upload(httpsReq);
        assertEquals("https://lifelog.example.com:443/api/v1/sessions/upload", opener.url);
        assertTrue(response.verified());

        FakeOpener rejectedOpener = new FakeOpener();
        UploadRequest noToken = new UploadRequest("https", "lifelog.example.com", 443,
                "", request.sessionId(), request.partNumber(),
                request.audioFile(), request.metadataFile(),
                request.audioSha256(), request.metadataSha256());
        try {
            new HttpSyncTransport(rejectedOpener, 5000, 5000).upload(noToken);
            fail("https without token must fail closed");
        } catch (SyncTransportException expected) {
            assertTrue(expected.getMessage().contains("transport policy"));
        }
        assertNull(rejectedOpener.url);
    }

    @Test
    public void tailscaleHttpUploadIsPermitted() throws Exception {
        opener.connection.response = verifiedJson(request.audioSha256(), request.metadataSha256());
        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000)
                .upload(requestWithHost("100.64.12.34"));
        assertEquals("http://100.64.12.34:8765/api/v1/sessions/upload", opener.url);
        assertTrue(response.verified());
    }

    @Test
    public void parsesDesktopReceiverFilesArrayResponseAsVerified() throws Exception {
        String desktopJson = "{\"status\":\"ok\",\"session_id\":\"" + request.sessionId()
                + "\",\"files\":["
                + "{\"filename\":\"" + request.audioFile().getName() + "\",\"sha256\":\""
                + request.audioSha256() + "\",\"verified\":true},"
                + "{\"filename\":\"" + request.metadataFile().getName() + "\",\"sha256\":\""
                + request.metadataSha256() + "\",\"verified\":true}"
                + "]}";
        opener.connection.response = desktopJson.getBytes(StandardCharsets.UTF_8);

        UploadResponse response = new HttpSyncTransport(opener, 5000, 5000).upload(request);
        assertTrue(response.verified());
        assertEquals(request.audioSha256(), response.sha256());
        assertEquals(request.metadataSha256(), response.metadataSha256());
    }

    private void assertRejectedBeforeOpen(String host) throws Exception {
        try {
            new HttpSyncTransport(opener, 5000, 5000).upload(requestWithHost(host));
            fail("a non-local destination must be rejected before a request is attempted");
        } catch (SyncTransportException expected) {
            assertTrue(expected.getMessage().contains("non-local destination"));
        }
        assertNull("no URL may be opened for a non-local host", opener.url);
        assertTrue("no headers may be written for a non-local host",
                opener.connection.headers.isEmpty());
        assertFalse("no body may be written for a non-local host",
                opener.connection.out.size() > 0);
    }

    private byte[] verifiedJson(String audioDigest, String metadataDigest) {
        return ("{\"status\":\"verified\",\"sha256\":\"" + audioDigest
                + "\",\"metadata_sha256\":\"" + metadataDigest + "\"}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private UploadRequest requestWithHost(String host) {
        return new UploadRequest(host, request.port(), request.token(), request.sessionId(),
                request.partNumber(), request.audioFile(), request.metadataFile(),
                request.audioSha256(), request.metadataSha256());
    }

    private String header(String name) {
        return opener.connection.headers.get(name);
    }

    private File write(String name, String content) throws Exception {
        File file = folder.newFile(name);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private static final class FakeOpener implements HttpConnectionOpener {
        private final RecordingConnection connection = new RecordingConnection();
        private String url;

        @Override
        public HttpConnection open(String url) {
            this.url = url;
            return connection;
        }
    }

    private static final class RecordingConnection implements HttpConnection {
        private final Map<String, String> headers = new LinkedHashMap<>();
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private String method;
        private int code = 200;
        private byte[] response = new byte[0];
        private boolean throwTimeout;
        private boolean disconnected;

        @Override
        public void setRequestMethod(String method) {
            this.method = method;
        }

        @Override
        public void setRequestProperty(String name, String value) {
            headers.put(name, value);
        }

        @Override
        public void setFixedLengthStreamingMode(int length) {
            headers.put("X-Test-Content-Length", Integer.toString(length));
        }

        @Override
        public void setDoOutput(boolean value) {
            // Recording the call is enough; the production adapter owns the byte contract.
        }

        @Override
        public void setConnectTimeout(int millis) {
        }

        @Override
        public void setReadTimeout(int millis) {
        }

        @Override
        public OutputStream getOutputStream() {
            return out;
        }

        @Override
        public int getResponseCode() throws IOException {
            if (throwTimeout) {
                throw new SocketTimeoutException("read timed out");
            }
            return code;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(response);
        }

        @Override
        public InputStream getErrorStream() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public void disconnect() {
            disconnected = true;
        }
    }
}
