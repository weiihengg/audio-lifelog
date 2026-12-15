package com.audio.lifelog.updates;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Controlled release responses for the {@link ReleaseFeed} seam. No socket is ever opened: the
 * release JSON, version.json text and APK bytes come from the test, and every requested URL is
 * recorded so the tests can prove nothing but the three declared reads happened (no telemetry).
 */
public final class FakeReleaseFeed implements ReleaseFeed {
    private String releaseJson = "{}";
    private String manifestJson = "{}";
    private byte[] apk = new byte[0];
    private IOException releaseFailure;
    private IOException manifestFailure;
    private IOException apkFailure;
    private final List<String> textUrls = new ArrayList<>();
    private final List<String> apkUrls = new ArrayList<>();
    private int releaseCalls;

    public FakeReleaseFeed releaseJson(String value) {
        this.releaseJson = value;
        return this;
    }

    public FakeReleaseFeed manifestJson(String value) {
        this.manifestJson = value;
        return this;
    }

    public FakeReleaseFeed apk(byte[] value) {
        this.apk = value;
        return this;
    }

    public FakeReleaseFeed failRelease(IOException value) {
        this.releaseFailure = value;
        return this;
    }

    public FakeReleaseFeed failManifest(IOException value) {
        this.manifestFailure = value;
        return this;
    }

    public FakeReleaseFeed failApk(IOException value) {
        this.apkFailure = value;
        return this;
    }

    public List<String> textUrls() {
        return textUrls;
    }

    public List<String> apkUrls() {
        return apkUrls;
    }

    public int releaseCalls() {
        return releaseCalls;
    }

    @Override
    public String releaseJson() throws IOException {
        releaseCalls++;
        if (releaseFailure != null) {
            throw releaseFailure;
        }
        return releaseJson;
    }

    @Override
    public String text(String url) throws IOException {
        textUrls.add(url);
        if (manifestFailure != null) {
            throw manifestFailure;
        }
        return manifestJson;
    }

    @Override
    public byte[] bytes(String url) throws IOException {
        apkUrls.add(url);
        if (apkFailure != null) {
            throw apkFailure;
        }
        return apk;
    }
}
