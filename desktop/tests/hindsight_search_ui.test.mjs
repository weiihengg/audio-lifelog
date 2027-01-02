import { describe, it } from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createStore, selectActiveSession, selectVisibleSessions } from "../src/core/store.js";
import { FakeElement, installFakeDom } from "./helpers/fake_dom.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const desktopDir = path.resolve(__dirname, "..");

function makeFakeAudioOptions(onLoad, onSeek) {
  return {
    loadAudioBytes: async (_sid, fname) => {
      onLoad(fname);
      return new Uint8Array([79, 103, 103, 83]);
    },
    decodePeaks: async () => ({ peaks: [0.3, 0.7], duration: 90 }),
    createObjectUrl: () => "blob:mem-audio",
    revokeObjectUrl: () => {},
    createAudioElement: () => {
      const listeners = new Map();
      return {
        duration: 90,
        _time: 0,
        get currentTime() { return this._time; },
        set currentTime(v) {
          this._time = v;
          onSeek(v);
        },
        addEventListener(t, fn) {
          const list = listeners.get(t) ?? [];
          list.push(fn);
          listeners.set(t, list);
        },
        pause() {},
      };
    },
  };
}

describe("Hindsight Memory Search & Audio Metadata Mapping", () => {
  it("local search matches uploaded and processed recordings by mapped metadata fields", () => {
    const uploaded = {
      session_id: "rec_1001",
      stage: "Incoming",
      files: [{ filename: "part_001.opus", size_bytes: 2048 }],
      metadata: {
        network_name: "Campus_5G",
        codec: "opus",
        orientation_mode: "FACE_DOWN",
        recorded_at: "2026-12-15T10:00:00Z",
        primary_audio_sha256: "abc123def456",
        hindsight_document_id: "audio-lifelog:rec_1001",
        tags: ["source:audio-lifelog", "network:campus_5g"],
      },
    };
    const archived = {
      session_id: "rec_1002",
      stage: "Archive",
      has_transcript: true,
      files: [{ filename: "part_001.m4a", size_bytes: 4096 }],
      metadata: {
        network_name: "Home_WiFi",
        codec: "aac",
        language: "ja",
        primary_audio_sha256: "999888777666",
        hindsight_document_id: "audio-lifelog:rec_1002",
        tags: ["source:audio-lifelog", "lang:ja"],
      },
    };

    assert.deepEqual(
      selectVisibleSessions(createStore({ nav: "inbox", search: "campus_5g", sessions: [uploaded, archived] }).getState()).map((s) => s.session_id),
      ["rec_1001"]
    );
    assert.deepEqual(
      selectVisibleSessions(createStore({ nav: "inbox", search: "abc123", sessions: [uploaded, archived] }).getState()).map((s) => s.session_id),
      ["rec_1001"]
    );
    assert.deepEqual(
      selectVisibleSessions(createStore({ nav: "notes", search: "lang:ja", sessions: [uploaded, archived] }).getState()).map((s) => s.session_id),
      ["rec_1002"]
    );
  });

  it("CSS hides .list-pane[hidden] and main.js guards ArrowUp/ArrowDown and Cmd+F", () => {
    const layoutCss = fs.readFileSync(path.join(desktopDir, "src/styles/layout.css"), "utf8");
    assert.match(layoutCss, /\.list-pane\[hidden\]\s*\{[^}]*display:\s*none/i);
    const mainJs = fs.readFileSync(path.join(desktopDir, "src/main.js"), "utf8");
    assert.match(mainJs, /settingsDialog\?\.open\s*\|\|\s*store\.getState\(\)\.nav\s*===\s*"memory"/);
    assert.match(mainJs, /e\.key\.toLowerCase\(\)\s*===\s*"f"[\s\S]{0,60}settingsDialog\?\.open/);
  });

  it("Ask Memory disables controls when off, handles filters/radios/races/errors, jumps to audio/notes, and renders metadata", async () => {
    const restore = installFakeDom();
    const { ipc } = await import("../src/core/ipc.js");
    const origQuery = ipc.queryHindsight;
    try {
      const { mountMemorySearch } = await import("../src/views/memory_search.js");
      const { mountInspector } = await import("../src/views/inspector.js");

      const multiSession = {
        session_id: "2026-12-15_lecture_01",
        stage: "Archive",
        has_transcript: true,
        has_summary_txt: true,
        files: [
          { filename: "part_001.opus", size_bytes: 1024 },
          { filename: "part_002.opus", size_bytes: 2048 },
          { filename: "transcript.json", size_bytes: 512 },
        ],
        metadata: {
          source: "android_upload",
          recorded_at: "2026-12-15T10:00:00Z",
          total_duration_s: 210,
          network_name: "Campus_5G",
          orientation_mode: "FACE_DOWN",
          codec: "opus",
          language: "en",
          primary_audio_file: "part_001.opus",
          primary_audio_sha256: "a".repeat(64),
          hindsight_document_id: "audio-lifelog:2026-12-15_lecture_01",
          tags: ["source:audio-lifelog", "network:campus_5g"],
        },
      };
      const notesOnlySession = {
        session_id: "2026-12-16_notes_only",
        stage: "Archive",
        has_transcript: true,
        has_summary_txt: true,
        metadata_error: "invalid JSON at line 1",
        files: [{ filename: "transcript.json", size_bytes: 256 }],
        metadata: null,
      };

      const openedSettings = [];
      const openResultCalls = [];
      const store = createStore({
        nav: "memory",
        sessions: [multiSession, notesOnlySession],
        hindsightConfig: { enabled: false },
      });
      const memEl = new FakeElement("section");
      const memView = mountMemorySearch(memEl, store, {
        onOpenSettings: (tab) => openedSettings.push(tab),
        onOpenResult: (hit, action) => openResultCalls.push({ id: hit.id, action }),
      });
      const inspEl = new FakeElement("main");
      let loadedFilename = "";
      let soughtTo = null;
      const renderInspector = mountInspector(inspEl, store, {
        onTranscribe() {},
        onSummarize() {},
        onImport() {},
        onOpenSettings() {},
        audioPlayerOptions: makeFakeAudioOptions(
          (fname) => { loadedFilename = fname; },
          (v) => { soughtTo = v; }
        ),
      });

      // Disabled state: calm setup copy, disabled controls, Configure Memory button
      memView.render(store.getState());
      renderInspector(store.getState());
      assert.match(inspEl.textContent, /Turn on Memory in Settings/i);
      assert.equal(memEl.querySelector("#memory-search-input").disabled, true);
      assert.equal(memEl.querySelector("#memory-filter-network").disabled, true);
      assert.equal(memEl.querySelector("#memory-filter-tag").disabled, true);
      assert.equal(memEl.querySelector("#memory-filter-budget").disabled, true);
      for (const radio of memEl.querySelectorAll('[role="radio"]')) {
        assert.equal(radio.disabled, true);
      }
      assert.doesNotMatch(memEl.textContent, /\bHindsight\b/i);
      const cfgBtn = memEl.querySelectorAll("button").find((b) => /Configure Memory/i.test(b.textContent));
      assert.ok(cfgBtn);
      await cfgBtn.click();
      assert.deepEqual(openedSettings, ["memory"]);

      // Enable & test radiogroup roving tabindex + ArrowRight/ArrowLeft switching
      store.setState({ hindsightConfig: { enabled: true } });
      memView.render(store.getState());
      const [recallRadio, reflectRadio] = memEl.querySelectorAll('[role="radio"]');
      assert.equal(recallRadio.tabIndex, 0);
      assert.equal(reflectRadio.tabIndex, -1);
      await recallRadio.dispatchEvent("keydown", { key: "ArrowRight" });
      memView.render(store.getState());
      assert.equal(store.getState().memoryMode, "reflect");
      assert.equal(recallRadio.tabIndex, -1);
      assert.equal(reflectRadio.tabIndex, 0);
      await reflectRadio.dispatchEvent("keydown", { key: "ArrowLeft" });
      memView.render(store.getState());
      assert.equal(store.getState().memoryMode, "recall");

      // Submit Recall query with Location, Tag & Search depth filters + double-submit guard
      let queryCalls = 0;
      let resolveQuery;
      let seenPayload = null;
      ipc.queryHindsight = (payload) => {
        queryCalls += 1;
        seenPayload = payload;
        return new Promise((resolve) => { resolveQuery = resolve; });
      };

      const input = memEl.querySelector("#memory-search-input");
      input.value = "Biot number";
      await input.dispatchEvent("input");
      const netInput = memEl.querySelector("#memory-filter-network");
      netInput.value = "Campus_5G";
      await netInput.dispatchEvent("input");
      const tagInput = memEl.querySelector("#memory-filter-tag");
      tagInput.value = "lecture, english";
      await tagInput.dispatchEvent("input");
      const budgetSel = memEl.querySelector("#memory-filter-budget");
      budgetSel.value = "high";
      await budgetSel.dispatchEvent("change");
      memView.render(store.getState());

      const form = memEl.querySelector("form");
      const firstSubmit = form.dispatchEvent("submit");
      memView.render(store.getState());
      assert.equal(store.getState().memoryLoading, true);
      assert.equal(memEl.querySelectorAll("button").find((b) => b.type === "submit").disabled, true);
      assert.equal(recallRadio.disabled, true);
      await form.dispatchEvent("submit");
      assert.equal(queryCalls, 1, "duplicate submit while searching must be ignored");
      assert.equal(seenPayload.networkFilter, "Campus_5G");
      assert.deepEqual(seenPayload.tags, ["lecture", "english"]);
      assert.equal(seenPayload.budget, "high");

      resolveQuery({
        mode: "recall",
        query: "Biot number",
        bank_id: "lifelog",
        latency_ms: 42,
        answer: null,
        abstained: false,
        results: [
          {
            id: "mem_1",
            text: "[02:15] [part_002.opus] Review Biot number examples",
            matched_session_id: "2026-12-15_lecture_01",
            matched_stage: "Archive",
            matched_by: "document_id",
            original_audio: {
              session_id: "2026-12-15_lecture_01",
              stage: "Archive",
              filename: "part_002.opus",
              size_bytes: 2048,
              integrity: "verified",
              session_offset_s: 135,
              part_offset_s: 15,
              recorded_at: "2026-12-15T10:02:00Z",
              duration_s: 90,
              network_name: "Campus_5G",
              codec: "opus",
              language: "en",
              available: true,
            },
            session_metadata: multiSession.metadata,
          },
          {
            id: "mem_notes",
            text: "Transcript hit with unreadable local metadata",
            matched_session_id: "2026-12-16_notes_only",
            matched_stage: "Archive",
            matched_by: "session_id",
            metadata_error: "invalid JSON at line 1",
            original_audio: {
              session_id: "2026-12-16_notes_only",
              stage: "Archive",
              filename: "part_001.opus",
              size_bytes: 0,
              integrity: "missing",
              available: false,
            },
          },
          {
            id: "mem_2",
            text: "Pruned recording mention",
            matched_session_id: null,
            original_audio: {
              session_id: "2026-11-01_old",
              stage: "Missing",
              filename: "part_001.opus",
              size_bytes: 0,
              integrity: "missing",
              available: false,
            },
          },
        ],
      });
      await firstSubmit;
      memView.render(store.getState());
      assert.match(memEl.querySelector('[role="status"]').textContent, /3 matches.*42 ms/i);
      assert.match(memEl.textContent, /Verified audio/i);
      assert.match(memEl.textContent, /Local metadata file is unreadable/i);
      assert.match(memEl.textContent, /Audio not on this computer/i);

      // Typing in search input must NOT rebuild .memory-hit DOM nodes
      const hitNodeBefore = memEl.querySelector(".memory-hit");
      input.value = "Biot number updated";
      await input.dispatchEvent("input");
      memView.render(store.getState());
      assert.equal(memEl.querySelector(".memory-hit"), hitNodeBefore);

      // Play at 0:15 uses .tabular, selects transcript tab, switches to part_002.opus & seeks to 15s
      const playBtn = memEl.querySelector(".memory-open-audio-btn");
      assert.ok(playBtn);
      assert.equal(playBtn.textContent, "Play at 0:15");
      assert.match(playBtn.className, /\btabular\b/);
      await playBtn.click();
      assert.equal(selectActiveSession(store.getState())?.session_id, "2026-12-15_lecture_01");
      assert.equal(store.getState().inspectorTab, "transcript");
      renderInspector(store.getState());
      await new Promise((r) => setTimeout(r, 15));
      assert.equal(loadedFilename, "part_002.opus");
      assert.equal(soughtTo, 15);
      assert.match(inspEl.querySelector(".doc-meta-details").textContent, /Campus_5G/i);
      assert.equal(openResultCalls[0].action, "audio");

      // Files tab renders Recording metadata after file list with plain-English labels
      store.setState({ inspectorTab: "files" });
      renderInspector(store.getState());
      assert.match(inspEl.textContent, /Recording metadata/i);
      assert.match(inspEl.textContent, /Audio fingerprint/i);
      assert.match(inspEl.textContent, /Saved record ID/i);
      assert.match(inspEl.textContent, /Face down/i);

      // Open Notes switches to summary tab without setting pendingSeek and surfaces metadata_error alert
      const notesBtn = memEl.querySelector(".memory-open-notes-btn");
      assert.ok(notesBtn);
      await notesBtn.click();
      assert.equal(store.getState().memorySelectedSessionId, "2026-12-16_notes_only");
      assert.equal(store.getState().inspectorTab, "summary");
      assert.equal(store.getState().pendingSeek, null);
      renderInspector(store.getState());
      assert.match(inspEl.querySelector('[role="alert"]').textContent, /Could not read recording metadata/i);

      // Missing target audio file warns instead of seeking wrong part
      loadedFilename = "";
      soughtTo = null;
      store.setState({
        memorySelectedSessionId: "2026-12-15_lecture_01",
        pendingSeek: { sessionId: "2026-12-15_lecture_01", filename: "part_009.opus", offsetSec: 30, integrity: "unverified", nonce: 99 },
      });
      renderInspector(store.getState());
      await new Promise((r) => setTimeout(r, 15));
      assert.equal(soughtTo, null, "missing part must not seek fallback file");
      assert.match(inspEl.querySelectorAll('[role="alert"]').filter((el) => !el.hidden).map((el) => el.textContent).join(" "), /part_009\.opus.*isn't available locally/i);

      // Checksum mismatch renders persistent alert above player
      store.setState({
        pendingSeek: { sessionId: "2026-12-15_lecture_01", filename: "part_002.opus", offsetSec: 5, integrity: "mismatch", nonce: 100 },
      });
      renderInspector(store.getState());
      assert.match(inspEl.querySelectorAll('[role="alert"]').filter((el) => !el.hidden).map((el) => el.textContent).join(" "), /does not match the fingerprint/i);

      // Abstained Reflect mode + repeat-search status text
      ipc.queryHindsight = () => new Promise((resolve) => { resolveQuery = resolve; });
      const repeatSubmit = form.dispatchEvent("submit");
      memView.render(store.getState());
      assert.match(memEl.querySelector('[role="status"]').textContent, /Searching…/i);
      resolveQuery({
        mode: "reflect",
        query: "Biot number",
        bank_id: "lifelog",
        latency_ms: 120,
        answer: "",
        abstained: true,
        results: [],
      });
      await repeatSubmit;
      memView.render(store.getState());
      assert.match(memEl.querySelector('[role="status"]').textContent, /No matching memories found/i);
      assert.equal(store.getState().memorySelectedSessionId, null, "empty results must clear stale selection");

      // Mid-flight mode switch drops stale response
      let resolveStale;
      ipc.queryHindsight = () => new Promise((resolve) => { resolveStale = resolve; });
      const stalePromise = form.dispatchEvent("submit");
      memView.render(store.getState());
      store.setState({ memoryMode: "reflect", memoryLoading: false });
      memView.render(store.getState());
      resolveStale({
        mode: "recall",
        query: "stale",
        bank_id: "lifelog",
        latency_ms: 5,
        results: [{ id: "stale", text: "SHOULD NOT APPEAR", matched_session_id: "2026-12-15_lecture_01" }],
      });
      await stalePromise;
      memView.render(store.getState());
      assert.doesNotMatch(memEl.textContent, /SHOULD NOT APPEAR/);

      // IPC error clears stale results and selection
      store.setState({ memorySelectedSessionId: "2026-12-15_lecture_01" });
      ipc.queryHindsight = async () => { throw new Error("Memory server offline"); };
      await form.dispatchEvent("submit");
      memView.render(store.getState());
      assert.match(memEl.querySelector('[role="alert"]').textContent, /Memory server offline/i);
      assert.equal(store.getState().memoryResults, null);
      assert.equal(store.getState().memorySelectedSessionId, null);
    } finally {
      ipc.queryHindsight = origQuery;
      restore();
    }
  });

  it("Settings Memory tab resets cached results when disabled or bank changes", async () => {
    const restore = installFakeDom();
    const { ipc } = await import("../src/core/ipc.js");
    const origSave = ipc.saveHindsightConfig;
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const dialog = new FakeElement("dialog");
      const store = createStore({
        hindsightConfig: { enabled: true, base_url: "http://127.0.0.1:8888", bank_id: "lifelog", has_api_key: false },
        memoryResults: { mode: "recall", results: [{ id: "x", text: "cached" }] },
        memorySelectedSessionId: "rec_1",
        pendingSeek: { sessionId: "rec_1", filename: "part_001.opus", offsetSec: 3, nonce: 1 },
      });
      const modal = mountSettingsModal(dialog, store, { onRefreshAll() {} });
      modal.open("memory");
      ipc.saveHindsightConfig = async () => ({
        enabled: true,
        base_url: "http://127.0.0.1:8888",
        bank_id: "other-bank",
        has_api_key: false,
      });
      const saveBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Save");
      assert.ok(saveBtn);
      await saveBtn.click();
      assert.equal(store.getState().memoryResults, null);
      assert.equal(store.getState().memorySelectedSessionId, null);
      assert.equal(store.getState().pendingSeek, null);
    } finally {
      ipc.saveHindsightConfig = origSave;
      restore();
    }
  });
});
