import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  createStore,
  fetchPhoneRecordingsWithFallback,
  selectActiveSession,
  selectNavCounts,
  selectVisibleSessions,
} from "../src/core/store.js";
import {
  detectPresetId,
  extractRecordingTimestampMs,
  formatBytes,
  formatDurationMs,
  formatTime,
  formatTranscript,
  groupRecordingsByDay,
  humanSessionTitle,
  parseTranscriptSegments,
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

  it("merges on_phone manifest entries into Inbox counts and search without duplicating local sessions (#131)", () => {
    const counts = selectNavCounts(sample, [
      { session_id: "remote_1", display_name: "Park walk", sync_status: "on_phone" },
      { session_id: "import_1700_team_sync", display_name: "Dup local", sync_status: "on_phone" },
      { session_id: "already_imported", display_name: "Done", sync_status: "imported" },
    ]);
    assert.deepEqual(counts, { inbox: 3, notes: 1, retry: 1 });

    const store = createStore({
      sessions: sample,
      phoneRecordings: [
        { session_id: "remote_1", display_name: "Park walk", recorded_at_ms: 1_798_600_000_000, sync_status: "on_phone" },
      ],
      nav: "inbox",
      search: "park",
    });
    const visible = selectVisibleSessions(store.getState());
    assert.equal(visible.length, 1);
    assert.equal(visible[0].on_phone, true);
    assert.equal(selectActiveSession(store.getState())?.session_id, "remote_1");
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

  it("groups recordings by day newest-first with Today, Yesterday, formatted date, and accurate counts (#131)", () => {
    const now = new Date(2026, 11, 30, 15, 0, 0).getTime(); // Dec 30, 2026 local
    const todayMorning = new Date(2026, 11, 30, 9, 30, 0).getTime();
    const todayNoon = new Date(2026, 11, 30, 12, 0, 0).getTime();
    const yesterday = new Date(2026, 11, 29, 18, 0, 0).getTime();
    const older = new Date(2026, 11, 20, 10, 0, 0).getTime();

    const groups = groupRecordingsByDay(
      [
        { session_id: "s_old", recorded_at_ms: older },
        { session_id: "s_today_1", recorded_at_ms: todayMorning },
        { session_id: "s_yest", recorded_at_ms: yesterday },
        { session_id: "s_today_2", recorded_at_ms: todayNoon },
        { session_id: "s_undated" },
      ],
      { now }
    );

    assert.equal(groups.length, 4);
    assert.equal(groups[0].label, "Today");
    assert.equal(groups[0].count, 2);
    assert.deepEqual(
      groups[0].items.map((i) => i.session_id),
      ["s_today_2", "s_today_1"]
    );
    assert.equal(groups[1].label, "Yesterday");
    assert.equal(groups[1].count, 1);
    assert.equal(groups[2].count, 1);
    assert.equal(groups[2].key, "2026-12-20");
    assert.equal(groups[3].label, "Earlier");
    assert.equal(groups[3].count, 1);
    assert.equal(formatDurationMs(125_000), "2:05");
    assert.equal(formatDurationMs(3_665_000), "1:01:05");
    assert.equal(formatDurationMs(null), "");
  });

  it("extracts recording timestamps from recorded_at_ms and session_id fallbacks (#131)", () => {
    const cases = [
      { name: "explicit recorded_at_ms wins", item: { session_id: "2020-01-01_x", recorded_at_ms: 1_700_000_000_000 }, expected: 1_700_000_000_000 },
      { name: "import_<seconds>_ converted to ms", item: { session_id: "import_1700000000_standup" }, expected: 1_700_000_000_000 },
      { name: "import_<ms>_ kept as ms", item: { session_id: "import_1700000000123_standup" }, expected: 1_700_000_000_123 },
      { name: "ISO YYYY-MM-DD fallback", item: { session_id: "lecture_2026-12-15_notes" }, expected: new Date(2026, 11, 15).getTime() },
      { name: "compact YYYYMMDD fallback", item: { session_id: "rec_20261214_walk" }, expected: new Date(2026, 11, 14).getTime() },
      { name: "undated returns 0", item: { session_id: "mystery_recording" }, expected: 0 },
      { name: "zero recorded_at_ms falls back to id", item: { session_id: "2026-11-05_sync", recorded_at_ms: 0 }, expected: new Date(2026, 10, 5).getTime() },
    ];
    for (const tc of cases) {
      assert.equal(extractRecordingTimestampMs(tc.item), tc.expected, tc.name);
    }
  });

  it("retains last-good phoneRecordings and surfaces error on IPC failure, then clears on recovery (#131)", async () => {
    const previous = [{ session_id: "kept_1", sync_status: "on_phone" }];
    const failed = await fetchPhoneRecordingsWithFallback(
      async () => {
        throw new Error("boom");
      },
      previous
    );
    assert.deepEqual(failed.phoneRecordings, previous);
    assert.match(failed.phoneError, /Could not load phone recordings list: Error: boom/);

    const recovered = await fetchPhoneRecordingsWithFallback(
      async () => [{ session_id: "fresh_2", sync_status: "on_phone" }],
      failed.phoneRecordings
    );
    assert.deepEqual(recovered.phoneRecordings, [{ session_id: "fresh_2", sync_status: "on_phone" }]);
    assert.equal(recovered.phoneError, "");
  });

  it("parses valid transcript segments and rejects malformed JSON or non-object docs", () => {
    assert.deepEqual(
      parseTranscriptSegments(
        JSON.stringify({ segments: [null, { start: 65, text: " Hello " }, { start: -1, text: "No ts" }] })
      ),
      [
        { start: 65, label: "1:05", text: "Hello" },
        { start: null, label: "", text: "No ts" },
      ]
    );
    assert.equal(parseTranscriptSegments("not json"), null);
    assert.equal(parseTranscriptSegments("{}"), null);
    assert.equal(parseTranscriptSegments("null"), null);
  });
});
