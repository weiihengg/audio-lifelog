package com.audio.lifelog.updates;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import com.audio.lifelog.settings.SettingsRepository;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * Production composition root for the update flow. Reads the bundled release contract, builds the
 * configured GitHub endpoint and runs one check on a background executor, delivering any message
 * on the main executor. The install permission and install intent are reached only from
 * {@link #acceptVerifiedUpdate(Context, CheckResult)}, never from a launch or check path. The
 * {@code lifelog.updateCheck.disabled} JVM property switches off both entry points and the
 * handoff; tests inject controlled seams instead of making live requests or installs.
 */
public final class LaunchUpdateCheck {
    public static final String PROPERTY_DISABLE = "lifelog.updateCheck.disabled";
    /** Distinct from MainActivity's onboarding and battery request codes. */
    public static final int REQUEST_INSTALL = 16;
    private static final String API_BASE_URL = "https://api.github.com";
    private static final String REPOSITORY_SLUG = "weiihengg/audio-lifelog";
    private static final String CONTRACT_ASSET = "release-contract.json";
    private static final int TIMEOUT_MILLIS = 8000;

    private static final Executor DEFAULT_BACKGROUND = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "lifelog-update-check");
        thread.setDaemon(true);
        return thread;
    });
    private static final Function<Context, ReleaseFeed> DEFAULT_FEED_FACTORY =
            LaunchUpdateCheck::productionFeed;

    // One owner for all mutable check/install state. resetForTests swaps this single reference.
    private static UpdateFlow flow = new UpdateFlow();

    private LaunchUpdateCheck() {
    }

    public static boolean updateChecksEnabled() {
        return !Boolean.getBoolean(PROPERTY_DISABLE);
    }

    /** Test seam at the HTTP transport boundary, not at an Activity collaborator. */
    public static void setFeedFactoryForTests(Function<Context, ReleaseFeed> factory) {
        flow.setFeedFactory(factory);
    }

    public static void setBackgroundExecutorForTests(Executor executor) {
        flow.setBackgroundExecutor(executor);
    }

    /** Test seam at the install boundary; never touched by a launch or check. */
    public static void setInstallHandoffForTests(ApkInstallHandoff handoff) {
        flow.setInstallHandoffOverride(handoff);
    }

    public static void resetForTests() {
        flow = new UpdateFlow();
    }

    public static UpdateCheckRunner newRunner(Context context) {
        Objects.requireNonNull(context, "context");
        ReleaseContract contract = readContract(context);
        UpdateChecker checker = new UpdateChecker(contract, installedVersionCode(context),
                flow.feedFactory().apply(context),
                new FileSystemVerifiedApkStore(context.getCacheDir()));
        UpdateMessageSink sink = new AlertDialogUpdateMessageSink(context,
                result -> acceptVerifiedUpdate(context, result));
        return new UpdateCheckRunner(checker, sink, flow.backgroundExecutor(),
                context.getMainExecutor());
    }

    /** Silent launch path: off the main thread, and not started at all when the setting is off. */
    public static void startOnLaunch(Context context) {
        if (!updateChecksEnabled()) {
            return;
        }
        SettingsRepository settings = new SharedPreferencesSettingsRepository(context);
        if (!settings.load().autoCheckUpdatesOnLaunch()) {
            return;
        }
        newRunner(context).check(false);
    }

    /** The only path from an accepted update to the install handoff. */
    public static void acceptVerifiedUpdate(Context context, CheckResult result) {
        if (!updateChecksEnabled() || flow.hasActiveInstall()) {
            return;
        }
        // A pending accept or an install already handed to the OS owns the flow until the
        // installer reports back; a later accept cannot replace it or divert its result.
        flow.accept(context, result);
    }

    /**
     * Completes an accepted handoff after the user returns from the permission screen. The
     * Activity-facing context argument is retained for callers; the pending handoff owns its own
     * context-bound adapters and is resumed as-is.
     */
    public static void retryPendingInstall(Context context) {
        if (updateChecksEnabled()) {
            flow.retryPending();
        }
    }

    /** Called by the Activity after the system installer returns. */
    public static void reportInstallResult(int resultCode) {
        flow.reportInstallResult(resultCode);
    }

    private static ApkInstallHandoff createInstallHandoff(Context context) {
        return new ApkInstallHandoff(
                new FileSystemVerifiedApkStore(context.getCacheDir()),
                new AndroidInstallPermissionGate(context),
                new ActivityInstallIntentLauncher(context));
    }

    private static ReleaseFeed productionFeed(Context context) {
        ReleaseContract contract = readContract(context);
        com.audio.lifelog.settings.UpdateChannel channel =
                new SharedPreferencesSettingsRepository(context).load().updateChannel();
        ReleaseEndpoint endpoint = ReleaseEndpoint.forChannel(
                API_BASE_URL, REPOSITORY_SLUG, contract.latestReleasePath(), channel);
        return new HttpReleaseFeed(endpoint, TIMEOUT_MILLIS);
    }

    private static int installedVersionCode(Context context) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? info.getLongVersionCode() : info.versionCode;
            return code >= 1 && code <= Integer.MAX_VALUE ? (int) code : Integer.MAX_VALUE;
        } catch (PackageManager.NameNotFoundException e) {
            // Fail closed: without an installed version there is no safe comparison.
            return Integer.MAX_VALUE;
        }
    }

    private static ReleaseContract readContract(Context context) {
        try (InputStream input = context.getAssets().open(CONTRACT_ASSET)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = input.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            return ReleaseContract.fromJson(
                    new String(buffer.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("bundled " + CONTRACT_ASSET + " is missing", e);
        }
    }

    /**
     * One owner for the mutable update-flow state. A pending install keeps its handoff and result
     * together, so a later accept or a changed test override cannot resume the wrong flow. No
     * launch or check path touches the install half of this state.
     */
    private static final class UpdateFlow {
        private Function<Context, ReleaseFeed> feedFactory = DEFAULT_FEED_FACTORY;
        private Executor backgroundExecutor = DEFAULT_BACKGROUND;
        private ApkInstallHandoff handoffOverride;
        private ApkInstallHandoff lastHandoff;
        private PendingInstall pending;
        private boolean awaitingInstallResult;

        void setFeedFactory(Function<Context, ReleaseFeed> factory) {
            feedFactory = factory == null ? DEFAULT_FEED_FACTORY : factory;
        }

        Function<Context, ReleaseFeed> feedFactory() {
            return feedFactory;
        }

        void setBackgroundExecutor(Executor executor) {
            backgroundExecutor = executor == null ? DEFAULT_BACKGROUND : executor;
        }

        Executor backgroundExecutor() {
            return backgroundExecutor;
        }

        void setInstallHandoffOverride(ApkInstallHandoff handoff) {
            handoffOverride = handoff;
            // Keep the result owner anchored while an accepted install is still active.
            if (!hasActiveInstall()) {
                lastHandoff = handoff;
            }
        }

        boolean hasActiveInstall() {
            return pending != null || awaitingInstallResult;
        }

        void accept(Context context, CheckResult result) {
            ApkInstallHandoff handoff = activeHandoff(context);
            ApkInstallHandoff.HandoffOutcome outcome = handoff.handoff(result);
            pending = outcome == ApkInstallHandoff.HandoffOutcome.PERMISSION_REQUESTED
                    ? new PendingInstall(handoff, result) : null;
            awaitingInstallResult = outcome == ApkInstallHandoff.HandoffOutcome.HANDED_OFF;
        }

        void retryPending() {
            if (pending == null) {
                return;
            }
            PendingInstall accepted = pending;
            lastHandoff = accepted.handoff;
            if (!accepted.handoff.permissionGranted()) {
                // Declined or not yet granted: do not re-open the settings screen on every resume.
                return;
            }
            if (accepted.handoff.handoff(accepted.result)
                    == ApkInstallHandoff.HandoffOutcome.HANDED_OFF) {
                pending = null;
                awaitingInstallResult = true;
            }
        }

        void reportInstallResult(int resultCode) {
            awaitingInstallResult = false;
            if (lastHandoff == null) {
                return;
            }
            if (resultCode == Activity.RESULT_OK) {
                lastHandoff.onInstallFinished(InstallResult.INSTALLED);
            } else if (resultCode == Activity.RESULT_CANCELED) {
                lastHandoff.onInstallFinished(InstallResult.CANCELLED);
            } else {
                lastHandoff.onInstallFinished(InstallResult.FAILED);
            }
        }

        private ApkInstallHandoff activeHandoff(Context context) {
            ApkInstallHandoff handoff = handoffOverride != null
                    ? handoffOverride : createInstallHandoff(context);
            lastHandoff = handoff;
            return handoff;
        }

        private static final class PendingInstall {
            private final ApkInstallHandoff handoff;
            private final CheckResult result;

            PendingInstall(ApkInstallHandoff handoff, CheckResult result) {
                this.handoff = handoff;
                this.result = result;
            }
        }
    }
}
