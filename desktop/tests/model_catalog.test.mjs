import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  accuracyBarMeta,
  applyProgressEvent,
  cardActionState,
  formatEta,
  formatModelBytes,
  formatProgressSummary,
  formatSpeed,
} from "../src/core/model_catalog.js";

describe("core/model_catalog", () => {
  const sampleEntry = (overrides = {}) => ({
    spec: {
      id: "whisper-large-v3-q5_0",
      display_name: "Whisper Large v3 (q5_0)",
      total_bytes: 1081140203,
      wer_percent: 1.85,
      accuracy_percent: 98.15,
      benchmark_source: "whisper.cpp LibriSpeech benchmark",
      quantized_caveat: "q5_0 quantized; published WER is for reference weights.",
      hashes_verified: true,
      ...(overrides.spec ?? {}),
    },
    state: "not_downloaded",
    percent: 0,
    downloaded_bytes: 0,
    speed_bytes_per_sec: 0,
    eta_seconds: null,
    is_selected: false,
    ...overrides,
  });

  it("formats byte sizes, speed, ETA, and progress summary", () => {
    assert.equal(formatModelBytes(1081140203), "1.01 GiB");
    assert.equal(formatModelBytes(77691713), "74 MiB");
    assert.equal(formatSpeed(2 * 1024 * 1024), "2.0 MB/s");
    assert.equal(formatSpeed(0), "—");
    assert.equal(formatEta(75), "1m 15s left");
    assert.equal(formatEta(null), "Calculating…");
    const summary = formatProgressSummary(
      sampleEntry({
        state: "downloading",
        percent: 50,
        downloaded_bytes: 540570101,
        speed_bytes_per_sec: 10 * 1024 * 1024,
        eta_seconds: 51,
      })
    );
    assert.match(summary, /50%/);
    assert.match(summary, /516 MiB \/ 1\.01 GiB/);
    assert.match(summary, /10\.0 MB\/s/);
    assert.match(summary, /51s left/);
  });

  it("computes honest accuracy bar metadata with quantized caveat", () => {
    const meta = accuracyBarMeta(sampleEntry().spec);
    assert.equal(meta.widthPercent, 98.15);
    assert.match(meta.label, /98\.15% word accuracy \(WER 1\.85%\)/);
    assert.match(meta.caption, /LibriSpeech clean \(100% − WER\)/);
    assert.match(meta.caveat, /q5_0 quantized/);
  });

  it("enforces single-download lock, active selection, and unverified hash fail-closed states", () => {
    const notDl = cardActionState(sampleEntry(), null);
    assert.equal(notDl.primaryAction, "download");
    assert.equal(notDl.primaryDisabled, false);

    const locked = cardActionState(sampleEntry(), "whisper-small");
    assert.equal(locked.primaryDisabled, true);
    assert.match(locked.disabledReason, /Another model is downloading/);

    const downloading = cardActionState(sampleEntry({ state: "downloading" }), "whisper-large-v3-q5_0");
    assert.equal(downloading.primaryAction, "cancel");
    assert.equal(downloading.showProgress, true);

    const verifying = cardActionState(sampleEntry({ state: "verifying" }), "whisper-large-v3-q5_0");
    assert.equal(verifying.primaryDisabled, true);
    assert.equal(verifying.statusLabel, "Verifying");

    const downloaded = cardActionState(sampleEntry({ state: "downloaded", is_selected: false }), null);
    assert.equal(downloaded.primaryAction, "select");
    assert.equal(downloaded.showDelete, true);

    const active = cardActionState(sampleEntry({ state: "downloaded", is_selected: true }), null);
    assert.equal(active.isActiveState, true);
    assert.equal(active.primaryAction, null);
    assert.equal(active.primaryLabel, null);
    assert.equal(active.showVerify, true);
    assert.equal(active.statusLabel, "Active");

    const lockedForTranscribe = cardActionState(
      sampleEntry({ state: "downloaded", is_selected: true }),
      null,
      { isTranscribing: true }
    );
    assert.equal(lockedForTranscribe.deleteDisabled, true);
    assert.match(lockedForTranscribe.deleteDisabledReason, /transcription job is active/i);

    const unverified = cardActionState(
      sampleEntry({ spec: { hashes_verified: false } }),
      null
    );
    assert.equal(unverified.primaryDisabled, true);
    assert.equal(unverified.primaryLabel, "Checksum pending");
    assert.match(unverified.disabledReason, /verification/i);
  });

  it("applies progress events cleanly without mutating previous snapshots", () => {
    const snapshot = {
      models: [sampleEntry()],
      active_download_model_id: null,
    };
    const next = applyProgressEvent(snapshot, {
      model_id: "whisper-large-v3-q5_0",
      state: "downloading",
      percent: 42,
      downloaded_bytes: 450000000,
      speed_bytes_per_sec: 5000000,
      eta_seconds: 120,
    });
    assert.equal(snapshot.models[0].percent, 0);
    assert.equal(next.models[0].percent, 42);
    assert.equal(next.active_download_model_id, "whisper-large-v3-q5_0");

    const done = applyProgressEvent(next, {
      model_id: "whisper-large-v3-q5_0",
      state: "downloaded",
      percent: 100,
      downloaded_bytes: 1081140203,
      speed_bytes_per_sec: 0,
      eta_seconds: 0,
    });
    assert.equal(done.active_download_model_id, null);
    assert.equal(done.models[0].state, "downloaded");
  });
});
