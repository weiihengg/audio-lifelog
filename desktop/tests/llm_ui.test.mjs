import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  extractOrigin,
  filterSessions,
  formatExtractionButtonLabel,
  formatProbeStatus,
  formatSessionLabel,
  formatTranscriptJsonForDisplay,
  pluralize,
} from "../src/llm_ui.js";

describe("llm_ui helpers", () => {
  it("formats reachable probe status with latency, model count, and /models unsupported", () => {
    assert.equal(
      formatProbeStatus({ reachable: true, latency_ms: 14, models: ["a", "b"] }),
      "Reachable · 14 ms · 2 models"
    );
    assert.equal(
      formatProbeStatus({ reachable: true, latency_ms: 9, models: ["qwen2.5:7b"] }),
      "Reachable · 9 ms · 1 model"
    );
    assert.equal(
      formatProbeStatus({
        reachable: true,
        latency_ms: 5,
        models: [],
        models_endpoint_unsupported: true,
      }),
      "Reachable · 5 ms · /models unsupported"
    );
    assert.equal(formatProbeStatus({ reachable: false }), "Unreachable");
  });

  it("formats session labels with transcript, summary.txt, and error states", () => {
    assert.equal(
      formatSessionLabel({
        session_id: "sess-1",
        stage: "Incoming",
        has_transcript: false,
        has_summary_txt: false,
      }),
      "sess-1 (Incoming)"
    );
    assert.equal(
      formatSessionLabel({
        session_id: "sess-3",
        stage: "Archive",
        has_transcript: true,
        has_summary_txt: true,
        has_extraction_error: true,
      }),
      "sess-3 (Archive · Transcribed · Summary .txt · Extract error)"
    );
  });

  it("switches extract button label when summary.txt already exists", () => {
    assert.equal(formatExtractionButtonLabel({ has_summary_txt: false }), "Extract .txt");
    assert.equal(formatExtractionButtonLabel({ has_summary_txt: true }), "Re-extract .txt");
  });

  it("pluralizes counts, extracts origin, filters sessions, and formats transcripts", () => {
    assert.equal(pluralize(1, "session"), "1 session");
    assert.equal(pluralize(2, "session"), "2 sessions");
    assert.equal(pluralize(0, "file"), "0 files");
    assert.equal(extractOrigin("HTTP://127.0.0.1:11434/v1"), "http://127.0.0.1:11434");
    assert.equal(extractOrigin("not a url"), null);

    const sessions = [
      { session_id: "lecture-1", stage: "Incoming", files: [{ filename: "a.m4a" }] },
      { session_id: "meeting-2", stage: "Archive", files: [{ filename: "summary.txt" }] },
    ];
    assert.equal(filterSessions(sessions, { stage: "Archive" }).length, 1);
    assert.equal(filterSessions(sessions, { query: "summary" }).length, 1);

    const formatted = formatTranscriptJsonForDisplay(
      JSON.stringify({ segments: [{ start: 1.25, end: 3.5, text: "Hello world" }] })
    );
    assert.equal(formatted, "[1.3s → 3.5s] Hello world");
  });
});
