package com.audio.lifelog.updates;

import java.util.Objects;

/** The UI-facing half of the update policy; plain messages, no Android framework dependency. */
public final class UpdateNotifier {
    private final UpdateMessageSink sink;

    public UpdateNotifier(UpdateMessageSink sink) {
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    public void notify(CheckResult result, boolean manual) {
        switch (result.status()) {
            case UPDATE_AVAILABLE:
                sink.offerInstall(result, "Update available",
                        "A newer signed build (version code " + result.remoteVersionCode()
                        + ") is verified against the published SHA-256 manifest. "
                        + "Tap Install to hand it to the system installer.");
                break;
            case ERROR:
                if (manual) {
                    sink.show("Update check", "Could not check for updates: "
                            + result.detail() + ".");
                }
                break;
            case NO_UPDATE:
                if (manual) {
                    sink.show("Update check", "You are on the latest version.");
                }
                break;
            case REJECTED:
                if (manual) {
                    sink.show("Update check", "Update rejected: " + reasonText(result.reason()));
                }
                break;
            default:
                throw new IllegalStateException("Unhandled update check status");
        }
    }

    private static String reasonText(CheckResult.Reason reason) {
        switch (reason) {
            case REMOTE_NOT_NEWER:
                return "the published build is not newer than the installed one; nothing to install.";
            case DIGEST_MISMATCH:
                return "the APK fingerprint does not match the published manifest.";
            case APK_NAME_MISMATCH:
                return "the APK name does not match the published manifest.";
            case ASSET_MISSING:
                return "the release has no version.json or APK asset.";
            case MALFORMED_RELEASE:
                return "the release response could not be read.";
            case MALFORMED_MANIFEST:
                return "the published version.json could not be read.";
            default:
                return "the published build could not be verified.";
        }
    }
}
