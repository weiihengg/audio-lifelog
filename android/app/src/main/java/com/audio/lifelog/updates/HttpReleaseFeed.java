package com.audio.lifelog.updates;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * The only production HTTP seam. Plain GET reads, connect/read timeouts and non-2xx rejection;
 * there is no upload stream, no request body and no header carrying device, audio or telemetry
 * data. The release URL comes from {@link ReleaseEndpoint}, never from a literal here.
 */
public final class HttpReleaseFeed implements ReleaseFeed {
    private final String releaseUrl;
    private final int timeoutMillis;

    public HttpReleaseFeed(ReleaseEndpoint endpoint, int timeoutMillis) {
        this.releaseUrl = Objects.requireNonNull(endpoint, "endpoint").releaseUrl();
        this.timeoutMillis = timeoutMillis;
    }

    @Override
    public String releaseJson() throws IOException {
        return readText(releaseUrl);
    }

    @Override
    public String text(String url) throws IOException {
        return readText(url);
    }

    @Override
    public byte[] bytes(String url) throws IOException {
        return readBytes(url);
    }

    private String readText(String url) throws IOException {
        return new String(readBytes(url), StandardCharsets.UTF_8);
    }

    private byte[] readBytes(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(timeoutMillis);
            connection.setReadTimeout(timeoutMillis);
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("HTTP " + status);
            }
            return readAll(connection.getInputStream());
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readAll(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = input.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }
}
