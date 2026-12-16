/**
 * Parse a release tag or version string (e.g. "v0.0.42") into numeric segments.
 * Returns null if no numeric version is present.
 */
export function parseVersion(tagOrVersion) {
  if (typeof tagOrVersion !== "string") return null;
  const cleaned = tagOrVersion.trim().replace(/^(?:desktop-)?v/i, "");
  if (!/^\d+(?:\.\d+)*$/.test(cleaned)) return null;
  return cleaned.split(".").map((n) => Number.parseInt(n, 10));
}

/**
 * Return true when remoteTag represents a strictly newer version than currentVersion.
 */
export function isNewerVersion(remoteTag, currentVersion) {
  const remote = parseVersion(remoteTag);
  const current = parseVersion(currentVersion);
  if (!remote || !current) return false;
  const len = Math.max(remote.length, current.length);
  for (let i = 0; i < len; i += 1) {
    const r = remote[i] ?? 0;
    const c = current[i] ?? 0;
    if (r > c) return true;
    if (r < c) return false;
  }
  return false;
}

const PLATFORM_EXT = {
  macos: ".dmg",
  windows: ".exe",
};

/**
 * Select the matching installer asset (.dmg on macOS, .exe on Windows) from a GitHub Release.
 */
export function selectInstallerAsset(release, platform) {
  const ext = PLATFORM_EXT[platform];
  if (!ext || !release || !Array.isArray(release.assets)) return null;
  return (
    release.assets.find(
      (asset) =>
        typeof asset?.name === "string" &&
        asset.name.toLowerCase().endsWith(ext) &&
        typeof asset?.browser_download_url === "string"
    ) ?? null
  );
}

const DEFAULT_REPO = "weiihengg/audio-lifelog";

/**
 * Detect "macos" or "windows" from navigator.userAgent / platform.
 */
export function detectDesktopPlatform(userAgent = "") {
  const ua = userAgent.toLowerCase();
  if (ua.includes("win")) return "windows";
  if (ua.includes("mac")) return "macos";
  return "unknown";
}

/**
 * Query GitHub Releases for the latest published unified release (v*) and compare
 * it against currentVersion. Every merge to main publishes one release containing
 * both the Android APK and the desktop installers. Never throws; returns a
 * structured status object.
 */
export async function checkLatestDesktopRelease({
  currentVersion,
  platform,
  fetchFn = globalThis.fetch,
  repo = DEFAULT_REPO,
} = {}) {
  try {
    const res = await fetchFn(
      `https://api.github.com/repos/${repo}/releases?per_page=20`,
      { headers: { Accept: "application/vnd.github+json" } }
    );
    if (!res.ok) {
      return {
        status: "error",
        message: `GitHub API returned ${res.status}`,
      };
    }

    const releases = await res.json();
    const unifiedReleases = (Array.isArray(releases) ? releases : []).filter(
      (r) =>
        !r.draft &&
        !r.prerelease &&
        typeof r.tag_name === "string" &&
        /^v\d/.test(r.tag_name) &&
        parseVersion(r.tag_name) !== null
    );

    if (!unifiedReleases.length) {
      return {
        status: "up-to-date",
        latestVersion: currentVersion,
        message: "No desktop releases published yet",
      };
    }

    unifiedReleases.sort((a, b) =>
      isNewerVersion(a.tag_name, b.tag_name) ? -1 : isNewerVersion(b.tag_name, a.tag_name) ? 1 : 0
    );
    const latest = unifiedReleases[0];

    if (!isNewerVersion(latest.tag_name, currentVersion)) {
      return {
        status: "up-to-date",
        latestVersion: latest.tag_name,
        message: `Up to date (v${currentVersion})`,
      };
    }

    const asset = selectInstallerAsset(latest, platform);
    return {
      status: "update-available",
      latestVersion: latest.tag_name,
      assetName: asset?.name ?? null,
      downloadUrl: asset?.browser_download_url ?? latest.html_url ?? null,
      message: `Update available: ${latest.tag_name}`,
    };
  } catch (err) {
    return {
      status: "error",
      message: err instanceof Error ? err.message : "Update check failed",
    };
  }
}
