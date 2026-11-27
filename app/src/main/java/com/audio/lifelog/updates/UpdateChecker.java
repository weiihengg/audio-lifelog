package com.audio.lifelog.updates;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The update-check seam. Parses the release and manifest documents, compares version codes as
 * integers and verifies the APK digest before an update may be offered. It knows nothing about
 * sockets, Android UI or install permission: all I/O goes through {@link ReleaseFeed}.
 */
public class UpdateChecker {
    private final ReleaseContract contract;
    private final int installedVersionCode;
    private final ReleaseFeed feed;

    public UpdateChecker(ReleaseContract contract, int installedVersionCode, ReleaseFeed feed) {
        this.contract = contract;
        this.installedVersionCode = installedVersionCode;
        this.feed = feed;
    }

    public CheckResult check() {
        try {
            return evaluate();
        } catch (IOException e) {
            String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return CheckResult.error(CheckResult.Reason.TRANSPORT_ERROR, detail);
        }
    }

    private CheckResult evaluate() throws IOException {
        Map<String, Object> release;
        try {
            release = Json.asObject(Json.parse(feed.releaseJson()), "release document");
        } catch (IllegalArgumentException malformed) {
            return CheckResult.rejected(CheckResult.Reason.MALFORMED_RELEASE, -1, "");
        }

        List<Object> assets;
        try {
            assets = Json.asArray(release.get("assets"), "release assets");
        } catch (IllegalArgumentException malformed) {
            return CheckResult.rejected(CheckResult.Reason.MALFORMED_RELEASE, -1, "");
        }

        String manifestUrl = assetUrl(assets, contract.manifestFileName());
        String apkUrl = assetUrl(assets, contract.apkAssetName());
        if (manifestUrl == null || apkUrl == null) {
            return CheckResult.rejected(CheckResult.Reason.ASSET_MISSING, -1, "");
        }

        Map<String, Object> manifest;
        int remoteVersionCode;
        String publishedDigest;
        String apkName;
        try {
            manifest = Json.asObject(Json.parse(feed.text(manifestUrl)), "version.json");
            long code = Json.requiredInteger(manifest, contract.versionCodeField());
            if (code < 1 || code > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("versionCode out of range");
            }
            remoteVersionCode = (int) code;
            publishedDigest = Json.requiredString(manifest, contract.apkSha256Field());
            apkName = Json.requiredString(manifest, contract.apkNameField());
        } catch (IllegalArgumentException malformed) {
            return CheckResult.rejected(CheckResult.Reason.MALFORMED_MANIFEST, -1, "");
        }

        // Ticket 14's accepted downgrade risk is closed here: equal or lower is never offered,
        // and no APK bytes are downloaded for such a manifest.
        if (remoteVersionCode <= installedVersionCode) {
            return CheckResult.rejected(CheckResult.Reason.REMOTE_NOT_NEWER,
                    remoteVersionCode, apkName);
        }
        if (!contract.apkAssetName().equals(apkName)) {
            return CheckResult.rejected(CheckResult.Reason.APK_NAME_MISMATCH,
                    remoteVersionCode, apkName);
        }

        String actualDigest = sha256Hex(feed.bytes(apkUrl));
        if (!actualDigest.equalsIgnoreCase(publishedDigest)) {
            return CheckResult.rejected(CheckResult.Reason.DIGEST_MISMATCH,
                    remoteVersionCode, apkName);
        }
        return CheckResult.available(remoteVersionCode, apkName);
    }

    private static String assetUrl(List<Object> assets, String wantedName) {
        for (Object entry : assets) {
            if (!(entry instanceof Map)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> asset = (Map<String, Object>) entry;
            Object name = asset.get("name");
            if (wantedName.equals(name)) {
                Object url = asset.get("browser_download_url");
                return url instanceof String && !((String) url).isEmpty() ? (String) url : null;
            }
        }
        return null;
    }

    private static String sha256Hex(byte[] bytes) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the release contract", e);
        }
        byte[] raw = digest.digest(bytes);
        StringBuilder hex = new StringBuilder(raw.length * 2);
        for (byte b : raw) {
            hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return hex.toString();
    }
}
