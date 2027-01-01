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

  it("renders calm monochrome cards on AI Notes tab with collapsed advanced section", async () => {
    const restore = installFakeDom();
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
        },
      });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("ai");

      const cards = dialog.querySelectorAll(".settings-card");
      assert.equal(cards.length, 2, "AI Notes tab separates Summarization and Memory summary cards");
      const activePreset = cards[0]
        .querySelectorAll(".seg-btn")
        .find((b) => b.classList.contains("active"));
      assert.ok(activePreset, "oMLX preset button should be active");
      assert.match(activePreset.textContent, /oMLX/i);

      const adv = dialog.querySelector("details");
      assert.equal(adv.open, false, "Advanced section stays collapsed for known preset");
      assert.match(adv.querySelector("summary").textContent, /Advanced/i);

      const badge = cards[0].querySelector(".status-pill");
      assert.ok(badge, "Summarization card shows a single connection status badge");
      assert.equal(badge.textContent, "Not tested");

      // Clicking Configure Memory… switches to the dedicated Memory tab
      const configureMemBtn = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Configure Memory…");
      assert.ok(configureMemBtn);
      await configureMemBtn.click();
      assert.ok(dialog.querySelector("#settings-mem-bank"), "Memory tab renders dedicated Hindsight form");
    } finally {
      restore();
    }
  });

  it("makes zero background network calls on Settings open and checks local tools only on click", async () => {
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
        hindsightConfig: { enabled: true, base_url: "http://127.0.0.1:8888", bank_id: "lifelog" },
      });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("updates");

      assert.equal(fetchCalls.length, 0, "Opening Settings must never trigger background network calls");
      const toolRows = dialog.querySelectorAll(".tool-update-row");
      assert.equal(toolRows.length, LOCAL_TOOLS.length);
      assert.match(dialog.textContent, /brew upgrade ollama/i);

      const checkToolsBtn = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Check Tool Updates");
      assert.ok(checkToolsBtn);
      await checkToolsBtn.click();
      assert.equal(fetchCalls.length, LOCAL_TOOLS.length, "Explicit click fetches upstream release metadata once per tool");
      assert.match(dialog.textContent, /Latest: v1\.2\.3/i);
    } finally {
      globalThis.fetch = origFetch;
      restore();
    }
  });

  it("handles offline errors, rate limits, and unsafe release URLs in checkLocalToolUpdates", async () => {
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

    const omlxEp = resolveToolEndpoint(LOCAL_TOOLS[0], {
      llmConfig: { base_url: "http://localhost:8000/v1" },
    });
    assert.equal(omlxEp.configured, true);
    assert.equal(omlxEp.endpoint, "http://localhost:8000/v1");
  });
});
