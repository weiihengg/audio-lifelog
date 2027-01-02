package com.audio.lifelog.sync;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** The narrow HTTP primitive the production transport uses; faked at this seam in JVM tests. */
public interface HttpConnection {
    void setRequestMethod(String method) throws IOException;

    void setRequestProperty(String name, String value);

    void setFixedLengthStreamingMode(int length);

    default void setFixedLengthStreamingMode(long length) {
        if (length > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Content length exceeds 32-bit streaming mode");
        }
        setFixedLengthStreamingMode((int) length);
    }

    void setDoOutput(boolean value);

    void setConnectTimeout(int millis);

    void setReadTimeout(int millis);

    default void setInstanceFollowRedirects(boolean followRedirects) {}

    OutputStream getOutputStream() throws IOException;

    int getResponseCode() throws IOException;

    InputStream getInputStream() throws IOException;

    InputStream getErrorStream();

    void disconnect();
}
