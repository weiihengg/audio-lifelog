package com.audio.lifelog.updates;

import com.audio.lifelog.settings.UpdateChannel;

import java.util.Objects;

/**
 * Builds the configured GitHub Releases API URL. Stable uses the contract path
 * ({@code releases/latest}); Beta lists recent releases so prerelease tags can be considered.
 */
public final class ReleaseEndpoint {
    public static final String RELEASES_LIST_PATH = "releases?per_page=50";

    private final String releaseUrl;

    public ReleaseEndpoint(String apiBaseUrl, String repositorySlug, String latestReleasePath) {
        String base = Objects.requireNonNull(apiBaseUrl, "apiBaseUrl");
        String slug = Objects.requireNonNull(repositorySlug, "repositorySlug");
        String path = Objects.requireNonNull(latestReleasePath, "latestReleasePath");
        String trimmedBase = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        String trimmedPath = path.startsWith("/") ? path.substring(1) : path;
        this.releaseUrl = trimmedBase + "/repos/" + slug + "/" + trimmedPath;
    }

    public static ReleaseEndpoint forChannel(String apiBaseUrl, String repositorySlug,
            String latestReleasePath, UpdateChannel channel) {
        String path = channel == UpdateChannel.BETA ? RELEASES_LIST_PATH : latestReleasePath;
        return new ReleaseEndpoint(apiBaseUrl, repositorySlug, path);
    }

    public String releaseUrl() {
        return releaseUrl;
    }
}
