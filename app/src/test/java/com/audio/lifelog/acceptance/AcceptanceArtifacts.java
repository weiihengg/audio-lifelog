package com.audio.lifelog.acceptance;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The acceptance run's file relay. Tests read and write real artifacts under
 * <code>.scratch/audio-lifelog-v002/evidence/acceptance</code>; an explicit environment override
 * lets the shell script pin that location. This is test plumbing only — no production class
 * knows the artifacts directory exists.
 */
public final class AcceptanceArtifacts {
    private static final String RELATIVE = ".scratch/audio-lifelog-v002/evidence/acceptance";

    private AcceptanceArtifacts() {
    }

    /** Artifact root, created on demand so a standalone Gradle run can also write traces. */
    public static Path root() {
        String override = System.getenv("LIFELOG_ACCEPTANCE_DIR");
        Path root = override != null && !override.isEmpty()
                ? new File(override).getAbsoluteFile().toPath()
                : findRepoRoot().resolve(RELATIVE);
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
        Path target = root().resolve(relative);
        Files.createDirectories(target.getParent());
        Files.write(target, (json + System.lineSeparator()).getBytes(StandardCharsets.UTF_8));
    }

    /** Reads either a checked-in input (repo-relative) or an artifact (acceptance-relative). */
    public static String read(String relative) throws IOException {
        Path inRepo = findRepoRoot().resolve(relative);
        Path path = Files.isRegularFile(inRepo) ? inRepo : root().resolve(relative);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    /** One string or numeric field from a flat JSON object. */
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
