package com.audio.lifelog.sync;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Objects;
import javax.net.ssl.HttpsURLConnection;

/** The one real HTTP adapter: JDK/Android HttpURLConnection, no third-party SDK. */
public final class JdkHttpConnectionOpener implements HttpConnectionOpener {
    private final PinnedTlsSocketFactory pinnedTls;

    public JdkHttpConnectionOpener() {
        this.pinnedTls = null;
    }

    public JdkHttpConnectionOpener(String expectedCertSha256) {
        this.pinnedTls = (expectedCertSha256 == null || expectedCertSha256.trim().isEmpty())
                ? null
                : new PinnedTlsSocketFactory(expectedCertSha256);
    }

    @Override
    public HttpConnection open(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        if (pinnedTls != null && conn instanceof HttpsURLConnection) {
            HttpsURLConnection https = (HttpsURLConnection) conn;
            https.setSSLSocketFactory(pinnedTls.socketFactory());
            https.setHostnameVerifier(pinnedTls.hostnameVerifier());
        }
        return new JdkHttpConnection(conn);
    }

    private static final class JdkHttpConnection implements HttpConnection {
        private final HttpURLConnection delegate;

        private JdkHttpConnection(HttpURLConnection delegate) {
            this.delegate = Objects.requireNonNull(delegate, "delegate");
        }

        @Override
        public void setRequestMethod(String method) throws IOException {
            delegate.setRequestMethod(method);
        }

        @Override
        public void setRequestProperty(String name, String value) {
            delegate.setRequestProperty(name, value);
        }

        @Override
        public void setFixedLengthStreamingMode(int length) {
            delegate.setFixedLengthStreamingMode(length);
        }

        @Override
        public void setFixedLengthStreamingMode(long length) {
            delegate.setFixedLengthStreamingMode(length);
        }

        @Override
        public void setDoOutput(boolean value) {
            delegate.setDoOutput(value);
        }

        @Override
        public void setConnectTimeout(int millis) {
            delegate.setConnectTimeout(millis);
        }

        @Override
        public void setReadTimeout(int millis) {
            delegate.setReadTimeout(millis);
        }

        @Override
        public void setInstanceFollowRedirects(boolean followRedirects) {
            delegate.setInstanceFollowRedirects(followRedirects);
        }

        @Override
        public OutputStream getOutputStream() throws IOException {
            return delegate.getOutputStream();
        }

        @Override
        public int getResponseCode() throws IOException {
            return delegate.getResponseCode();
        }

        @Override
        public InputStream getInputStream() throws IOException {
            return delegate.getInputStream();
        }

        @Override
        public InputStream getErrorStream() {
            return delegate.getErrorStream();
        }

        @Override
        public void disconnect() {
            delegate.disconnect();
        }
    }
}
