package com.audio.lifelog.acceptance;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The acceptance run's file relay. v0.0.2 stages write under
 * <code>.scratch/audio-lifelog-v002/evidence/acceptance</code> (or <code>LIFELOG_ACCEPTANCE_DIR</code>),
 * while v0.0.3 stages write under <code>LIFELOG_ACCEPTANCE_V003_DIR</code> (falling back to a
 * per-test temporary folder during standalone Gradle runs). This is test plumbing only — no
 * production class knows an artifacts directory exists.
 */
public final class AcceptanceArtifacts {
    private static final String RELATIVE = ".scratch/audio-lifelog-v002/evidence/acceptance";

    /** Shared join-fixture identity used by both v0.0.2 and v0.0.3 acceptance chains. */
    public static final String SESSION = "acceptance-session";
    public static final long START_MILLIS = Instant.parse("2026-11-22T13:45:06Z").toEpochMilli();

    private AcceptanceArtifacts() {
    }

    /** v0.0.2 artifact root, created on demand so a standalone Gradle run can also write traces. */
    public static Path root() {
        return resolveRoot("LIFELOG_ACCEPTANCE_DIR", findRepoRoot().resolve(RELATIVE));
    }

    /**
     * v0.0.3 artifact root: uses <code>LIFELOG_ACCEPTANCE_V003_DIR</code> when invoked from
     * <code>scripts/acceptance-v003.sh</code>, or the caller's temporary directory in standalone
     * test runs so v0.0.2 and v0.0.3 artifacts never collide.
     */
    public static Path v003Root(Path standaloneFallback) {
        return resolveRoot("LIFELOG_ACCEPTANCE_V003_DIR", standaloneFallback);
    }

    public static boolean hasV003Dir() {
        String env = System.getenv("LIFELOG_ACCEPTANCE_V003_DIR");
        return env != null && !env.isEmpty();
    }

    private static Path resolveRoot(String envVar, Path fallback) {
        String override = System.getenv(envVar);
        Path root = override != null && !override.isEmpty()
                ? Path.of(override).toAbsolutePath()
                : fallback.toAbsolutePath();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new AssertionError("cannot create acceptance artifacts at " + root, e);
        }
        return root;
    }

    /** A checked-in repository input, never an artifact produced by the run itself. */
    public static Path source(String relative) {
        Path path = findRepoRoot().resolve(relative);
        if (!Files.isRegularFile(path)) {
            throw new AssertionError("missing repository input: " + path);
        }
        return path;
    }

    public static void writeJson(String relative, String json) throws IOException {
        writeJson(root(), relative, json);
    }

    public static void writeJson(Path root, String relative, String json) throws IOException {
        Path target = root.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.write(target, (json + System.lineSeparator()).getBytes(StandardCharsets.UTF_8));
    }

    /** Reads either a checked-in input (repo-relative) or an artifact (v0.0.2 acceptance-relative). */
    public static String read(String relative) throws IOException {
        return read(root(), relative);
    }

    /** Reads either a checked-in input (repo-relative) or an artifact under the supplied root. */
    public static String read(Path root, String relative) throws IOException {
        Path inRepo = findRepoRoot().resolve(relative);
        Path path = Files.isRegularFile(inRepo) ? inRepo : root.resolve(relative);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    /** One string, numeric or boolean field from a flat JSON object. */
    public static String field(String json, String key) {
        Matcher quoted = Pattern.compile("\"" + Pattern.quote(key)
                + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
        if (quoted.find()) {
            return quoted.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
        }
        Matcher literal = Pattern.compile("\"" + Pattern.quote(key)
                + "\"\\s*:\\s*([^,}\\s]+)").matcher(json);
        if (literal.find()) {
            return literal.group(1);
        }
        throw new AssertionError("missing JSON field " + key + " in: " + json);
    }

    private static Path findRepoRoot() {
        String fromEnvironment = System.getenv("LIFELOG_REPO_DIR");
        if (fromEnvironment != null && !fromEnvironment.isEmpty()) {
            return Path.of(fromEnvironment).toAbsolutePath();
        }
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            if (Files.isRegularFile(current.resolve("app/build.gradle"))
                    && Files.isDirectory(current.resolve(".scratch"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new AssertionError("cannot locate repository root from " + System.getProperty("user.dir"));
    }
}
