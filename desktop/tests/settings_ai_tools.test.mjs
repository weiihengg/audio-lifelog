import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { AI_PRESETS, detectPresetId } from "../src/core/copy.js";
import { createStore } from "../src/core/store.js";
import { LOCAL_TOOLS, checkLocalToolUpdates, resolveToolEndpoint } from "../src/local_tools.js";
import { FakeElement, installFakeDom } from "./helpers/fake_dom.mjs";

describe("AI presets & upstream local tools (#135)", () => {
  it("supports oMLX, Ollama, LM Studio, and Custom presets cleanly", () => {
    assert.deepEqual(
      AI_PRESETS.map((p) => p.id),
      ["omlx", "ollama", "lmstudio", "custom"]
    );
    assert.equal(detectPresetId("http://127.0.0.1:8000/v1"), "omlx");
    assert.equal(detectPresetId("http://localhost:8000/v1/"), "omlx");
    assert.equal(detectPresetId("HTTP://127.0.0.1:11434/v1"), "ollama");
    assert.equal(detectPresetId("http://localhost:1234/v1"), "lmstudio");
    assert.equal(detectPresetId("https://llm.internal.example/v1"), "custom");
  });

  it("renders a single Summarization card with single-line Memory link and collapses Advanced on preset switch", async () => {
    const savedCalls = [];
    const restore = installFakeDom({
      onInvoke: async (cmd, args) => {
        if (cmd === "save_hindsight_config_command") {
          savedCalls.push(args);
          return {
            enabled: Boolean(args.enabled),
            base_url: args.baseUrl,
            bank_id: args.bankId,
            has_api_key: false,
            auto_retain: Boolean(args.autoRetain),
            include_transcript: Boolean(args.includeTranscript),
            include_summary: Boolean(args.includeSummary),
          };
        }
        return null;
      },
    });
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({
        llmConfig: {
          base_url: "http://127.0.0.1:8000/v1",
          model: "mlx-community/Qwen2.5-7B-Instruct-4bit",
          has_api_key: false,
          auto_extract: true,
        },
        hindsightConfig: {
          enabled: false,
          base_url: "http://127.0.0.1:8888",
          bank_id: "lifelog",
          has_api_key: false,
          auto_retain: false,
          include_transcript: true,
          include_summary: true,
        },
      });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("ai");

      const cards = dialog.querySelectorAll(".settings-card");
      assert.equal(cards.length, 1, "AI Notes tab renders one Summarization card plus a single-line Memory link");
      const activePreset = cards[0]
        .querySelectorAll(".seg-btn")
        .find((b) => b.classList.contains("active"));
      assert.ok(activePreset, "oMLX preset button should be active");
      assert.match(activePreset.textContent, /oMLX/i);

      const adv = dialog.querySelector("details");
      assert.equal(adv.open, false, "Advanced section stays collapsed for known preset");
      assert.match(adv.querySelector("summary").textContent, /Advanced/i);

      // Switching to Custom opens Advanced; switching back to a known preset collapses it
      const segBtns = cards[0].querySelectorAll(".seg-btn");
      const customBtn = segBtns.find((b) => b.textContent === "Custom");
      const ollamaBtn = segBtns.find((b) => b.textContent === "Ollama");
      await customBtn.click();
      assert.equal(adv.open, true, "Advanced opens for Custom preset");
      await ollamaBtn.click();
      assert.equal(adv.open, false, "Advanced collapses when switching back to a known preset");

      const badge = cards[0].querySelector(".status-pill");
      assert.ok(badge, "Summarization card shows a single connection status badge");
      assert.equal(badge.textContent, "Not tested");

      // Clicking Configure Memory… switches to Memory tab and moves focus to Memory tab button
      const configureMemBtn = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Configure Memory…");
      assert.ok(configureMemBtn);
      await configureMemBtn.click();
      const memTabBtn = dialog
        .querySelectorAll('[role="tab"]')
        .find((b) => b.textContent === "Memory");
      assert.ok(memTabBtn, "Memory tab button exists");
      assert.equal(memTabBtn._focused, true, "Focus moves to Memory tab button after Configure Memory… click");

      // Preserved Memory tab controls & collapsed-when-unset key disclosure
      assert.ok(dialog.querySelector("#settings-mem-bank"), "Memory tab renders bank input");
      const memEnabledEl = dialog.querySelector("#settings-mem-enabled");
      const memAutoEl = dialog.querySelector("#settings-mem-auto");
      const memTranscriptEl = dialog.querySelector("#settings-mem-transcript");
      const memSummaryEl = dialog.querySelector("#settings-mem-summary");
      assert.ok(memEnabledEl, "Memory tab renders enabled switch");
      assert.ok(memAutoEl, "Memory tab renders auto-retain switch");
      assert.ok(memTranscriptEl, "Memory tab renders include transcript switch");
      assert.ok(memSummaryEl, "Memory tab renders include summary switch");
      assert.equal(memEnabledEl.checked, false, "enabled switch reflects false");
      assert.equal(memAutoEl.checked, false, "auto-retain switch reflects false");
      assert.equal(memTranscriptEl.checked, true, "include transcript switch reflects true");
      assert.equal(memSummaryEl.checked, true, "include summary switch reflects true");
      const memKeyDetails = dialog.querySelector("details");
      assert.equal(memKeyDetails.open, false, "Advanced (API key) collapses when no key is saved");
      const memKeyInput = dialog.querySelector("#settings-mem-key");
      assert.equal(memKeyInput.type, "password", "Memory API key input uses password masking");
      const clearKeyBtn = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Clear Key");
      assert.ok(clearKeyBtn, "Clear Key button is preserved on Memory tab");
      assert.equal(clearKeyBtn.hidden, true, "Clear Key is hidden when no key is saved");

      // When a key is saved, Advanced (API key) expands so Saved hint and Clear Key are visible
      store.setState({
        hindsightConfig: {
          ...store.getState().hindsightConfig,
          has_api_key: true,
        },
      });
      modal.open("memory");
      const memKeyDetailsSaved = dialog.querySelector("details");
      assert.equal(memKeyDetailsSaved.open, true, "Advanced (API key) expands when a key is saved");
      const clearKeyBtnSaved = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Clear Key");
      assert.equal(clearKeyBtnSaved.hidden, false, "Clear Key is visible when a key is saved");

      // Clicking Clear Key and saving passes clearApiKey: true over IPC
      await clearKeyBtnSaved.click();
      assert.equal(clearKeyBtnSaved.hidden, true, "Clear Key hides once cleared pending save");
      const saveBtn = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Save");
      assert.ok(saveBtn, "Save button exists on Memory tab");
      await saveBtn.click();
      assert.equal(savedCalls.length, 1, "Save invokes save_hindsight_config once");
      assert.equal(
        savedCalls[0].clearApiKey ?? savedCalls[0].clear_api_key,
        true,
        "Save after Clear Key sends clearApiKey: true"
      );
    } finally {
      restore();
    }
  });

  it("makes zero background network calls on AI, Memory, and Updates tabs and checks only configured tools", async () => {
    const fetchCalls = [];
    const origFetch = globalThis.fetch;
    globalThis.fetch = async (url) => {
      fetchCalls.push(String(url));
      return {
        ok: true,
        status: 200,
        json: async () => ({
          tag_name: "v1.2.3",
          html_url: "https://github.com/ollama/ollama/releases/tag/v1.2.3",
        }),
      };
    };
    const restore = installFakeDom();
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({
        status: { version: "0.0.9" },
        llmConfig: { base_url: "http://127.0.0.1:8000/v1", model: "", has_api_key: false, auto_extract: false },
        hindsightConfig: { enabled: false, base_url: "http://127.0.0.1:8888", bank_id: "lifelog" },
      });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("ai");
      modal.open("memory");
      modal.open("updates");

      assert.equal(fetchCalls.length, 0, "Opening AI, Memory, or Updates must never trigger background network calls");
      const toolRows = dialog.querySelectorAll(".tool-update-row");
      assert.equal(toolRows.length, LOCAL_TOOLS.length);
      assert.match(dialog.textContent, /brew upgrade ollama/i);

      const checkToolsBtn = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Check Tool Updates");
      assert.ok(checkToolsBtn);
      await checkToolsBtn.click();
      assert.equal(fetchCalls.length, 1, "Explicit click fetches only configured tools (oMLX here, not unconfigured Hindsight/Ollama)");
      assert.match(fetchCalls[0], /jundot\/omlx/);
      assert.match(dialog.textContent, /Latest: v1\.2\.3/i);
      const checkBtnAfterOk = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Check Tool Updates");
      assert.equal(
        checkBtnAfterOk._focused,
        true,
        "Check Tool Updates restores keyboard focus after re-render"
      );

      // Zero configured tools makes 0 fetch calls and clears stale toolUpdatesMap
      fetchCalls.length = 0;
      store.setState({
        llmConfig: { base_url: "https://llm.internal.example/v1", model: "", has_api_key: false, auto_extract: false },
        hindsightConfig: { enabled: false, base_url: "http://127.0.0.1:8888", bank_id: "lifelog" },
      });
      modal.open("updates");
      assert.doesNotMatch(
        dialog.textContent,
        /Latest: v1\.2\.3/i,
        "Unconfigured oMLX row must not retain stale Latest line after config change"
      );
      const checkBtnNone = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Check Tool Updates");
      await checkBtnNone.click();
      assert.equal(fetchCalls.length, 0, "Zero configured tools performs zero GitHub API requests");
      assert.match(dialog.textContent, /No preset-matched local tools are configured/i);
      assert.doesNotMatch(
        dialog.textContent,
        /Latest: v1\.2\.3/i,
        "Recheck with zero configured tools leaves no stale Latest line"
      );
      const checkBtnNoneAfter = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Check Tool Updates");
      assert.equal(
        checkBtnNoneAfter._focused,
        true,
        "Check Tool Updates restores keyboard focus after zero-config re-render"
      );
    } finally {
      globalThis.fetch = origFetch;
      restore();
    }
  });

  it("handles offline errors, rate limits, prereleases, drafts, and unsafe release URLs in checkLocalToolUpdates", async () => {
    const resOffline = await checkLocalToolUpdates({
      fetchFn: async () => {
        throw new Error("network down");
      },
      tools: [LOCAL_TOOLS[0]],
    });
    assert.equal(resOffline.omlx.status, "error");
    assert.match(resOffline.omlx.message, /Offline/i);

    const resRateLimit = await checkLocalToolUpdates({
      fetchFn: async () => ({ ok: false, status: 429 }),
      tools: [LOCAL_TOOLS[2]],
    });
    assert.equal(resRateLimit.ollama.status, "error");
    assert.match(resRateLimit.ollama.message, /Rate limited/i);

    const resPrereleaseFlag = await checkLocalToolUpdates({
      fetchFn: async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          tag_name: "v1.0.0-beta.1",
          prerelease: true,
          html_url: "https://github.com/ollama/ollama/releases/tag/v1.0.0-beta.1",
        }),
      }),
      tools: [LOCAL_TOOLS[2]],
    });
    assert.equal(resPrereleaseFlag.ollama.status, "skipped");
    assert.equal(resPrereleaseFlag.ollama.latestVersion, null);
    assert.match(resPrereleaseFlag.ollama.message, /prerelease/i);

    const resPrereleaseTag = await checkLocalToolUpdates({
      fetchFn: async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          tag_name: "v1.0.0-rc.2",
          prerelease: false,
          html_url: "https://github.com/ollama/ollama/releases/tag/v1.0.0-rc.2",
        }),
      }),
      tools: [LOCAL_TOOLS[2]],
    });
    assert.equal(resPrereleaseTag.ollama.status, "skipped");
    assert.equal(resPrereleaseTag.ollama.latestVersion, null);
    assert.match(resPrereleaseTag.ollama.message, /prerelease/i);

    const resDraft = await checkLocalToolUpdates({
      fetchFn: async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          tag_name: "v2.0.0",
          draft: true,
          html_url: "https://github.com/ollama/ollama/releases/tag/v2.0.0",
        }),
      }),
      tools: [LOCAL_TOOLS[2]],
    });
    assert.equal(resDraft.ollama.status, "skipped");
    assert.match(resDraft.ollama.message, /draft/i);

    const resUnsafe = await checkLocalToolUpdates({
      fetchFn: async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          tag_name: "v0.9.0",
          html_url: "http://evil.example.com/release",
        }),
      }),
      tools: [LOCAL_TOOLS[2]],
    });
    assert.equal(resUnsafe.ollama.status, "ok");
    assert.equal(
      resUnsafe.ollama.releaseUrl,
      LOCAL_TOOLS[2].releasesUrl,
      "unsafe upstream html_url falls back to static official releases URL"
    );

    const resBuildMeta = await checkLocalToolUpdates({
      fetchFn: async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          tag_name: "v1.2.3+build-1",
          prerelease: false,
          html_url: "https://github.com/ollama/ollama/releases/tag/v1.2.3+build-1",
        }),
      }),
      tools: [LOCAL_TOOLS[2]],
    });
    assert.equal(resBuildMeta.ollama.status, "ok", "Build metadata with hyphen is not a prerelease");
    assert.equal(resBuildMeta.ollama.latestVersion, "v1.2.3+build-1");

    const resPreWithMeta = await checkLocalToolUpdates({
      fetchFn: async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          tag_name: "v1.2.3-rc.1+build-2",
          prerelease: false,
          html_url: "https://github.com/ollama/ollama/releases/tag/v1.2.3-rc.1+build-2",
        }),
      }),
      tools: [LOCAL_TOOLS[2]],
    });
    assert.equal(resPreWithMeta.ollama.status, "skipped", "Prerelease with build metadata is still skipped");

    const omlxEp = resolveToolEndpoint(LOCAL_TOOLS[0], {
      llmConfig: { base_url: "http://localhost:8000/v1" },
    });
    assert.equal(omlxEp.configured, true);
    assert.equal(omlxEp.endpoint, "http://localhost:8000/v1");

    const customPortOllama = resolveToolEndpoint(LOCAL_TOOLS[2], {
      llmConfig: { base_url: "http://127.0.0.1:11435/v1" },
    });
    assert.equal(
      customPortOllama.configured,
      false,
      "Custom-port local server is not matched to the default Ollama preset"
    );
  });
});
