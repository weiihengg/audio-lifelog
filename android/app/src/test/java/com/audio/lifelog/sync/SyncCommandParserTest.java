package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure-JVM tests for {@link SyncCommandParser} and {@link HttpSyncTransport#fetchSyncCommand}.
 */
public class SyncCommandParserTest {

    @Test
    public void parsesUploadCancelAndNoneCommands() {
        SyncCommand upload = SyncCommandParser.parse(
                " { \"action\" : \"upload\" , \"session_ids\" : [ \"2026-12-30_b\", \"2026-12-30_a\" ] } ");
        assertTrue(upload.isUpload());
        assertEquals(Arrays.asList("2026-12-30_b", "2026-12-30_a"), upload.sessionIds());

        SyncCommand cancel = SyncCommandParser.parse("{\"action\":\"cancel\",\"session_ids\":[]}");
        assertTrue(cancel.isCancel());
        assertEquals(Collections.emptyList(), cancel.sessionIds());

        SyncCommand none = SyncCommandParser.parse("{\"action\":\"none\",\"session_ids\":[]}");
        assertTrue(none.isNone());
        assertEquals(SyncCommand.NONE, none);
    }

    @Test
    public void rejectsMalformedJsonUnknownActionAndUnsafeSessionIds() {
        String[] badPayloads = new String[] {
                null,
                "",
                "{}",
                "{\"action\":\"delete\",\"session_ids\":[]}",
                "{\"action\":\"upload\",\"session_ids\":\"not-an-array\"}",
                "{\"action\":\"upload\",\"session_ids\":[\"../escape\"]}",
                "{\"action\":\"upload\",\"session_ids\":[\"a/b\"]}",
                "{\"action\":\"upload\",\"session_ids\":[\"ok\"]",
                "{\"action\":\"upload\",\"session_ids\":[]} trailing",
                "{\"action\":\"none\",\"extra\":1}"
        };
        for (String payload : badPayloads) {
            try {
                SyncCommandParser.parse(payload);
                fail("Expected IllegalArgumentException for payload: " + payload);
            } catch (IllegalArgumentException expected) {
                // Expected.
            }
        }
    }

    @Test
    public void fetchSyncCommandParsesResponseAndFailsClosedOnDisallowedHost() {
        RecordingConnection okConn = new RecordingConnection(
                200, "{\"action\":\"upload\",\"session_ids\":[\"2026-12-30_new\"]}");
        RecordingOpener okOpener = new RecordingOpener(okConn);
        HttpSyncTransport transport = new HttpSyncTransport(okOpener, 5000, 5000);
        SyncTarget localTarget = SyncTarget.of("http", "192.168.1.20", 8765);

        SyncCommand cmd = transport.fetchSyncCommand(localTarget, "secret-token");
        assertEquals("http://192.168.1.20:8765/api/v1/phone/sync-command", okOpener.url);
        assertEquals("GET", okConn.method);
        assertEquals("secret-token", okConn.headers.get("X-Lifelog-Token"));
        assertEquals(Boolean.FALSE, okConn.followRedirects);
        assertTrue(cmd.isUpload());
        assertEquals(Collections.singletonList("2026-12-30_new"), cmd.sessionIds());
        assertTrue(okConn.disconnected);

        // Redirect response returns NONE (never follows redirect with token).
        HttpSyncTransport redirectTransport = new HttpSyncTransport(
                new RecordingOpener(new RecordingConnection(302, "")), 5000, 5000);
        assertEquals(SyncCommand.NONE, redirectTransport.fetchSyncCommand(localTarget, "secret-token"));

        // Unauthorized returns NONE.
        HttpSyncTransport unauthTransport = new HttpSyncTransport(
                new RecordingOpener(new RecordingConnection(401, "{}")), 5000, 5000);
        assertEquals(SyncCommand.NONE, unauthTransport.fetchSyncCommand(localTarget, "bad-token"));

        // Malformed 200 body returns NONE.
        HttpSyncTransport badJsonTransport = new HttpSyncTransport(
                new RecordingOpener(new RecordingConnection(200, "{not-json")), 5000, 5000);
        assertEquals(SyncCommand.NONE, badJsonTransport.fetchSyncCommand(localTarget, "secret-token"));

        // Disallowed host fails closed without opening a socket.
        RecordingOpener blockedOpener = new RecordingOpener(
                new RecordingConnection(200, "{\"action\":\"upload\",\"session_ids\":[\"s1\"]}"));
        HttpSyncTransport blockedTransport = new HttpSyncTransport(blockedOpener, 5000, 5000);
        assertEquals(SyncCommand.NONE, blockedTransport.fetchSyncCommand(
                SyncTarget.of("http", "example.com", 8765), "secret-token"));
        assertNull(blockedOpener.url);
    }

    @Test
    public void rejectsOversizedJsonInput() {
        StringBuilder sb = new StringBuilder(1024 * 1024 + 32);
        sb.append("{\"action\":\"none\",\"session_ids\":[]}");
        while (sb.length() <= 1024 * 1024) {
            sb.append(' ');
        }
        try {
            SyncCommandParser.parse(sb.toString());
            fail("Expected IllegalArgumentException for oversized JSON");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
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
        final int statusCode;
        final String body;
        String method;
        boolean disconnected;
        Boolean followRedirects;

        RecordingConnection(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body;
        }

        @Override public void setRequestMethod(String method) { this.method = method; }
        @Override public void setConnectTimeout(int timeoutMillis) {}
        @Override public void setReadTimeout(int timeoutMillis) {}
        @Override public void setInstanceFollowRedirects(boolean followRedirects) {
            this.followRedirects = followRedirects;
        }
        @Override public void setDoOutput(boolean doOutput) {}
        @Override public void setFixedLengthStreamingMode(int contentLength) {}
        @Override public void setFixedLengthStreamingMode(long contentLength) {}
        @Override public void setRequestProperty(String key, String value) { headers.put(key, value); }
        @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        @Override public int getResponseCode() { return statusCode; }
        @Override public InputStream getInputStream() {
            return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public void disconnect() { disconnected = true; }
    }
}
