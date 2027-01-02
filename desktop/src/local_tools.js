import { detectPresetId } from "./core/copy.js";
import { parseVersion } from "./updater.js";

/**
 * Static definitions for external local open-source tools.
 * Zero background network calls; metadata is fetched only on explicit user click
 * for configured tools.
 */
export const LOCAL_TOOLS = [
  {
    id: "omlx",
    name: "oMLX",
    defaultEndpoint: "http://127.0.0.1:8000/v1",
    releasesUrl: "https://github.com/jundot/omlx/releases",
    githubLatestApi: "https://api.github.com/repos/jundot/omlx/releases/latest",
    homebrewCommand: null,
    updateNote: "Apple Silicon MLX server",
  },
  {
    id: "hindsight",
    name: "Hindsight",
    defaultEndpoint: "http://127.0.0.1:8888",
    releasesUrl: "https://github.com/vectorize-io/hindsight/releases",
    githubLatestApi: "https://api.github.com/repos/vectorize-io/hindsight/releases/latest",
    homebrewCommand: null,
    updateNote: "Self-hosted memory server",
  },
  {
    id: "ollama",
    name: "Ollama",
    defaultEndpoint: "http://127.0.0.1:11434/v1",
    releasesUrl: "https://github.com/ollama/ollama/releases",
    githubLatestApi: "https://api.github.com/repos/ollama/ollama/releases/latest",
    homebrewCommand: "brew upgrade ollama",
    updateNote: "Local LLM runtime",
  },
];

function isSafeGithubReleaseUrl(url) {
  if (typeof url !== "string") return false;
  const trimmed = url.trim();
  return (
    trimmed.startsWith("https://github.com/") &&
    !trimmed.includes(" ") &&
    !trimmed.includes("\n") &&
    !trimmed.includes("\r") &&
    !trimmed.includes("@")
  );
}

/**
 * Determine the displayed endpoint and whether the tool is currently configured.
 */
export function resolveToolEndpoint(tool, { llmConfig = null, hindsightConfig = null } = {}) {
  if (tool.id === "hindsight") {
    const endpoint = hindsightConfig?.base_url || tool.defaultEndpoint;
    return { endpoint, configured: Boolean(hindsightConfig?.enabled) };
  }
  const activePreset = llmConfig?.base_url ? detectPresetId(llmConfig.base_url) : null;
  if (activePreset === tool.id) {
    return { endpoint: llmConfig.base_url, configured: true };
  }
  return { endpoint: tool.defaultEndpoint, configured: false };
}

function isPrereleaseTag(tag) {
  if (typeof tag !== "string") return false;
  const cleaned = tag.trim().replace(/^(?:desktop-)?v/i, "").split("+")[0];
  return cleaned.includes("-");
}

/**
 * Opt-in upstream release metadata check for configured local tools.
 * Skips drafts and prereleases; never throws, auto-downloads, or executes commands.
 */
export async function checkLocalToolUpdates({
  fetchFn = globalThis.fetch,
  tools = LOCAL_TOOLS,
} = {}) {
  const results = await Promise.all(
    tools.map(async (tool) => {
      if (!tool.githubLatestApi) {
        return {
          id: tool.id,
          status: "manual",
          latestVersion: null,
          releaseUrl: tool.releasesUrl,
          message: "Check official releases",
        };
      }
      try {
        const res = await fetchFn(tool.githubLatestApi, {
          headers: { Accept: "application/vnd.github+json" },
        });
        if (res.status === 403 || res.status === 429) {
          return {
            id: tool.id,
            status: "error",
            latestVersion: null,
            releaseUrl: tool.releasesUrl,
            message: "Rate limited by GitHub API",
          };
        }
        if (!res.ok) {
          return {
            id: tool.id,
            status: "error",
            latestVersion: null,
            releaseUrl: tool.releasesUrl,
            message: `HTTP ${res.status}`,
          };
        }
        const data = await res.json();
        if (data?.draft === true) {
          return {
            id: tool.id,
            status: "skipped",
            latestVersion: null,
            releaseUrl: tool.releasesUrl,
            message: "No stable release (draft skipped)",
          };
        }
        const tag = typeof data?.tag_name === "string" ? data.tag_name.trim() : "";
        if (!tag || parseVersion(tag) === null) {
          return {
            id: tool.id,
            status: "error",
            latestVersion: null,
            releaseUrl: tool.releasesUrl,
            message: "Invalid release metadata",
          };
        }
        if (data?.prerelease === true || isPrereleaseTag(tag)) {
          return {
            id: tool.id,
            status: "skipped",
            latestVersion: null,
            releaseUrl: tool.releasesUrl,
            message: "No stable release (prerelease skipped)",
          };
        }
        const safeUrl = isSafeGithubReleaseUrl(data?.html_url)
          ? data.html_url.trim()
          : tool.releasesUrl;
        return {
          id: tool.id,
          status: "ok",
          latestVersion: tag,
          releaseUrl: safeUrl,
          message: `Latest: ${tag}`,
        };
      } catch {
        return {
          id: tool.id,
          status: "error",
          latestVersion: null,
          releaseUrl: tool.releasesUrl,
          message: "Offline or unreachable",
        };
      }
    })
  );
  return Object.fromEntries(results.map((r) => [r.id, r]));
}
