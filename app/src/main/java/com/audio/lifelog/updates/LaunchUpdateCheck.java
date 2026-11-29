package com.audio.lifelog.updates;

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
 * Production composition root for the update check. Reads the bundled release contract, builds
 * the configured GitHub endpoint and runs one check on a background executor, delivering any
 * message on the main executor. The {@code lifelog.updateCheck.disabled} JVM property lets unit
 * tests switch off both entry points; tests that do exercise the UI path inject a controlled
 * {@link ReleaseFeed} and a direct executor through the public seams below.
 */
public final class LaunchUpdateCheck {
    public static final String PROPERTY_DISABLE = "lifelog.updateCheck.disabled";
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

    public static void resetForTests() {
        feedFactory = DEFAULT_FEED_FACTORY;
        backgroundExecutor = DEFAULT_BACKGROUND;
    }

    public static UpdateCheckRunner newRunner(Context context) {
        Objects.requireNonNull(context, "context");
        ReleaseContract contract = readContract(context);
        UpdateChecker checker = new UpdateChecker(contract, installedVersionCode(context),
                feedFactory.apply(context));
        return new UpdateCheckRunner(checker, new AlertDialogUpdateMessageSink(context),
                backgroundExecutor, context.getMainExecutor());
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
