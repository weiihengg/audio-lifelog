package com.audio.lifelog.sync;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The production sync client: local-network multipart POST to the agreed receiver path,
 * streaming file bodies in fixed-size chunks, per-file SHA-256 headers, and a parsed verified
 * response compatible with both legacy flat JSON and Desktop Workstation {@code files[]} JSON.
 */
public final class HttpSyncTransport implements SyncTransport {
    public static final String UPLOAD_PATH = "/api/v1/sessions/upload";
    public static final String HEALTH_PATH = "/health";
    public static final String PHONE_MANIFEST_PATH = "/api/v1/phone/manifest";
    public static final String SYNC_COMMAND_PATH = "/api/v1/phone/sync-command";
    private static final Pattern VERSION_FIELD = Pattern.compile("\"version\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern FILE_ENTRY_PATTERN = Pattern.compile("\\{[^{}]*\\}");
    public static final String HEADER_TOKEN = "X-Lifelog-Token";
    public static final String HEADER_SHA256 = "X-Lifelog-SHA256";
    public static final String HEADER_METADATA_SHA256 = "X-Lifelog-Metadata-SHA256";
    public static final String HEADER_SESSION = "X-Lifelog-Session-ID";

    private static final String BOUNDARY = "----AudioLifelogSyncBoundary";
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final int STREAM_BUFFER_BYTES = 64 * 1024;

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
        if (!LocalHostPolicy.isAllowed(request.scheme(), request.host(), request.token())) {
            String reason = "http".equalsIgnoreCase(request.scheme())
                    ? "non-local destination rejected by cleartext policy: " + request.host()
                    : "destination rejected by transport policy: "
                            + request.scheme() + "://" + request.host();
            throw new SyncTransportException(reason);
        }
        byte[] audioHeader = partHeader("audio", request.audioFile().getName(),
                "application/octet-stream");
        byte[] metaHeader = partHeader("metadata", request.metadataFile().getName(),
                "application/json");
        byte[] crlf = "\r\n".getBytes(StandardCharsets.UTF_8);
        byte[] footer = ("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8);
        long audioLen = request.audioFile().length();
        long metaLen = request.metadataFile().length();
        long totalLen = audioHeader.length + audioLen + crlf.length
                + metaHeader.length + metaLen + crlf.length
                + footer.length;

        String url = request.scheme() + "://" + authority(request.host()) + ":"
                + request.port() + UPLOAD_PATH;
        HttpConnection connection = null;
        try {
            connection = opener.open(url);
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(totalLen);
            connection.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + BOUNDARY);
            connection.setRequestProperty(HEADER_TOKEN, request.token());
            connection.setRequestProperty(HEADER_SHA256, request.audioSha256());
            connection.setRequestProperty(HEADER_METADATA_SHA256, request.metadataSha256());
            connection.setRequestProperty(HEADER_SESSION, request.sessionId());
            try (OutputStream out = connection.getOutputStream()) {
                out.write(audioHeader);
                streamFile(request.audioFile(), out);
                out.write(crlf);
                out.write(metaHeader);
                streamFile(request.metadataFile(), out);
                out.write(crlf);
                out.write(footer);
            }
            int statusCode = connection.getResponseCode();
            if (statusCode >= 200 && statusCode < 300) {
                return parseResponse(statusCode, readBody(connection.getInputStream()),
                        request.audioFile().getName(), request.metadataFile().getName());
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

    /**
     * Lightweight {@code GET /health} Connection Probe. Fails closed on disallowed destinations
     * without opening a socket.
     */
    public ProbeResult probe(SyncTarget target, String token) {
        Objects.requireNonNull(target, "target");
        if (!target.resolved()) {
            return ProbeResult.unreachable("Workstation address not configured");
        }
        String safeToken = token == null ? "" : token;
        if (!LocalHostPolicy.isAllowed(target.scheme(), target.host(), safeToken)) {
            return ProbeResult.unreachable("Blocked by transport security policy");
        }
        String url = target.scheme() + "://" + authority(target.host()) + ":"
                + target.port() + HEALTH_PATH;
        long startNs = System.nanoTime();
        HttpConnection connection = null;
        try {
            connection = opener.open(url);
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            if (!safeToken.isEmpty()) {
                connection.setRequestProperty(HEADER_TOKEN, safeToken);
            }
            int statusCode = connection.getResponseCode();
            long latencyMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
            if (statusCode >= 200 && statusCode < 300) {
                String body = readBody(connection.getInputStream());
                Matcher matcher = VERSION_FIELD.matcher(body);
                String version = matcher.find() ? matcher.group(1) : "unknown";
                return ProbeResult.connected(version, latencyMs);
            }
            consume(connection.getErrorStream());
            if (statusCode == 401 || statusCode == 403) {
                return ProbeResult.unauthorized();
            }
            return ProbeResult.unreachable("HTTP " + statusCode);
        } catch (IOException e) {
            return ProbeResult.unreachable(e.getMessage());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * Best-effort {@code POST /api/v1/phone/manifest} metadata push. Never sends audio bytes and
     * fails closed on unresolved or disallowed destinations without opening a socket.
     */
    public boolean pushPhoneManifest(SyncTarget target, String token, String manifestJson) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(manifestJson, "manifestJson");
        if (!target.resolved()) {
            return false;
        }
        String safeToken = token == null ? "" : token;
        if (safeToken.isEmpty() || !LocalHostPolicy.isAllowed(target.scheme(), target.host(), safeToken)) {
            return false;
        }
        byte[] body = manifestJson.getBytes(StandardCharsets.UTF_8);
        String url = target.scheme() + "://" + authority(target.host()) + ":"
                + target.port() + PHONE_MANIFEST_PATH;
        HttpConnection connection = null;
        try {
            connection = opener.open(url);
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty(HEADER_TOKEN, safeToken);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            int statusCode = connection.getResponseCode();
            if (statusCode >= 200 && statusCode < 300) {
                consume(connection.getInputStream());
                return true;
            }
            consume(connection.getErrorStream());
            return false;
        } catch (IOException e) {
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * Best-effort {@code GET /api/v1/phone/sync-command} poll. Fails closed on unresolved,
     * unauthenticated, or disallowed destinations without opening a socket, and returns
     * {@link SyncCommand#NONE} on malformed responses or transport failures.
     */
    public SyncCommand fetchSyncCommand(SyncTarget target, String token) {
        Objects.requireNonNull(target, "target");
        if (!target.resolved()) {
            return SyncCommand.NONE;
        }
        String safeToken = token == null ? "" : token;
        if (safeToken.isEmpty() || !LocalHostPolicy.isAllowed(target.scheme(), target.host(), safeToken)) {
            return SyncCommand.NONE;
        }
        String url = target.scheme() + "://" + authority(target.host()) + ":"
                + target.port() + SYNC_COMMAND_PATH;
        HttpConnection connection = null;
        try {
            connection = opener.open(url);
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            connection.setRequestProperty(HEADER_TOKEN, safeToken);
            int statusCode = connection.getResponseCode();
            if (statusCode >= 200 && statusCode < 300) {
                String body = readBody(connection.getInputStream());
                return SyncCommandParser.parse(body);
            }
            consume(connection.getErrorStream());
            return SyncCommand.NONE;
        } catch (IOException | IllegalArgumentException e) {
            return SyncCommand.NONE;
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

    private static byte[] partHeader(String name, String filename, String contentType) {
        String text = "--" + BOUNDARY + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"; filename=\""
                + safeFilename(filename) + "\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n";
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void streamFile(File file, OutputStream out) throws IOException {
        byte[] buffer = new byte[STREAM_BUFFER_BYTES];
        try (InputStream in = new FileInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
    }

    /** Filenames come from the app-private store; strip header-breaking characters anyway. */
    private static String safeFilename(String filename) {
        return filename.replace("\"", "").replace("\r", "").replace("\n", "");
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

    static UploadResponse parseResponse(int statusCode, String json,
            String audioFilename, String metadataFilename) {
        String status = stringField(json, "status");
        String sha256 = stringField(json, "sha256");
        String metadataSha256 = stringField(json, "metadata_sha256");

        // Also support Desktop Workstation's `files[]` array format.
        if ((sha256 == null || metadataSha256 == null) && json.contains("\"files\"")) {
            boolean audioVerified = false;
            boolean metaVerified = false;
            Matcher entryMatcher = FILE_ENTRY_PATTERN.matcher(json);
            while (entryMatcher.find()) {
                String obj = entryMatcher.group();
                String entryName = stringField(obj, "filename");
                String entrySha = stringField(obj, "sha256");
                boolean entryVerified = booleanField(obj, "verified");
                if (entryName == null || entrySha == null) {
                    continue;
                }
                if (entryName.equals(audioFilename)) {
                    sha256 = entrySha;
                    audioVerified = entryVerified;
                } else if (entryName.equals(metadataFilename)) {
                    metadataSha256 = entrySha;
                    metaVerified = entryVerified;
                }
            }
            if ((status == null || "ok".equalsIgnoreCase(status))
                    && audioVerified && metaVerified) {
                status = "verified";
            }
        }
        return UploadResponse.of(statusCode, status, sha256, metadataSha256);
    }

    private static String stringField(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"")
                .matcher(json);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static boolean booleanField(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(true|false)")
                .matcher(json);
        return matcher.find() && "true".equals(matcher.group(1));
    }
}
