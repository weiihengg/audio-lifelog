package com.audio.lifelog.updates;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Builds controlled release documents from the exact checked-in release-contract.json values. */
public final class ReleaseFixtures {
    public static final String CONTRACT = "{\n"
            + "  \"versionCodeField\": \"versionCode\",\n"
            + "  \"apkSha256Field\": \"apkSha256\",\n"
            + "  \"apkNameField\": \"apkName\",\n"
            + "  \"manifestFileName\": \"version.json\",\n"
            + "  \"latestReleasePath\": \"releases/latest\",\n"
            + "  \"apkAssetName\": \"lifelog-release.apk\"\n"
            + "}";

    static final String MANIFEST_URL = "https://assets.example.test/version.json";
    static final String APK_URL = "https://assets.example.test/lifelog-release.apk";

    private ReleaseFixtures() {
    }

    public static ReleaseContract contract() {
        return ReleaseContract.fromJson(CONTRACT);
    }

    public static String releaseJson() {
        return "{\"tag_name\":\"v0.0.42\",\"assets\":["
                + "{\"name\":\"version.json\",\"browser_download_url\":\"" + MANIFEST_URL + "\"},"
                + "{\"name\":\"lifelog-release.apk\",\"browser_download_url\":\"" + APK_URL + "\"}"
                + "]}";
    }

    public static String manifest(int versionCode, String sha256, String apkName) {
        return "{\"versionCode\":" + versionCode + ",\"apkSha256\":\"" + sha256
                + "\",\"apkName\":\"" + apkName + "\"}";
    }

    public static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                out.append(Character.forDigit((b >> 4) & 0xf, 16));
                out.append(Character.forDigit(b & 0xf, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] apk() {
        return "signed-apk-bytes".getBytes(StandardCharsets.UTF_8);
    }

    static IOException offline() {
        return new IOException("offline");
    }
}
