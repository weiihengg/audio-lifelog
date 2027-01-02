package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure-JVM tests for metadata-first phone manifest serialization and transport push (#131).
 */
public class PhoneManifestBuilderTest {

    @Test
    public void buildJsonEscapesSpecialCharactersAndIncludesOptionalFields() {
        String sha = "a".repeat(64);
        PhoneManifestBuilder.Entry first = new PhoneManifestBuilder.Entry(
                "2026-12-30_morning",
                "Team \"Sync\" \\ Notes\nLine2",
                1_798_600_000_000L,
                125_000L,
                4096L,
                sha.toUpperCase(java.util.Locale.US));
        PhoneManifestBuilder.Entry second = new PhoneManifestBuilder.Entry(
                "2026-12-29_brief",
                "   ",
                1_798_500_000_000L,
                null,
                512L,
                null);

        String json = PhoneManifestBuilder.buildJson(Arrays.asList(first, second));

        assertTrue(json.startsWith("{\"recordings\":["));
        assertTrue(json.contains("\"session_id\":\"2026-12-30_morning\""));
        assertTrue(json.contains("\"display_name\":\"Team \\\"Sync\\\" \\\\ Notes\\nLine2\""));
        assertTrue(json.contains("\"duration_ms\":125000"));
        assertTrue(json.contains("\"sha256\":\"" + sha + "\""));
        assertTrue(json.contains("\"display_name\":\"2026-12-29_brief\""));
        assertFalse("second entry has no duration_ms", json.contains("\"2026-12-29_brief\",\"display_name\":\"2026-12-29_brief\",\"recorded_at_ms\":1798500000000,\"duration_ms\""));
        assertTrue(json.endsWith("]}"));
    }

    @Test
    public void buildJsonHandlesEmptyList() {
        assertEquals("{\"recordings\":[]}", PhoneManifestBuilder.buildJson(Collections.emptyList()));
    }

    @Test
    public void pushPhoneManifestPostsJsonWithTokenAndHandlesFailures() {
        RecordingConnection conn = new RecordingConnection(200);
        RecordingOpener opener = new RecordingOpener(conn);
        HttpSyncTransport transport = new HttpSyncTransport(opener, 5000, 5000);
        SyncTarget target = SyncTarget.of("http", "192.168.1.20", 8765);
        String body = "{\"recordings\":[]}";

        assertTrue(transport.pushPhoneManifest(target, "secret-token", body));
        assertEquals("http://192.168.1.20:8765/api/v1/phone/manifest", opener.url);
        assertEquals("POST", conn.method);
        assertEquals("secret-token", conn.headers.get("X-Lifelog-Token"));
        assertEquals("application/json; charset=utf-8", conn.headers.get("Content-Type"));
        assertEquals(body, new String(conn.out.toByteArray(), StandardCharsets.UTF_8));
        assertTrue(conn.disconnected);

        // Unauthorized returns false without throwing.
        RecordingConnection unauthConn = new RecordingConnection(401);
        HttpSyncTransport unauthTransport = new HttpSyncTransport(new RecordingOpener(unauthConn), 5000, 5000);
        assertFalse(unauthTransport.pushPhoneManifest(target, "bad-token", body));

        // Disallowed host fails closed without opening a connection.
        RecordingOpener blockedOpener = new RecordingOpener(new RecordingConnection(200));
        HttpSyncTransport blockedTransport = new HttpSyncTransport(blockedOpener, 5000, 5000);
        assertFalse(blockedTransport.pushPhoneManifest(
                SyncTarget.of("http", "example.com", 8765), "secret-token", body));
        assertEquals(null, blockedOpener.url);
    }

    private static final class RecordingOpener implements HttpConnectionOpener {
        private final HttpConnection connection;
        String url;

        RecordingOpener(HttpConnection connection) {
            this.connection = connection;
        }

        @Override
        public HttpConnection open(String url) {
            this.url = url;
            return connection;
        }
    }

    private static final class RecordingConnection implements HttpConnection {
        final Map<String, String> headers = new LinkedHashMap<>();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final int statusCode;
        String method;
        boolean disconnected;

        RecordingConnection(int statusCode) {
            this.statusCode = statusCode;
        }

        @Override public void setRequestMethod(String method) { this.method = method; }
        @Override public void setConnectTimeout(int timeoutMillis) {}
        @Override public void setReadTimeout(int timeoutMillis) {}
        @Override public void setDoOutput(boolean doOutput) {}
        @Override public void setFixedLengthStreamingMode(int contentLength) {}
        @Override public void setFixedLengthStreamingMode(long contentLength) {}
        @Override public void setRequestProperty(String key, String value) { headers.put(key, value); }
        @Override public OutputStream getOutputStream() { return out; }
        @Override public int getResponseCode() { return statusCode; }
        @Override public InputStream getInputStream() {
            return new ByteArrayInputStream("{\"status\":\"ok\",\"count\":0}".getBytes(StandardCharsets.UTF_8));
        }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public void disconnect() { disconnected = true; }
    }
}
