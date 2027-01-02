/**
 * Parse a release tag or version string (e.g. "v0.0.42" or "v0.0.42-beta.1")
 * into numeric core segments. Returns null if no valid version is present.
 */
export function parseVersion(tagOrVersion) {
  if (typeof tagOrVersion !== "string") return null;
  const cleaned = tagOrVersion.trim().replace(/^(?:desktop-)?v/i, "");
  const withoutBuild = cleaned.split("+", 1)[0];
  const [core] = withoutBuild.split("-", 1);
  if (!/^\d+(?:\.\d+)*$/.test(core)) return null;
  return core.split(".").map((n) => Number.parseInt(n, 10));
}

function parsePrerelease(tagOrVersion) {
  if (typeof tagOrVersion !== "string") return null;
  const cleaned = tagOrVersion.trim().replace(/^(?:desktop-)?v/i, "");
  const withoutBuild = cleaned.split("+", 1)[0];
  const dashIdx = withoutBuild.indexOf("-");
  return dashIdx >= 0 ? withoutBuild.slice(dashIdx + 1) : null;
}

/**
 * Return true when remoteTag represents a strictly newer version than currentVersion.
 * Supports SemVer prerelease suffixes (e.g. 0.0.42-beta.2 > 0.0.42-beta.1, 0.0.42 > 0.0.42-beta.9).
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
  const rPre = parsePrerelease(remoteTag);
  const cPre = parsePrerelease(currentVersion);
  if (rPre === cPre) return false;
  if (rPre === null) return true; // stable > prerelease
  if (cPre === null) return false; // prerelease < stable
  const rParts = rPre.split(".");
  const cParts = cPre.split(".");
  const pLen = Math.max(rParts.length, cParts.length);
  for (let i = 0; i < pLen; i += 1) {
    const rp = rParts[i];
    const cp = cParts[i];
    if (rp === undefined) return false;
    if (cp === undefined) return true;
    const rn = /^\d+$/.test(rp) ? Number.parseInt(rp, 10) : null;
    const cn = /^\d+$/.test(cp) ? Number.parseInt(cp, 10) : null;
    if (rn !== null && cn !== null) {
      if (rn !== cn) return rn > cn;
    } else if (rp !== cp) {
      return rp > cp;
    }
  }
  return false;
}

const PLATFORM_EXT = {
  macos: ".dmg",
  windows: ".exe",
  linux: ".appimage",
};

/**
 * Select the matching installer asset (.dmg, .exe, or .AppImage) from a GitHub Release.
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
 * Detect "macos", "windows", or "linux" from navigator.userAgent.
 */
export function detectDesktopPlatform(userAgent = "") {
  const ua = userAgent.toLowerCase();
  if (ua.includes("win")) return "windows";
  if (ua.includes("mac")) return "macos";
  if (ua.includes("linux")) return "linux";
  return "unknown";
}

/**
 * Query GitHub Releases for the latest published unified release matching channel
 * ("stable" excludes prereleases; "beta" includes prereleases). Never throws.
 */
export async function checkLatestDesktopRelease({
  currentVersion,
  platform,
  channel = "stable",
  fetchFn = globalThis.fetch,
  repo = DEFAULT_REPO,
} = {}) {
  try {
    const includePrerelease = channel === "beta";
    const res = await fetchFn(
      `https://api.github.com/repos/${repo}/releases?per_page=50`,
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
        (includePrerelease || !r.prerelease) &&
        typeof r.tag_name === "string" &&
        /^v\d/.test(r.tag_name) &&
        parseVersion(r.tag_name) !== null
    );

    if (!unifiedReleases.length) {
      return {
        status: "up-to-date",
        latestVersion: currentVersion,
        message: `No ${channel} releases published yet`,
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
        message: `Up to date (${currentVersion})`,
      };
    }

    const asset = selectInstallerAsset(latest, platform);
    const expectedSha256 =
      typeof asset?.digest === "string" && asset.digest.trim().toLowerCase().startsWith("sha256:")
        ? asset.digest.trim().toLowerCase()
        : null;
    return {
      status: "update-available",
      latestVersion: latest.tag_name,
      assetName: asset?.name ?? null,
      downloadUrl: asset?.browser_download_url ?? null,
      releaseUrl: latest.html_url ?? null,
      expectedSha256,
      message: `Update available (${channel}): ${latest.tag_name}`,
    };
  } catch (err) {
    return {
      status: "error",
      message: err instanceof Error ? err.message : "Update check failed",
    };
  }
}
