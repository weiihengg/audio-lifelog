package com.audio.lifelog.sync;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The production sync client: local-network multipart POST to the agreed receiver path,
 * per-file SHA-256 headers and a parsed verified response. No cloud, telemetry or SDK.
 */
public final class HttpSyncTransport implements SyncTransport {
    public static final String UPLOAD_PATH = "/api/v1/sessions/upload";
    public static final String HEALTH_PATH = "/api/v1/health";
    public static final String HEADER_TOKEN = "X-Lifelog-Token";

    public enum ProbeStatus {
        CONNECTED,
        UNAUTHORIZED,
        UNREACHABLE,
        REJECTED_BY_POLICY
    }

    public static final class ProbeResult {
        public final ProbeStatus status;
        public final int httpCode;
        public final String message;

        public ProbeResult(ProbeStatus status, int httpCode, String message) {
            this.status = status;
            this.httpCode = httpCode;
            this.message = message;
        }
    }
    public static final String HEADER_SHA256 = "X-Lifelog-SHA256";
    public static final String HEADER_METADATA_SHA256 = "X-Lifelog-Metadata-SHA256";
    public static final String HEADER_SESSION = "X-Lifelog-Session-ID";

    private static final String BOUNDARY = "----AudioLifelogSyncBoundary";
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;

    private final HttpConnectionOpener opener;
    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;

    public HttpSyncTransport() {
        this(new JdkHttpConnectionOpener(), 5_000, 10_000);
    }

    public HttpSyncTransport(HttpConnectionOpener opener, int connectTimeoutMillis,
            int readTimeoutMillis) {
        this.opener = Objects.requireNonNull(opener, "opener");
        if (connectTimeoutMillis <= 0 || readTimeoutMillis <= 0) {
            throw new IllegalArgumentException("timeouts must be positive");
        }
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.readTimeoutMillis = readTimeoutMillis;
    }

    @Override
    public UploadResponse upload(UploadRequest request) throws SyncTransportException {
        Objects.requireNonNull(request, "request");
        if (!LocalHostPolicy.isCleartextPermitted(request.host())) {
            throw new SyncTransportException(
                    "non-local destination rejected by cleartext policy: " + request.host());
        }
        byte[] body;
        try {
            body = multipartBody(request);
        } catch (IOException e) {
            throw new SyncTransportException("cannot read upload files", e);
        }
        String url = "http://" + authority(request.host()) + ":" + request.port() + UPLOAD_PATH;
        HttpConnection connection = null;
        try {
            connection = opener.open(url);
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            connection.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + BOUNDARY);
            connection.setRequestProperty(HEADER_TOKEN, request.token());
            connection.setRequestProperty(HEADER_SHA256, request.audioSha256());
            connection.setRequestProperty(HEADER_METADATA_SHA256, request.metadataSha256());
            connection.setRequestProperty(HEADER_SESSION, request.sessionId());
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            int statusCode = connection.getResponseCode();
            if (statusCode >= 200 && statusCode < 300) {
                return parseResponse(statusCode, readBody(connection.getInputStream()));
            }
            consume(connection.getErrorStream());
            return UploadResponse.httpError(statusCode);
        } catch (java.net.SocketTimeoutException e) {
            throw new TransportTimeoutException("sync request timed out", e);
        } catch (IOException e) {
            throw new SyncTransportException("sync request failed", e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    public ProbeResult probeConnection(SyncTarget target, String token) {
        Objects.requireNonNull(target, "target");
        if (!target.resolved()) {
            return new ProbeResult(ProbeStatus.UNREACHABLE, 0, "Workstation address not configured");
        }
        if (!LocalHostPolicy.isRequestPermitted(target.scheme(), target.host(), token)) {
            return new ProbeResult(ProbeStatus.REJECTED_BY_POLICY, 0,
                    "Destination rejected by transport security policy");
        }
        String url = target.scheme() + "://" + authority(target.host()) + ":" + target.port()
                + HEALTH_PATH;
        HttpConnection connection = null;
        try {
            connection = opener.open(url);
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            if (token != null && !token.trim().isEmpty()) {
                connection.setRequestProperty(HEADER_TOKEN, token.trim());
            }
            int code = connection.getResponseCode();
            if (code >= 200 && code < 300) {
                return new ProbeResult(ProbeStatus.CONNECTED, code, "Connected");
            }
            if (code == 401 || code == 403) {
                return new ProbeResult(ProbeStatus.UNAUTHORIZED, code, "Invalid Ingestion Token");
            }
            return new ProbeResult(ProbeStatus.UNREACHABLE, code, "HTTP " + code);
        } catch (IOException e) {
            return new ProbeResult(ProbeStatus.UNREACHABLE, 0, e.getMessage());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** RFC 2732: an IPv6 literal needs brackets before the port separator. */
    private static String authority(String host) {
        if (host.indexOf(':') < 0) {
            return host;
        }
        String literal = host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1) : host;
        return "[" + literal + "]";
    }

    private static byte[] multipartBody(UploadRequest request) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        part(body, "audio", request.audioFile().getName(), "application/octet-stream",
                Files.readAllBytes(request.audioFile().toPath()));
        part(body, "metadata", request.metadataFile().getName(), "application/json",
                Files.readAllBytes(request.metadataFile().toPath()));
        write(body, "--" + BOUNDARY + "--\r\n");
        return body.toByteArray();
    }

    private static void part(ByteArrayOutputStream body, String name, String filename,
            String contentType, byte[] bytes) throws IOException {
        write(body, "--" + BOUNDARY + "\r\n");
        write(body, "Content-Disposition: form-data; name=\"" + name + "\"; filename=\""
                + safeFilename(filename) + "\"\r\n");
        write(body, "Content-Type: " + contentType + "\r\n\r\n");
        body.write(bytes);
        write(body, "\r\n");
    }

    /** Filenames come from the app-private store; strip header-breaking characters anyway. */
    private static String safeFilename(String filename) {
        return filename.replace("\"", "").replace("\r", "").replace("\n", "");
    }

    private static void write(ByteArrayOutputStream body, String text) throws IOException {
        body.write(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String readBody(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int total = 0;
        while (total < MAX_RESPONSE_BYTES) {
            int read = in.read(buffer, 0, Math.min(buffer.length, MAX_RESPONSE_BYTES - total));
            if (read == -1) {
                break;
            }
            out.write(buffer, 0, read);
            total += read;
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void consume(InputStream in) throws IOException {
        if (in != null) {
            byte[] buffer = new byte[4096];
            while (in.read(buffer) != -1) {
                // Drain the error stream so the connection can be reused or closed cleanly.
            }
            in.close();
        }
    }

    private static UploadResponse parseResponse(int statusCode, String json) {
        return UploadResponse.of(statusCode, stringField(json, "status"),
                stringField(json, "sha256"), stringField(json, "metadata_sha256"));
    }

    private static String stringField(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"")
                .matcher(json);
        return matcher.find() ? matcher.group(1) : null;
    }
}
