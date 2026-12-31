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

      // While indexing -> disabled button with active verb
      store.setJob("lecture_01", "indexing");
      render(store.getState());
      const activeBtn = el.querySelectorAll("button").find((b) => b.textContent === "Indexing…");
      assert.ok(activeBtn);
      assert.equal(activeBtn.disabled, true);

      // Indexed -> calm status pill + Re-index
      store.setJob("lecture_01", null);
      store.setState({
        sessions: [{ ...baseSession, hindsight_status: "indexed", has_hindsight_error: false }],
      });
      render(store.getState());
      assert.match(el.querySelector(".status-pill").textContent, /Indexed/i);
      assert.ok(el.querySelectorAll("button").find((b) => b.textContent === "Re-index"));
    } finally {
      restore();
    }
  });
});
