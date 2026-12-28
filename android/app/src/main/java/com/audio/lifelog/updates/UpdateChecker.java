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
 * sockets, Android UI or install permission: all release-dialogue/network I/O goes through
 * {@link ReleaseFeed}. The only other I/O is persisting bytes that already passed the digest check,
 * through the injected {@link VerifiedApkStore} (a no-op for pure logic tests).
 */
public class UpdateChecker {
    private final ReleaseContract contract;
    private final int installedVersionCode;
    private final ReleaseFeed feed;
    private final VerifiedApkStore apkStore;

    public UpdateChecker(ReleaseContract contract, int installedVersionCode, ReleaseFeed feed) {
        this(contract, installedVersionCode, feed, VerifiedApkStore.NO_OP);
    }

    public UpdateChecker(ReleaseContract contract, int installedVersionCode, ReleaseFeed feed,
            VerifiedApkStore apkStore) {
        this.contract = contract;
        this.installedVersionCode = installedVersionCode;
        this.feed = feed;
        this.apkStore = apkStore;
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
            Object parsed = Json.parse(feed.releaseJson());
            if (parsed instanceof List) {
                release = pickNewestUnifiedRelease(Json.asArray(parsed, "release list"));
                if (release == null) {
                    return CheckResult.noUpdate(installedVersionCode);
                }
            } else {
                release = Json.asObject(parsed, "release document");
            }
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

        byte[] apkBytes = feed.bytes(apkUrl);
        String actualDigest = sha256Hex(apkBytes);
        if (!actualDigest.equalsIgnoreCase(publishedDigest)) {
            return CheckResult.rejected(CheckResult.Reason.DIGEST_MISMATCH,
                    remoteVersionCode, apkName);
        }
        // Ticket 16 needs the exact bytes that just passed the digest check. Persist them now;
        // there is no second check and no re-verification in the install path.
        apkStore.save(remoteVersionCode, apkName, apkBytes);
        return CheckResult.available(remoteVersionCode, apkName);
    }

    private static Map<String, Object> pickNewestUnifiedRelease(List<Object> releases) {
        Map<String, Object> best = null;
        String bestTag = null;
        for (Object item : releases) {
            if (!(item instanceof Map)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> candidate = (Map<String, Object>) item;
            if (Boolean.TRUE.equals(candidate.get("draft"))) {
                continue;
            }
            Object rawTag = candidate.get("tag_name");
            if (!(rawTag instanceof String)) {
                continue;
            }
            String tag = (String) rawTag;
            if (parseCoreVersion(tag) == null) {
                continue;
            }
            if (bestTag == null || compareSemVer(tag, bestTag) > 0) {
                best = candidate;
                bestTag = tag;
            }
        }
        return best;
    }

    private static int[] parseCoreVersion(String tag) {
        if (tag == null) {
            return null;
        }
        String trimmed = tag.trim();
        if (trimmed.length() < 2 || (trimmed.charAt(0) != 'v' && trimmed.charAt(0) != 'V')) {
            return null;
        }
        String withoutPrefix = trimmed.substring(1);
        int dash = withoutPrefix.indexOf('-');
        String core = dash >= 0 ? withoutPrefix.substring(0, dash) : withoutPrefix;
        String[] parts = core.split("\\.", -1);
        if (parts.length == 0) {
            return null;
        }
        int[] parsed = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) {
                return null;
            }
            for (int j = 0; j < parts[i].length(); j++) {
                if (!Character.isDigit(parts[i].charAt(j))) {
                    return null;
                }
            }
            try {
                parsed[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return parsed;
    }

    private static String parsePrerelease(String tag) {
        String withoutPrefix = tag.trim().substring(1);
        int dash = withoutPrefix.indexOf('-');
        return dash >= 0 ? withoutPrefix.substring(dash + 1) : null;
    }

    private static int compareSemVer(String a, String b) {
        int[] coreA = parseCoreVersion(a);
        int[] coreB = parseCoreVersion(b);
        int maxLen = Math.max(coreA.length, coreB.length);
        for (int i = 0; i < maxLen; i++) {
            int va = i < coreA.length ? coreA[i] : 0;
            int vb = i < coreB.length ? coreB[i] : 0;
            if (va != vb) {
                return Integer.compare(va, vb);
            }
        }
        String preA = parsePrerelease(a);
        String preB = parsePrerelease(b);
        if (preA == null && preB == null) {
            return 0;
        }
        if (preA == null) {
            return 1; // stable > prerelease
        }
        if (preB == null) {
            return -1; // prerelease < stable
        }
        String[] partsA = preA.split("\\.", -1);
        String[] partsB = preB.split("\\.", -1);
        int pLen = Math.max(partsA.length, partsB.length);
        for (int i = 0; i < pLen; i++) {
            if (i >= partsA.length) {
                return -1;
            }
            if (i >= partsB.length) {
                return 1;
            }
            Integer na = tryParseInt(partsA[i]);
            Integer nb = tryParseInt(partsB[i]);
            if (na != null && nb != null) {
                if (!na.equals(nb)) {
                    return Integer.compare(na, nb);
                }
            } else {
                int cmp = partsA[i].compareTo(partsB[i]);
                if (cmp != 0) {
                    return cmp;
                }
            }
        }
        return 0;
    }

    private static Integer tryParseInt(String s) {
        if (s.isEmpty()) {
            return null;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return null;
            }
        }
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ignored) {
            return null;
        }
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
