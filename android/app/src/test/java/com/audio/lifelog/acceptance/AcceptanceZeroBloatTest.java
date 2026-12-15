package com.audio.lifelog.acceptance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.audio.lifelog.settings.ChunkDuration;
import com.audio.lifelog.settings.DeskTriggerMode;
import com.audio.lifelog.settings.RetentionPolicy;
import com.audio.lifelog.settings.Settings;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stage 0 of the v0.0.3 acceptance run. Reads the canonical {@link Settings#defaults()} snapshot
 * and checked-in build/dependency manifests directly from disk.
 */
public class AcceptanceZeroBloatTest {
    @Rule
    public TemporaryFolder fallback = new TemporaryFolder();

    @Test
    public void freshDefaults_areTheZeroBloatConfiguration() throws Exception {
        Path root = AcceptanceArtifacts.v003Root(fallback.getRoot().toPath());
        Settings settings = Settings.defaults();
        assertEquals(DeskTriggerMode.FACE_UP_OR_DOWN, settings.deskTriggerMode());
        assertFalse(settings.wifiFilterEnabled());
        assertTrue(settings.allowedSsids().isEmpty());
        assertFalse(settings.transitInhibitEnabled());
        assertEquals(30L, settings.debounceSeconds());
        assertTrue(settings.nightlySyncEnabled());
        assertTrue(settings.workstation().autoMdns());
        assertEquals("", settings.workstation().host());
        assertEquals(0, settings.workstation().port());
        assertEquals(RetentionPolicy.PURGE_AFTER_48_HOURS, settings.retentionPolicy());
        assertEquals(48, settings.retentionPolicy().hours());
        assertEquals("", settings.preSharedToken());
        assertEquals(ChunkDuration.DEFAULT, settings.chunkDuration());
        assertEquals(30, settings.chunkDurationMinutes());
        assertFalse(settings.wifiAutoArmOnRejoin());
        assertFalse(settings.wifiAutoArmEffective());
        assertTrue("spec Decision 1: launch check on by default",
                settings.autoCheckUpdatesOnLaunch());

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("stage", "00-defaults");
        report.put("deskTriggerMode", settings.deskTriggerMode().name());
        report.put("wifiFilterEnabled", settings.wifiFilterEnabled());
        report.put("allowedSsids", settings.allowedSsids());
        report.put("transitInhibitEnabled", settings.transitInhibitEnabled());
        report.put("debounceSeconds", settings.debounceSeconds());
        report.put("nightlySyncEnabled", settings.nightlySyncEnabled());
        report.put("workstationAutoMdns", settings.workstation().autoMdns());
        report.put("retentionHours", settings.retentionPolicy().hours());
        report.put("preSharedTokenEmpty", settings.preSharedToken().isEmpty());
        report.put("chunkMinutes", settings.chunkDurationMinutes());
        report.put("wifiAutoArmOnRejoin", settings.wifiAutoArmOnRejoin());
        report.put("wifiAutoArmEffective", settings.wifiAutoArmEffective());
        report.put("autoCheckUpdatesOnLaunch", settings.autoCheckUpdatesOnLaunch());
        AcceptanceArtifacts.writeJson(root, "00-defaults.json", AcceptanceJson.value(report));
    }

    @Test
    public void dependencySet_hasNoCloudTelemetryOrProprietarySdk() throws Exception {
        Path root = AcceptanceArtifacts.v003Root(fallback.getRoot().toPath());
        String rootGradle = AcceptanceArtifacts.read(root, "android/build.gradle");
        String gradle = AcceptanceArtifacts.read(root, "android/app/build.gradle");
        String ingestion = AcceptanceArtifacts.read(root, "backend/requirements-ingestion.txt");
        String verifier = AcceptanceArtifacts.read(root, "backend/requirements-verify.txt");

        assertTrue("the Android plugin declaration must be present",
                rootGradle.contains("com.android.application"));
        assertTrue("the local offload dependency must be present",
                gradle.contains("androidx.work:work-runtime"));
        assertTrue("the local receiver dependency must be present", ingestion.contains("fastapi"));
        assertTrue("the local verifier dependency must be present",
                verifier.contains("faster-whisper"));

        String declarations = withoutComments(rootGradle + "\n" + gradle + "\n"
                + ingestion + "\n" + verifier);
        Pattern banned = Pattern.compile("(?i)(firebase|crashlytics|google-analytics|"
                + "google-play-services|play-services-|mixpanel|amplitude|segment\\.io|sentry|"
                + "appsflyer|appcenter|branch-io|facebook|twitter|azure-|aws-|api[_-]?key)");
        Matcher matcher = banned.matcher(declarations);
        String found = matcher.find() ? matcher.group() : "";
        assertTrue("no banned cloud/telemetry/proprietary dependency: " + found,
                found.isEmpty());

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("stage", "00-dependencies");
        report.put("files", List.of("android/build.gradle", "android/app/build.gradle",
                "backend/requirements-ingestion.txt", "backend/requirements-verify.txt"));
        report.put("bannedMatches", found);
        AcceptanceArtifacts.writeJson(root, "00-dependencies.json", AcceptanceJson.value(report));
    }

    /** Comments may explain why an API key is absent; only declarations are checked. */
    private static String withoutComments(String source) {
        StringBuilder kept = new StringBuilder();
        for (String line : source.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("#") && !trimmed.startsWith("//")) {
                kept.append(line).append('\n');
            }
        }
        return kept.toString();
    }
}
