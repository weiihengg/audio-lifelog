import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { createStore, selectNavCounts, selectVisibleSessions } from "../src/core/store.js";
import { FakeElement, installFakeDom } from "./helpers/fake_dom.mjs";

describe("Hindsight Memory UI (#119)", () => {
  it("stays quiet when disabled and exposes status pill, retry action, and duplicate-click guard when enabled", async () => {
    const restore = installFakeDom();
    try {
      const { mountInspector } = await import("../src/views/inspector.js");
      const baseSession = {
        session_id: "lecture_01",
        stage: "Archive",
        has_transcript: true,
        has_summary_txt: true,
        has_processing_error: false,
        has_extraction_error: false,
        hindsight_status: null,
        hindsight_error: null,
        has_hindsight_error: false,
        files: [{ filename: "transcript.json", size_bytes: 128 }],
      };

      // Disabled + no prior status -> zero clutter in inspector
      const store = createStore({
        nav: "notes",
        sessions: [baseSession],
        hindsightConfig: { enabled: false },
      });
      const el = new FakeElement("main");
      let retainCalls = 0;
      const render = mountInspector(el, store, {
        onTranscribe() {},
        onSummarize() {},
        onRetainMemory() {
          retainCalls += 1;
        },
        onImport() {},
        onOpenSettings() {},
      });
      render(store.getState());
      assert.equal(el.querySelector(".status-pill"), null);
      assert.equal(
        el.querySelectorAll("button").find((b) => /Save to Memory|Retry Sync|Re-index/i.test(b.textContent)),
        undefined
      );

      // Enabled + failed status -> Needs Retry count includes it, pill + Retry Sync + role=alert render
      const failedSession = {
        ...baseSession,
        hindsight_status: "failed",
        hindsight_error: "Memory server unreachable",
        has_hindsight_error: true,
      };
      store.setState({
        sessions: [failedSession],
        hindsightConfig: { enabled: true },
      });
      assert.equal(selectNavCounts(store.getState().sessions).retry, 1);
      assert.equal(selectVisibleSessions({ ...store.getState(), nav: "retry" }).length, 1);

      render(store.getState());
      assert.match(el.querySelector(".status-pill").textContent, /Sync failed/i);
      assert.match(el.querySelector('[role="alert"]').textContent, /Memory server unreachable/i);
      const retryBtn = el.querySelectorAll("button").find((b) => b.textContent === "Retry Sync");
      assert.ok(retryBtn);
      await retryBtn.click();
      assert.equal(retainCalls, 1);

      // While indexing -> disabled button with active verb & double-click ignored
      store.setJob("lecture_01", "indexing");
      render(store.getState());
      const activeBtn = el.querySelectorAll("button").find((b) => b.textContent === "Indexing…");
      assert.ok(activeBtn);
      assert.equal(activeBtn.disabled, true);
      await activeBtn.click();
      await activeBtn.click();
      assert.equal(retainCalls, 1, "clicks while indexing must not fire duplicate retain");

      // Indexed -> calm status pill + Re-index fires callback after job clears
      store.setJob("lecture_01", null);
      store.setState({
        sessions: [{ ...baseSession, hindsight_status: "indexed", has_hindsight_error: false }],
      });
      render(store.getState());
      assert.match(el.querySelector(".status-pill").textContent, /Indexed/i);
      const reindexBtn = el.querySelectorAll("button").find((b) => b.textContent === "Re-index");
      assert.ok(reindexBtn);
      await reindexBtn.click();
      assert.equal(retainCalls, 2, "Re-index must trigger retain after active job clears");
    } finally {
      restore();
    }
  });

  it("settings Memory tab validates empty bank_id, handles unreachable server, guards double clicks, and clears API key", async () => {
    const restore = installFakeDom();
    const { ipc } = await import("../src/core/ipc.js");
    const origProbe = ipc.probeHindsight;
    const origSave = ipc.saveHindsightConfig;
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const dialog = new FakeElement("dialog");
      dialog.open = false;
      dialog.showModal = () => {
        dialog.open = true;
      };
      dialog.close = () => {
        dialog.open = false;
      };

      const store = createStore({
        hindsightConfig: {
          enabled: true,
          base_url: "http://127.0.0.1:8888",
          bank_id: "lifelog",
          has_api_key: true,
          auto_retain: false,
          include_transcript: true,
          include_summary: true,
          timeout_secs: 30,
        },
      });

      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("memory");

      // 1) Test Connection with unreachable server + double-click guard while in flight
      let probeCalls = 0;
      let rejectProbe;
      ipc.probeHindsight = () => {
        probeCalls += 1;
        return new Promise((_, reject) => {
          rejectProbe = reject;
        });
      };

      const testBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Test Connection");
      assert.ok(testBtn);
      const firstProbe = testBtn.click();
      assert.equal(testBtn.disabled, true, "Test Connection must disable while in flight");
      await testBtn.click();
      assert.equal(probeCalls, 1, "double-click must not send duplicate probe");

      rejectProbe(new Error("Memory server unreachable"));
      await firstProbe;
      assert.equal(testBtn.disabled, false);
      const feedback = dialog.querySelector('[role="status"]');
      assert.equal(feedback.getAttribute("aria-live"), "polite");
      assert.match(feedback.textContent, /Memory server unreachable/i);

      // 2) Save with empty bank_id surfaces validation error
      let saveCalls = 0;
      ipc.saveHindsightConfig = async (payload) => {
        saveCalls += 1;
        if (!String(payload.bankId || "").trim()) {
          throw new Error("Memory bank cannot be empty");
        }
        return {
          ...store.getState().hindsightConfig,
          bank_id: payload.bankId,
          has_api_key: payload.clearApiKey ? false : store.getState().hindsightConfig.has_api_key,
        };
      };

      const bankInput = dialog.querySelector("#settings-mem-bank");
      bankInput.value = "";
      const saveBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Save");
      await saveBtn.click();
      assert.equal(saveCalls, 1);
      assert.match(dialog.querySelector('[role="status"]').textContent, /Memory bank cannot be empty/i);

      // 3) Clear Key + Save clears stored key and guards double clicks while saving
      bankInput.value = "lifelog";
      const clearBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Clear Key");
      assert.ok(clearBtn);
      assert.equal(clearBtn.hidden, false);
      await clearBtn.click();
      assert.equal(clearBtn.hidden, true);

      let savePayloadSeen = null;
      let resolveSave;
      ipc.saveHindsightConfig = (payload) => {
        saveCalls += 1;
        savePayloadSeen = payload;
        return new Promise((resolve) => {
          resolveSave = resolve;
        });
      };
      const firstSave = saveBtn.click();
      assert.equal(saveBtn.disabled, true, "Save must disable while in flight");
      await saveBtn.click();
      assert.equal(saveCalls, 2, "double-click must not send duplicate save");
      assert.equal(savePayloadSeen.clearApiKey, true);

      resolveSave({
        ...store.getState().hindsightConfig,
        bank_id: "lifelog",
        has_api_key: false,
      });
      await firstSave;
      assert.equal(store.getState().hindsightConfig.has_api_key, false);
      assert.match(dialog.querySelector('[role="status"]').textContent, /Saved\./i);
    } finally {
      ipc.probeHindsight = origProbe;
      ipc.saveHindsightConfig = origSave;
      restore();
    }
  });
});
