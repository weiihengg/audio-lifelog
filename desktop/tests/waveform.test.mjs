import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  audioMimeType,
  computeWaveformPeaks,
  findPrimaryAudioFile,
  formatPlayerTime,
  isAudioFilename,
  mergeChannelPeaks,
  normalizeToUint8Array,
} from "../src/core/waveform.js";

describe("core/waveform", () => {
  it("detects playable audio files deterministically and maps MIME types", () => {
    assert.equal(isAudioFilename("part_001.OPUS"), true);
    assert.equal(isAudioFilename("summary.txt"), false);
    assert.equal(audioMimeType("a.opus"), "audio/ogg");
    assert.equal(audioMimeType("a.m4a"), "audio/mp4");
    assert.equal(audioMimeType("a.wav"), "audio/wav");
    assert.equal(audioMimeType("a.mp3"), "audio/mpeg");

    const picked = findPrimaryAudioFile([
      { filename: "transcript.json", size_bytes: 100 },
      { filename: "part_002.ogg", size_bytes: 500 },
      { filename: "part_001.ogg", size_bytes: 500 },
    ]);
    assert.equal(picked.filename, "part_001.ogg");
    assert.equal(findPrimaryAudioFile([{ filename: "summary.txt" }]), null);
  });

  it("extracts real normalized peaks, keeps silence flat, and returns [] on empty input", () => {
    assert.deepEqual(computeWaveformPeaks(null, 8), []);
    assert.deepEqual(computeWaveformPeaks(new Float32Array(0), 8), []);
    assert.deepEqual(computeWaveformPeaks(new Float32Array(16), 4), [0, 0, 0, 0]);

    const speechAndSilence = new Float32Array([0.5, -0.5, 0.25, 0.0, 0.0, 0.0, 0.0, 0.0]);
    const peaks = computeWaveformPeaks(speechAndSilence, 4);
    assert.equal(peaks.length, 4);
    assert.equal(peaks[0], 1);
    assert.equal(peaks[1], 0.5);
    assert.equal(peaks[2], 0);
    assert.equal(peaks[3], 0);
  });

  it("merges stereo channels by peak without NaN propagation", () => {
    const left = new Float32Array([0, 0, 0.4, 0]);
    const right = new Float32Array([0.8, Number.NaN, 0.1, 0]);
    const merged = mergeChannelPeaks([left, right], 4);
    assert.deepEqual(merged, [1, 0, 0.5, 0]);
  });

  it("normalizes binary IPC payloads and formats elapsed/hour timestamps", () => {
    assert.deepEqual(Array.from(normalizeToUint8Array([1, 2, 3])), [1, 2, 3]);
    assert.deepEqual(
      Array.from(normalizeToUint8Array(new Uint8Array([4, 5]).buffer)),
      [4, 5]
    );
    assert.equal(formatPlayerTime(-5), "0:00");
    assert.equal(formatPlayerTime(65.8), "1:05");
    assert.equal(formatPlayerTime(3661), "1:01:01");
  });
});
