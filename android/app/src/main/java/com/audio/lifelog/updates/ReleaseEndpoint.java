package com.audio.lifelog.updates;

import java.util.Objects;

/**
 * Builds the configured GitHub Releases API URL. The path comes from the release contract
 * (currently {@code releases/latest}) so the app always follows the newest unified release.
 */
public final class ReleaseEndpoint {
    private final String releaseUrl;

    public ReleaseEndpoint(String apiBaseUrl, String repositorySlug, String latestReleasePath) {
        String base = Objects.requireNonNull(apiBaseUrl, "apiBaseUrl");
        String slug = Objects.requireNonNull(repositorySlug, "repositorySlug");
        String path = Objects.requireNonNull(latestReleasePath, "latestReleasePath");
        String trimmedBase = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        String trimmedPath = path.startsWith("/") ? path.substring(1) : path;
        this.releaseUrl = trimmedBase + "/repos/" + slug + "/" + trimmedPath;
    }

    public String releaseUrl() {
        return releaseUrl;
    }
}
