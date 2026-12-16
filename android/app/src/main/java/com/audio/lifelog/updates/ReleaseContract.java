package com.audio.lifelog.updates;

import java.util.Map;

/**
 * The language-neutral release contract read from the bundled copy of release-contract.json.
 * The root JSON is the single owner; this value object only exposes its six names so neither the
 * publisher nor the updater repeats a literal.
 */
public final class ReleaseContract {
    private final String versionCodeField;
    private final String apkSha256Field;
    private final String apkNameField;
    private final String manifestFileName;
    private final String latestReleasePath;
    private final String apkAssetName;

    private ReleaseContract(String versionCodeField, String apkSha256Field, String apkNameField,
            String manifestFileName, String latestReleasePath, String apkAssetName) {
        this.versionCodeField = versionCodeField;
        this.apkSha256Field = apkSha256Field;
        this.apkNameField = apkNameField;
        this.manifestFileName = manifestFileName;
        this.latestReleasePath = latestReleasePath;
        this.apkAssetName = apkAssetName;
    }

    public static ReleaseContract fromJson(String json) {
        Map<String, Object> root = Json.asObject(Json.parse(json), "release contract");
        return new ReleaseContract(
                Json.requiredString(root, "versionCodeField"),
                Json.requiredString(root, "apkSha256Field"),
                Json.requiredString(root, "apkNameField"),
                Json.requiredString(root, "manifestFileName"),
                Json.requiredString(root, "latestReleasePath"),
                Json.requiredString(root, "apkAssetName"));
    }

    public String versionCodeField() {
        return versionCodeField;
    }

    public String apkSha256Field() {
        return apkSha256Field;
    }

    public String apkNameField() {
        return apkNameField;
    }

    public String manifestFileName() {
        return manifestFileName;
    }

    public String latestReleasePath() {
        return latestReleasePath;
    }

    public String apkAssetName() {
        return apkAssetName;
    }
}
