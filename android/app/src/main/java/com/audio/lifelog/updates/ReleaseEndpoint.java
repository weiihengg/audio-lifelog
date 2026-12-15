package com.audio.lifelog.updates;

import java.util.Objects;

/** Builds the configured GitHub Releases endpoint; the tag comes from the release contract. */
public final class ReleaseEndpoint {
    private final String releaseUrl;

    public ReleaseEndpoint(String apiBaseUrl, String repositorySlug, String releaseTag) {
        String base = Objects.requireNonNull(apiBaseUrl, "apiBaseUrl");
        String slug = Objects.requireNonNull(repositorySlug, "repositorySlug");
        String tag = Objects.requireNonNull(releaseTag, "releaseTag");
        String trimmedBase = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.releaseUrl = trimmedBase + "/repos/" + slug + "/releases/tags/" + tag;
    }

    public String releaseUrl() {
        return releaseUrl;
    }
}
