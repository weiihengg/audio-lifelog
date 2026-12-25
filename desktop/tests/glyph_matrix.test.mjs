import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  CENTER,
  applyRipple,
  computeGlyphBarSegments,
  deriveWorkstationGlyphState,
  isInMask,
  renderGlyphFrame,
  totalLedCount,
} from "../src/glyph_matrix.js";

describe("glyph_matrix engine", () => {
  it("uses the exact 137-LED circular mask matching Nothing Phone (4a) Pro", () => {
    assert.equal(totalLedCount(), 137);
    assert.equal(isInMask(0, 0), false);
    assert.equal(isInMask(CENTER, CENTER), true);
  });

  it("renders distinct semantic modes without leaking crimson into calm listening", () => {
    const calm = renderGlyphFrame("listening", 0.3);
    assert.equal(calm.accent[CENTER * 13 + CENTER], "green");
    assert.equal(calm.accent.some((a, i) => a === "crimson" && calm.brightness[i] > 0.05), false);

    const err = renderGlyphFrame("error", 0.3);
    assert.equal(err.accent[CENTER * 13 + CENTER], "crimson");

    const proc = renderGlyphFrame("processing", 0.3);
    assert.equal(proc.accent.includes("amber"), true);

    const ext = renderGlyphFrame("extracting", 0.3);
    assert.equal(ext.brightness[CENTER * 13 + CENTER], 1);
  });

  it("expands interactive touch ripples across the circular mask", () => {
    const base = renderGlyphFrame("listening", 0);
    const rippled = applyRipple(base, 0.35, "green");
    const activeBase = base.brightness.filter((b) => b > 0.05).length;
    const activeRipple = rippled.brightness.filter((b) => b > 0.05).length;
    assert.ok(activeRipple > activeBase);
  });

  it("derives human-centric headlines and 6-square Glyph Bar segments", () => {
    const listening = deriveWorkstationGlyphState({
      status: { port: 8765, addresses: [{ ip: "100.64.0.1", kind: "tailscale" }] },
      sessions: [],
    });
    assert.equal(listening.mode, "listening");
    assert.equal(listening.headline, "Listening calmly on :8765.");

    const extracting = deriveWorkstationGlyphState({
      status: { port: 8765 },
      inFlightActions: new Map([["s1", "extracting"]]),
    });
    assert.equal(extracting.mode, "extracting");

    const bar = computeGlyphBarSegments({
      status: { cert_sha256: "abc", storage_root: "/tmp/lifelog" },
      sessions: [{ has_summary_txt: true }],
      llmReady: true,
    });
    assert.equal(bar.length, 6);
    assert.equal(bar[0].state, "ok");
    assert.equal(bar[4].state, "ok");
    assert.equal(bar[5].state, "ok");

    const booting = computeGlyphBarSegments({ status: null });
    assert.equal(booting[0].state, "off");
    assert.equal(booting[3].state, "off");
  });
});
