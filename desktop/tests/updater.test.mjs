import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  parseVersion,
  isNewerVersion,
  selectInstallerAsset,
  detectDesktopPlatform,
  checkLatestDesktopRelease,
} from "../src/updater.js";

describe("parseVersion & isNewerVersion", () => {
  it("parses unified v tags and plain versions into numeric tuples", () => {
    assert.deepEqual(parseVersion("v0.0.42"), [0, 0, 42]);
    assert.deepEqual(parseVersion("v0.1.0"), [0, 1, 0]);
    assert.deepEqual(parseVersion("0.0.42"), [0, 0, 42]);
  });

  it("detects newer versions and rejects equal or older versions", () => {
    assert.equal(isNewerVersion("v0.0.42", "0.0.8"), true);
    assert.equal(isNewerVersion("v0.0.43", "0.0.42"), true);
    assert.equal(isNewerVersion("v0.0.42", "0.0.42"), false);
    assert.equal(isNewerVersion("v0.0.10", "0.0.42"), false);
    assert.equal(isNewerVersion("latest-main", "0.0.8"), false);
  });
});

describe("selectInstallerAsset", () => {
  const sampleRelease = {
    tag_name: "v0.0.42",
    assets: [
      { name: "Audio-Lifelog Workstation_0.0.42_aarch64.dmg", browser_download_url: "https://example.com/app.dmg" },
      { name: "Audio-Lifelog Workstation_0.0.42_x64-setup.exe", browser_download_url: "https://example.com/app.exe" },
      { name: "Audio-Lifelog-Android.apk", browser_download_url: "https://example.com/app.apk" },
    ],
  };

  it("picks .dmg on macos and .exe on windows", () => {
    assert.equal(
      selectInstallerAsset(sampleRelease, "macos")?.browser_download_url,
      "https://example.com/app.dmg"
    );
    assert.equal(
      selectInstallerAsset(sampleRelease, "windows")?.browser_download_url,
      "https://example.com/app.exe"
    );
  });

  it("returns null when no matching installer exists", () => {
    assert.equal(selectInstallerAsset(sampleRelease, "linux"), null);
    assert.equal(selectInstallerAsset({ assets: [] }, "macos"), null);
  });
});

