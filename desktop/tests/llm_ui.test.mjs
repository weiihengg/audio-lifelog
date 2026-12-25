import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  formatProbeStatus,
  formatSessionLabel,
  formatExtractionButtonLabel,
} from "../src/llm_ui.js";

describe("llm_ui helpers", () => {
  it("formats reachable probe status with latency and model count", () => {
    assert.equal(
      formatProbeStatus({ reachable: true, latency_ms: 14, models: ["a", "b"] }),
      "Reachable · 14 ms · 2 models"
    );
    assert.equal(
      formatProbeStatus({ reachable: true, latency_ms: 9, models: ["qwen2.5:7b"] }),
      "Reachable · 9 ms · 1 model"
    );
    assert.equal(formatProbeStatus({ reachable: false }), "Unreachable");
  });

  it("formats session labels with transcript and summary.txt status", () => {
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
        session_id: "sess-2",
        stage: "Archive",
        has_transcript: true,
        has_summary_txt: false,
      }),
      "sess-2 (Archive · Transcribed)"
    );
    assert.equal(
      formatSessionLabel({
        session_id: "sess-3",
        stage: "Archive",
        has_transcript: true,
        has_summary_txt: true,
      }),
      "sess-3 (Archive · Transcribed · Summary .txt)"
    );
  });

  it("switches extract button label when summary.txt already exists", () => {
    assert.equal(formatExtractionButtonLabel({ has_summary_txt: false }), "Extract .txt");
    assert.equal(formatExtractionButtonLabel({ has_summary_txt: true }), "Re-extract .txt");
  });
});
