import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  createStore,
  selectActiveSession,
  selectNavCounts,
  selectVisibleSessions,
} from "../src/core/store.js";
import {
  detectPresetId,
  formatBytes,
  formatTime,
  formatTranscript,
  humanSessionTitle,
  stageLabel,
} from "../src/core/copy.js";

describe("core/store", () => {
  const sample = [
    { session_id: "import_1700_team_sync", stage: "Incoming", files: [] },
    {
      session_id: "lecture_01",
      stage: "Archive",
      has_transcript: true,
      has_summary_txt: true,
      files: [{ filename: "summary.txt" }],
    },
    {
      session_id: "bad_note",
      stage: "Processing",
      has_processing_error: true,
      error_preview: "ffprobe error",
      files: [],
    },
  ];

  it("computes counts and filters Inbox, All Notes, Needs Retry, and search", () => {
    const counts = selectNavCounts(sample);
    assert.deepEqual(counts, { inbox: 2, notes: 1, retry: 1 });

    const store = createStore({ sessions: sample, nav: "inbox" });
    assert.equal(selectVisibleSessions(store.getState()).length, 2);

    store.setState({ nav: "notes" });
    assert.equal(selectActiveSession(store.getState())?.session_id, "lecture_01");

    store.setState({ nav: "retry" });
    assert.equal(selectVisibleSessions(store.getState())[0].session_id, "bad_note");

    store.setState({ nav: "notes", search: "summary" });
    assert.equal(selectVisibleSessions(store.getState()).length, 1);
  });

  it("never keeps a hidden recording open when search or nav filters it out", () => {
    const store = createStore({
      sessions: sample,
      nav: "inbox",
      selectedId: "import_1700_team_sync",
    });
    assert.equal(selectActiveSession(store.getState())?.session_id, "import_1700_team_sync");

    // Typing a query that matches nothing must clear the active inspector selection.
    store.setState({ search: "no-such-recording" });
    assert.equal(selectActiveSession(store.getState()), null);

    // Switching nav while a stale selectedId from another folder is set falls back to visible[0].
    store.setState({ search: "", nav: "notes" });
    assert.equal(selectActiveSession(store.getState())?.session_id, "lecture_01");
  });

  it("tracks per-session in-flight jobs without mutating prior snapshot", () => {
    const store = createStore();
    const before = store.getState();
    store.setJob("s1", "transcribing");
    assert.equal(before.inFlight.has("s1"), false);
    assert.equal(store.getState().inFlight.get("s1"), "transcribing");
    store.setJob("s1", null);
    assert.equal(store.getState().inFlight.size, 0);
  });

  it("persists updateChannel across restarts and falls back to stable on invalid values", () => {
    const mem = new Map();
    const storage = {
      getItem: (k) => (mem.has(k) ? mem.get(k) : null),
      setItem: (k, v) => mem.set(k, String(v)),
    };

    const first = createStore({ storage });
    assert.equal(first.getState().updateChannel, "stable");

    first.setState({ updateChannel: "beta" });
    const afterRestart = createStore({ storage });
    assert.equal(afterRestart.getState().updateChannel, "beta");

    storage.setItem("lifelog.updateChannel", "nightly");
    const invalidFallback = createStore({ storage });
    assert.equal(invalidFallback.getState().updateChannel, "stable");
  });
});

describe("core/copy", () => {
  it("translates technical names into calm human labels", () => {
    assert.equal(humanSessionTitle("import_170000_team_sync"), "team sync");
    assert.equal(stageLabel({ stage: "Incoming" }), "Ready to transcribe");
    assert.equal(stageLabel({ stage: "Archive", has_summary_txt: true }), "Notes ready");
    assert.equal(detectPresetId("http://127.0.0.1:11434/v1/"), "ollama");
    assert.equal(detectPresetId("http://127.0.0.1:1234/v1"), "lmstudio");
    assert.equal(detectPresetId("https://gpu.example.com/v1"), "custom");
    assert.equal(formatTime(125), "2:05");
    assert.equal(formatBytes(2048), "2.0 KB");
    assert.equal(
      formatTranscript(JSON.stringify({ segments: [{ start: 65, text: "Hello" }] })),
      "1:05  Hello"
    );
  });
});
