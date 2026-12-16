import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  parseVersion,
  isNewerVersion,
  selectInstallerAsset,
  checkLatestDesktopRelease,
} from "../src/updater.js";

describe("parseVersion & isNewerVersion", () => {
  it("parses desktop-v tags and plain versions into numeric tuples", () => {
    assert.deepEqual(parseVersion("desktop-v0.0.8.42"), [0, 0, 8, 42]);
    assert.deepEqual(parseVersion("v0.0.8"), [0, 0, 8]);
    assert.deepEqual(parseVersion("0.0.8"), [0, 0, 8]);
  });

  it("detects newer build numbers and rejects equal or older versions", () => {
    assert.equal(isNewerVersion("desktop-v0.0.8.42", "0.0.8"), true);
    assert.equal(isNewerVersion("desktop-v0.0.9.1", "0.0.8.42"), true);
    assert.equal(isNewerVersion("desktop-v0.0.8.42", "0.0.8.42"), false);
    assert.equal(isNewerVersion("desktop-v0.0.8.10", "0.0.8.42"), false);
    assert.equal(isNewerVersion("latest-main", "0.0.8"), false);
  });
});

describe("selectInstallerAsset", () => {
  const sampleRelease = {
    tag_name: "desktop-v0.0.8.42",
    assets: [
      { name: "Audio-Lifelog Workstation_0.0.8_aarch64.dmg", browser_download_url: "https://example.com/app.dmg" },
      { name: "Audio-Lifelog Workstation_0.0.8_x64-setup.exe", browser_download_url: "https://example.com/app.exe" },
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
      tag_name: "desktop-v0.0.9.50",
      draft: true,
      prerelease: false,
      assets: [{ name: "draft.dmg", browser_download_url: "https://example.com/draft.dmg" }],
    },
    {
      tag_name: "desktop-v0.0.8.42",
      draft: false,
      prerelease: false,
      html_url: "https://github.com/weiihengg/audio-lifelog/releases/tag/desktop-v0.0.8.42",
      assets: [
        { name: "Audio-Lifelog_0.0.8_aarch64.dmg", browser_download_url: "https://example.com/app.dmg" },
        { name: "Audio-Lifelog_0.0.8_x64-setup.exe", browser_download_url: "https://example.com/app.exe" },
      ],
    },
  ];

  it("finds latest published desktop-v* release and returns update-available with OS asset", async () => {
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
    assert.equal(result.latestVersion, "desktop-v0.0.8.42");
    assert.equal(result.downloadUrl, "https://example.com/app.dmg");
    assert.equal(result.assetName, "Audio-Lifelog_0.0.8_aarch64.dmg");
  });

  it("returns up-to-date when current version matches or exceeds latest desktop release", async () => {
    const fetchFn = async () => ({
      ok: true,
      status: 200,
      json: async () => releasesPayload,
    });
    const result = await checkLatestDesktopRelease({
      currentVersion: "0.0.8.42",
      platform: "windows",
      fetchFn,
    });
    assert.equal(result.status, "up-to-date");
    assert.equal(result.latestVersion, "desktop-v0.0.8.42");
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
});
