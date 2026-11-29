package com.audio.lifelog.updates;

import java.io.IOException;

/**
 * HTTP transport seam for the update check. It exposes only three read operations, so nothing in
 * the checker can send audio, metadata, telemetry or a request body. Faked with controlled
 * responses in JVM tests; {@link HttpReleaseFeed} is the only production implementation.
 */
public interface ReleaseFeed {
    String releaseJson() throws IOException;

    String text(String url) throws IOException;

    byte[] bytes(String url) throws IOException;
}
