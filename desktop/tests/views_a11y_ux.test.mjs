import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { createStore } from "../src/core/store.js";
import { FakeElement, installFakeDom } from "./helpers/fake_dom.mjs";

const sampleStatus = {
  version: "0.0.8",
  port: 8787,
  token: "abcdef1234567890",
  cert_sha256: "a".repeat(64),
  storage_root: "/Users/test/Lifelog",
  addresses: [{ ip: "100.64.0.10", kind: "Tailscale" }],
};

describe("Desktop views: ease of use, live feedback & accessibility", () => {
  it("sidebar shows live working status, counts, and navigates cleanly", async () => {
    const restore = installFakeDom();
    try {
      const { mountSidebar } = await import("../src/views/sidebar.js");
      const store = createStore({
        status: sampleStatus,
        sessions: [
          { session_id: "s1", stage: "Incoming", files: [] },
          { session_id: "s2", stage: "Archive", has_transcript: true, files: [] },
        ],
      });
      const el = new FakeElement("aside");
      const render = mountSidebar(el, store, { onImport() {}, onOpenSettings() {} });
      render(store.getState());

      const navBtns = el.querySelectorAll(".nav-item");
      assert.equal(navBtns.length, 3);
      assert.equal(navBtns[0].getAttribute("aria-current"), "page");

      // Active job updates sidebar live status copy clearly
      store.setJob("s1", "transcribing");
      render(store.getState());
      assert.match(el.querySelector(".sidebar-status-label").textContent, /Transcribing/i);

      await navBtns[1].click();
      assert.equal(store.getState().nav, "notes");
      assert.equal(store.getState().selectedId, null);
    } finally {
      restore();
    }
  });

  it("session list shows clear empty copy when search matches nothing and marks active job", async () => {
    const restore = installFakeDom();
    try {
      const { mountSessionList } = await import("../src/views/session_list.js");
      const store = createStore({
        sessions: [{ session_id: "standup_mon", stage: "Incoming", files: [] }],
      });
      store.setJob("standup_mon", "transcribing");
      const el = new FakeElement("section");
      const list = mountSessionList(el, store);
      list.render(store.getState());

      const meta = el.querySelector(".session-row-meta");
      assert.equal(meta.textContent, "Transcribing…");
      const dot = el.querySelector(".status-dot");
      assert.equal(dot.getAttribute("aria-hidden"), "true");
      assert.equal(dot.classList.contains("amber"), true);

      store.setState({ search: "zzz-missing" });
      list.render(store.getState());
      assert.match(el.textContent, /No recordings match your search/i);
    } finally {
      restore();
    }
  });

  it("inspector labels its tablist, disables duplicate actions, and explains empty state", async () => {
    const restore = installFakeDom();
    try {
      const { mountInspector } = await import("../src/views/inspector.js");
      const store = createStore({
        sessions: [
          {
            session_id: "call_notes",
            stage: "Incoming",
            files: [{ filename: "part_001.ogg", size_bytes: 2048 }],
          },
        ],
      });
      store.setJob("call_notes", "transcribing");
      const el = new FakeElement("main");
      const render = mountInspector(el, store, {
        onTranscribe() {},
        onSummarize() {},
        onImport() {},
        onOpenSettings() {},
      });
      render(store.getState());

      const tablist = el.querySelector('[role="tablist"]');
      assert.ok(tablist, "inspector segmented control needs role=tablist");
      assert.ok(tablist.getAttribute("aria-label"), "inspector tablist needs an accessible label");

      const primaryBtn = el.querySelectorAll("button").find((b) => b.classList.contains("primary"));
      assert.equal(primaryBtn.disabled, true);
      assert.equal(primaryBtn.textContent, "Transcribing…");

      // Clearing search result with no match shows calm empty guidance instead of stale session
      store.setState({ search: "does-not-exist" });
      render(store.getState());
      assert.match(el.textContent, /Select a recording on the left/i);
    } finally {
      restore();
    }
  });

  it("settings modal exposes proper ARIA tablist, label bindings, QR label, and live feedback", async () => {
    const restore = installFakeDom();
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({
        status: sampleStatus,
        llmConfig: {
          base_url: "http://127.0.0.1:11434/v1",
          model: "qwen2.5:7b",
          has_api_key: true,
          auto_extract: false,
        },
      });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("phone");

      assert.equal(dialog.open, true);
      const tablist = dialog.querySelector('[role="tablist"]');
      assert.ok(tablist, "settings tab bar must have role=tablist");
      assert.ok(tablist.getAttribute("aria-label"), "settings tablist needs aria-label");
      const tabs = dialog.querySelectorAll('[role="tab"]');
      assert.equal(tabs.length, 4);
      assert.equal(tabs[0].getAttribute("aria-selected"), "true");
      assert.equal(tabs[1].getAttribute("aria-selected"), "false");

      const qr = dialog.querySelector(".qr-canvas");
      assert.equal(qr.getAttribute("aria-label"), "Pairing QR code");

      const labels = dialog.querySelectorAll("label");
      for (const lbl of labels) {
        const targetId = lbl.getAttribute("for");
        assert.ok(targetId, `label "${lbl.textContent}" must bind htmlFor to its control`);
        assert.ok(dialog.querySelector(`#${targetId}`), `missing control #${targetId}`);
      }

      // AI Notes tab: labels bound + feedback region announces politely
      await tabs[2].click();
      assert.equal(tabs[2].getAttribute("aria-selected"), "true");
      const aiLabels = dialog.querySelectorAll("label").filter((l) => l.getAttribute("for") || l.querySelector("input"));
      assert.ok(aiLabels.length >= 4);
      const liveRegion = dialog.querySelector('[aria-live="polite"]');
      assert.ok(liveRegion, "AI probe/save feedback must expose aria-live=polite");

      // Updates tab: feedback region announces politely
      await tabs[3].click();
      assert.ok(dialog.querySelector('[aria-live="polite"]'), "update status must expose aria-live=polite");
    } finally {
      restore();
    }
  });

  it("settings modal surfaces clipboard and token-reset errors instead of failing silently", async () => {
    const restore = installFakeDom({
      clipboardWrite: async () => {
        throw new Error("clipboard blocked");
      },
      onInvoke: async (cmd) => {
        if (cmd === "rotate_token") throw new Error("permission denied");
        return null;
      },
    });
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({ status: sampleStatus });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("phone");

      const copyBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Copy");
      await copyBtn.click();
      assert.match(store.getState().globalError, /clipboard blocked/i);

      const resetBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Reset Key");
      // First click only arms confirmation (does not call rotate_token yet)
      await resetBtn.click();
      assert.equal(resetBtn.textContent, "Confirm Reset?");
      // Second click executes and surfaces error cleanly
      await resetBtn.click();
      assert.match(store.getState().globalError, /permission denied/i);
    } finally {
      restore();
    }
  });
});
