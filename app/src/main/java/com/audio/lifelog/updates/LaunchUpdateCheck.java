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

    private static Function<Context, ReleaseFeed> feedFactory = DEFAULT_FEED_FACTORY;
    private static Executor backgroundExecutor = DEFAULT_BACKGROUND;
    private static ApkInstallHandoff installHandoffOverride;
    private static ApkInstallHandoff lastInstallHandoff;
    private static CheckResult pendingInstall;

    private LaunchUpdateCheck() {
    }

    public static boolean updateChecksEnabled() {
        return !Boolean.getBoolean(PROPERTY_DISABLE);
    }

    /** Test seam at the HTTP transport boundary, not at an Activity collaborator. */
    public static void setFeedFactoryForTests(Function<Context, ReleaseFeed> factory) {
        feedFactory = factory == null ? DEFAULT_FEED_FACTORY : factory;
    }

    public static void setBackgroundExecutorForTests(Executor executor) {
        backgroundExecutor = executor == null ? DEFAULT_BACKGROUND : executor;
    }

    /** Test seam at the install boundary; never touched by a launch or check. */
    public static void setInstallHandoffForTests(ApkInstallHandoff handoff) {
        installHandoffOverride = handoff;
        lastInstallHandoff = handoff;
    }

    public static void resetForTests() {
        feedFactory = DEFAULT_FEED_FACTORY;
        backgroundExecutor = DEFAULT_BACKGROUND;
        installHandoffOverride = null;
        lastInstallHandoff = null;
        pendingInstall = null;
    }

    public static UpdateCheckRunner newRunner(Context context) {
        Objects.requireNonNull(context, "context");
        ReleaseContract contract = readContract(context);
        UpdateChecker checker = new UpdateChecker(contract, installedVersionCode(context),
                feedFactory.apply(context),
                new FileSystemVerifiedApkStore(context.getCacheDir()));
        UpdateMessageSink sink = new AlertDialogUpdateMessageSink(context,
                result -> acceptVerifiedUpdate(context, result));
        return new UpdateCheckRunner(checker, sink, backgroundExecutor,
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
        if (!updateChecksEnabled()) {
            return;
        }
        ApkInstallHandoff handoff = installHandoffOverride != null
                ? installHandoffOverride : createInstallHandoff(context);
        lastInstallHandoff = handoff;
        ApkInstallHandoff.HandoffOutcome outcome = handoff.handoff(result);
        // The permission screen leaves and returns to the app; keep the accepted result so the
        // Activity's resume hook can finish the same handoff without asking twice.
        pendingInstall = outcome == ApkInstallHandoff.HandoffOutcome.PERMISSION_REQUESTED
                ? result : null;
    }

    /** Completes an accepted handoff after the user returns from the permission screen. */
    public static void retryPendingInstall(Context context) {
        if (!updateChecksEnabled() || pendingInstall == null) {
            return;
        }
        ApkInstallHandoff handoff = installHandoffOverride != null
                ? installHandoffOverride : createInstallHandoff(context);
        lastInstallHandoff = handoff;
        if (!handoff.permissionGranted()) {
            // Declined or not yet granted: do not re-open the settings screen on every resume.
            return;
        }
        if (handoff.handoff(pendingInstall)
                == ApkInstallHandoff.HandoffOutcome.HANDED_OFF) {
            pendingInstall = null;
        }
    }

    /** Called by the Activity after the system installer returns. */
    public static void reportInstallResult(int resultCode) {
        if (lastInstallHandoff == null) {
            return;
        }
        if (resultCode == Activity.RESULT_OK) {
            lastInstallHandoff.onInstallFinished(InstallResult.INSTALLED);
        } else if (resultCode == Activity.RESULT_CANCELED) {
            lastInstallHandoff.onInstallFinished(InstallResult.CANCELLED);
        } else {
            lastInstallHandoff.onInstallFinished(InstallResult.FAILED);
        }
    }

    private static ApkInstallHandoff createInstallHandoff(Context context) {
        return new ApkInstallHandoff(
                new FileSystemVerifiedApkStore(context.getCacheDir()),
                new AndroidInstallPermissionGate(context),
                new ActivityInstallIntentLauncher(context));
    }

    private static ReleaseFeed productionFeed(Context context) {
        ReleaseContract contract = readContract(context);
        ReleaseEndpoint endpoint = new ReleaseEndpoint(
                API_BASE_URL, REPOSITORY_SLUG, contract.releaseTag());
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
}
