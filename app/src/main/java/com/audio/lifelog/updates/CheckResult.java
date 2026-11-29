package com.audio.lifelog.updates;

/** Immutable result of one update check; no Android framework type leaks into this value. */
public final class CheckResult {
    public enum Status { UPDATE_AVAILABLE, NO_UPDATE, REJECTED, ERROR }

    public enum Reason {
        NONE, REMOTE_NOT_NEWER, APK_NAME_MISMATCH, DIGEST_MISMATCH,
        ASSET_MISSING, MALFORMED_RELEASE, MALFORMED_MANIFEST, TRANSPORT_ERROR
    }

    private final Status status;
    private final Reason reason;
    private final int remoteVersionCode;
    private final String apkName;
    private final String detail;

    private CheckResult(Status status, Reason reason, int remoteVersionCode,
            String apkName, String detail) {
        this.status = status;
        this.reason = reason;
        this.remoteVersionCode = remoteVersionCode;
        this.apkName = apkName;
        this.detail = detail;
    }

    public static CheckResult available(int remoteVersionCode, String apkName) {
        return new CheckResult(Status.UPDATE_AVAILABLE, Reason.NONE, remoteVersionCode,
                apkName, "");
    }

    public static CheckResult noUpdate(int remoteVersionCode) {
        return new CheckResult(Status.NO_UPDATE, Reason.NONE, remoteVersionCode, "", "");
    }

    public static CheckResult rejected(Reason reason, int remoteVersionCode, String apkName) {
        return new CheckResult(Status.REJECTED, reason, remoteVersionCode, apkName, "");
    }

    public static CheckResult error(Reason reason, String detail) {
        return new CheckResult(Status.ERROR, reason, -1, "", detail == null ? "" : detail);
    }

    public Status status() {
        return status;
    }

    public Reason reason() {
        return reason;
    }

    public int remoteVersionCode() {
        return remoteVersionCode;
    }

    public String apkName() {
        return apkName;
    }

    public String detail() {
        return detail;
    }

    /** True only for an APK whose digest matched the published manifest. */
    public boolean installMayBeOffered() {
        return status == Status.UPDATE_AVAILABLE;
    }
}