describe("checkLatestDesktopRelease", () => {
  const releasesPayload = [
    { tag_name: "latest-main", draft: false, prerelease: false, assets: [] },
    {
      tag_name: "v0.0.43",
      draft: true,
      prerelease: false,
      assets: [{ name: "draft.dmg", browser_download_url: "https://example.com/draft.dmg" }],
    },
    {
      tag_name: "v0.0.42",
      draft: false,
      prerelease: false,
      html_url: "https://github.com/weiihengg/audio-lifelog/releases/tag/v0.0.42",
      assets: [
        { name: "Audio-Lifelog_0.0.42_aarch64.dmg", browser_download_url: "https://example.com/app.dmg" },
        { name: "Audio-Lifelog_0.0.42_x64-setup.exe", browser_download_url: "https://example.com/app.exe" },
        { name: "Audio-Lifelog-Android.apk", browser_download_url: "https://example.com/app.apk" },
      ],
    },
  ];

  it("finds the latest published unified release and returns the OS asset", async () => {
    const fetchFn = async () => ({
      ok: true,
      status: 200,
      json: async () => releasesPayload,
    });
    const result = await checkLatestDesktopRelease({
      currentVersion: "0.0.8",
      platform: "macos",
      fetchFn,
    });
    assert.equal(result.status, "update-available");
    assert.equal(result.latestVersion, "v0.0.42");
    assert.equal(result.downloadUrl, "https://example.com/app.dmg");
    assert.equal(result.assetName, "Audio-Lifelog_0.0.42_aarch64.dmg");
  });

  it("returns up-to-date when current version matches or exceeds latest release", async () => {
    const fetchFn = async () => ({
      ok: true,
      status: 200,
      json: async () => releasesPayload,
    });
    const result = await checkLatestDesktopRelease({
      currentVersion: "0.0.42",
      platform: "windows",
      fetchFn,
    });
    assert.equal(result.status, "up-to-date");
    assert.equal(result.latestVersion, "v0.0.42");
  });

  it("ignores legacy rolling and draft releases", async () => {
    const fetchFn = async () => ({
      ok: true,
      status: 200,
      json: async () => releasesPayload,
    });
    const result = await checkLatestDesktopRelease({
      currentVersion: "0.0.1",
      platform: "windows",
      fetchFn,
    });
    assert.equal(result.latestVersion, "v0.0.42");
  });

  it("returns error status on non-OK HTTP response", async () => {
    const fetchFn = async () => ({ ok: false, status: 403 });
    const result = await checkLatestDesktopRelease({
      currentVersion: "0.0.8",
      platform: "macos",
      fetchFn,
    });
    assert.equal(result.status, "error");
  });

  it("supports prerelease semver ordering, beta channel, and linux detection", async () => {
    assert.equal(isNewerVersion("v0.0.42-beta.2", "0.0.42-beta.1"), true);
    assert.equal(isNewerVersion("v0.0.42", "0.0.42-beta.9"), true);
    assert.equal(isNewerVersion("v0.0.42-beta.9", "0.0.42"), false);
    assert.equal(detectDesktopPlatform("Mozilla/5.0 (X11; Linux x86_64)"), "linux");

    const fetchFn = async () => ({
      ok: true,
      status: 200,
      json: async () => [
        {
          tag_name: "v0.0.43-beta.1",
          draft: false,
          prerelease: true,
          assets: [
            { name: "App_0.0.43-beta.1_amd64.AppImage", browser_download_url: "https://example.com/app.AppImage" },
          ],
        },
        ...releasesPayload,
      ],
    });
    const betaRes = await checkLatestDesktopRelease({
      currentVersion: "0.0.42",
      platform: "linux",
      channel: "beta",
      fetchFn,
    });
    assert.equal(betaRes.status, "update-available");
    assert.equal(betaRes.latestVersion, "v0.0.43-beta.1");
    assert.equal(betaRes.downloadUrl, "https://example.com/app.AppImage");

    const stableRes = await checkLatestDesktopRelease({
      currentVersion: "0.0.42",
      platform: "linux",
      channel: "stable",
      fetchFn,
    });
    assert.equal(stableRes.status, "up-to-date");
  });

  it("extracts expectedSha256 from asset digest and keeps releaseUrl without falling back downloadUrl to html_url", async () => {
    const digest = `sha256:${"a".repeat(64)}`;
    const fetchFn = async () => ({
      ok: true,
      status: 200,
      json: async () => [
        {
          tag_name: "v0.0.50",
          draft: false,
          prerelease: false,
          html_url: "https://github.com/weiihengg/audio-lifelog/releases/tag/v0.0.50",
          assets: [
            {
              name: "Audio-Lifelog_0.0.50_aarch64.dmg",
              browser_download_url: "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.50/Audio-Lifelog_0.0.50_aarch64.dmg",
              digest,
            },
          ],
        },
      ],
    });
    const macRes = await checkLatestDesktopRelease({
      currentVersion: "0.0.42",
      platform: "macos",
      fetchFn,
    });
    assert.equal(macRes.expectedSha256, digest);
    assert.equal(macRes.releaseUrl, "https://github.com/weiihengg/audio-lifelog/releases/tag/v0.0.50");

    const linuxRes = await checkLatestDesktopRelease({
      currentVersion: "0.0.42",
      platform: "linux",
      fetchFn,
    });
    assert.equal(linuxRes.downloadUrl, null);
    assert.equal(linuxRes.releaseUrl, "https://github.com/weiihengg/audio-lifelog/releases/tag/v0.0.50");
  });
});
