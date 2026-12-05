package com.audio.lifelog.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

public class ConnectionProbeTest {
    @Test
    public void probeReturnsConnectedWithVersionOn200() {
        FakeProbeOpener opener = new FakeProbeOpener(200, "{\"status\":\"ok\",\"version\":\"0.0.7\"}");
        HttpSyncTransport transport = new HttpSyncTransport(opener, 5000, 5000);

        ProbeResult result = transport.probe(SyncTarget.of("http", "100.64.0.5", 8765), "tok-123");

        assertEquals("http://100.64.0.5:8765/health", opener.url);
        assertEquals("GET", opener.connection.method);
        assertEquals("tok-123", opener.connection.headers.get("X-Lifelog-Token"));
        assertEquals(ProbeResult.Status.CONNECTED, result.status());
        assertEquals("0.0.7", result.version());
    }

    @Test
    public void probeReturnsUnauthorizedOn401Or403() {
        FakeProbeOpener opener = new FakeProbeOpener(401, "");
        HttpSyncTransport transport = new HttpSyncTransport(opener, 5000, 5000);

        ProbeResult result = transport.probe(SyncTarget.of("http", "192.168.1.20", 8765), "bad");

        assertEquals(ProbeResult.Status.UNAUTHORIZED, result.status());
    }

    @Test
    public void probeFailsClosedWithoutOpeningSocketOnPublicHttp() {
        FakeProbeOpener opener = new FakeProbeOpener(200, "{\"status\":\"ok\"}");
        HttpSyncTransport transport = new HttpSyncTransport(opener, 5000, 5000);

        ProbeResult result = transport.probe(SyncTarget.of("http", "example.com", 8765), "tok");

        assertEquals(ProbeResult.Status.UNREACHABLE, result.status());
        assertNull(opener.url);
    }

    @Test
    public void probeReturnsUnreachableOnIoException() {
        HttpConnectionOpener failing = url -> {
            throw new IOException("connection refused");
        };
        HttpSyncTransport transport = new HttpSyncTransport(failing, 5000, 5000);

        ProbeResult result = transport.probe(SyncTarget.of("https", "lifelog.example.com", 443), "tok");

        assertEquals(ProbeResult.Status.UNREACHABLE, result.status());
    }

    private static final class FakeProbeOpener implements HttpConnectionOpener {
        String url;
        final FakeConn connection;

        FakeProbeOpener(int code, String body) {
            this.connection = new FakeConn(code, body);
        }

        @Override
        public HttpConnection open(String url) {
            this.url = url;
            return connection;
        }
    }

    private static final class FakeConn implements HttpConnection {
        final int code;
        final String body;
        final Map<String, String> headers = new LinkedHashMap<>();
        String method;

        FakeConn(int code, String body) {
            this.code = code;
            this.body = body;
        }

        @Override public void setRequestMethod(String method) { this.method = method; }
        @Override public void setConnectTimeout(int timeoutMillis) {}
        @Override public void setReadTimeout(int timeoutMillis) {}
        @Override public void setDoOutput(boolean doOutput) {}
        @Override public void setFixedLengthStreamingMode(int contentLength) {}
        @Override public void setRequestProperty(String key, String value) { headers.put(key, value); }
        @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        @Override public int getResponseCode() { return code; }
        @Override public InputStream getInputStream() {
            return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }
        @Override public InputStream getErrorStream() { return null; }
        @Override public void disconnect() {}
    }
}
