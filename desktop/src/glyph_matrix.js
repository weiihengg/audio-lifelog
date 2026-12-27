/**
 * Shared 13x13 circular Glyph Matrix engine (137 mini-LED mask) inspired by the
 * Nothing Phone (4a) Pro Glyph Matrix + Phone (4a) 6-square Glyph Bar.
 *
 * Pure ES module so every frame invariant is unit-testable without a DOM or Canvas.
 */
export const GRID_SIZE = 13;
export const CENTER = 6;
const RADIUS_SQ = 6.45 * 6.45;

export function isInMask(x, y) {
  if (x < 0 || x >= GRID_SIZE || y < 0 || y >= GRID_SIZE) return false;
  const dx = x - CENTER;
  const dy = y - CENTER;
  return dx * dx + dy * dy <= RADIUS_SQ;
}

export function totalLedCount() {
  let count = 0;
  for (let y = 0; y < GRID_SIZE; y += 1) {
    for (let x = 0; x < GRID_SIZE; x += 1) {
      if (isInMask(x, y)) count += 1;
    }
  }
  return count;
}

function makeFrame() {
  return {
    brightness: new Float32Array(GRID_SIZE * GRID_SIZE),
    accent: new Array(GRID_SIZE * GRID_SIZE).fill("neutral"),
  };
}

function setLed(frame, x, y, val, accent = "neutral") {
  if (!isInMask(x, y)) return;
  const idx = y * GRID_SIZE + x;
  const clamped = Math.max(0, Math.min(1, val));
  if (clamped >= frame.brightness[idx]) {
    frame.brightness[idx] = clamped;
    frame.accent[idx] = accent;
  }
}

export function renderGlyphFrame(mode, phaseSeconds = 0) {
  const frame = makeFrame();
  const t = Number.isFinite(phaseSeconds) ? phaseSeconds : 0;

  if (mode === "error") {
    const pulse = 0.72 + 0.28 * Math.sin(t * 5.2);
    for (let d = -3; d <= 3; d += 1) {
      setLed(frame, CENTER + d, CENTER + d, pulse, "crimson");
      setLed(frame, CENTER + d, CENTER - d, pulse, "crimson");
    }
    return frame;
  }

  if (mode === "processing") {
    // Live Whisper equalizer bars across columns.
    for (let x = 2; x <= 10; x += 1) {
      const wave = 0.5 + 0.5 * Math.sin(t * 5.4 + x * 0.85);
      const halfH = Math.round(1 + wave * 3.5);
      for (let dy = -halfH; dy <= halfH; dy += 1) {
        const falloff = 1 - Math.abs(dy) / 6;
        setLed(frame, x, CENTER + dy, Math.max(0.28, falloff * 0.95), "amber");
      }
    }
    return frame;
  }

  if (mode === "extracting") {
    // Monochrome diagonal shimmer while local LLM distills summary.txt.
    for (let y = 0; y < GRID_SIZE; y += 1) {
      for (let x = 0; x < GRID_SIZE; x += 1) {
        if (!isInMask(x, y)) continue;
        const diag = (x + y) / 24;
        const wave = 0.5 + 0.5 * Math.sin((diag * 4.5 - t * 2.4) * Math.PI);
        if (wave > 0.45) {
          setLed(frame, x, y, wave * 0.92, "neutral");
        } else {
          setLed(frame, x, y, 0.08, "neutral");
        }
      }
    }
    // Signature crisp center square
    for (let dy = -1; dy <= 1; dy += 1) {
      for (let dx = -1; dx <= 1; dx += 1) {
        setLed(frame, CENTER + dx, CENTER + dy, dx === 0 && dy === 0 ? 1 : 0.72, "neutral");
      }
    }
    return frame;
  }

  if (mode === "incoming") {
    // Gentle downward arrow wave signaling sessions awaiting processing.
    const shift = (t * 2.2) % 3;
    for (let k = -1; k <= 1; k += 1) {
      const cy = Math.round(3 + ((k + shift) % 6));
      setLed(frame, CENTER, cy + 1, 0.9, "amber");
      setLed(frame, CENTER - 1, cy, 0.68, "amber");
      setLed(frame, CENTER + 1, cy, 0.68, "amber");
      setLed(frame, CENTER - 2, cy - 1, 0.42, "neutral");
      setLed(frame, CENTER + 2, cy - 1, 0.42, "neutral");
    }
    return frame;
  }

  // Default: calm "listening" radar sweep with forest-green center micro-LED.
  const core = 0.72 + 0.22 * Math.sin(t * 2.0);
  setLed(frame, CENTER, CENTER, core, "green");
  for (let d = 1; d <= 2; d += 1) {
    setLed(frame, CENTER - d, CENTER, 0.26, "neutral");
    setLed(frame, CENTER + d, CENTER, 0.26, "neutral");
    setLed(frame, CENTER, CENTER - d, 0.2, "neutral");
    setLed(frame, CENTER, CENTER + d, 0.2, "neutral");
  }
  const sweep = (t * 1.1) % (Math.PI * 2);
  for (let y = 0; y < GRID_SIZE; y += 1) {
    for (let x = 0; x < GRID_SIZE; x += 1) {
      if (!isInMask(x, y)) continue;
      const dist = Math.hypot(x - CENTER, y - CENTER);
      if (dist >= 4.7 && dist <= 6.1) {
        const angle = Math.atan2(y - CENTER, x - CENTER);
        const diff = Math.abs(Math.atan2(Math.sin(angle - sweep), Math.cos(angle - sweep)));
        if (diff < 0.7) {
          setLed(frame, x, y, (1 - diff / 0.7) * 0.58, "green");
        } else {
          setLed(frame, x, y, 0.1, "neutral");
        }
      }
    }
  }
  return frame;
}

export function applyRipple(frame, ageSeconds, accent = "green") {
  if (ageSeconds < 0 || ageSeconds > 0.9) return frame;
  const out = {
    brightness: new Float32Array(frame.brightness),
    accent: [...frame.accent],
  };
  const radius = ageSeconds * 10;
  const fade = Math.max(0, 1 - ageSeconds / 0.9);
  for (let y = 0; y < GRID_SIZE; y += 1) {
    for (let x = 0; x < GRID_SIZE; x += 1) {
      if (!isInMask(x, y)) continue;
      const idx = y * GRID_SIZE + x;
      const band = Math.max(0, 1 - Math.abs(Math.hypot(x - CENTER, y - CENTER) - radius) / 1.15);
      const boost = band * fade * 0.9;
      if (boost > out.brightness[idx]) {
        out.brightness[idx] = Math.min(1, boost);
        if (out.accent[idx] === "neutral") {
          out.accent[idx] = accent;
        }
      }
    }
  }
  return out;
}

export function deriveWorkstationGlyphState({
  status,
  sessions = [],
  inFlightActions = new Map(),
} = {}) {
  if (status?.receiver_error) {
    return {
      mode: "error",
      headline: "Receiver needs attention.",
      subline: status.receiver_error,
    };
  }
  const activeVals = Array.from(inFlightActions.values());
  if (activeVals.includes("extracting")) {
    return {
      mode: "extracting",
      headline: "Distilling plain-text notes locally.",
      subline: "Running your configured OpenAI-compatible /v1 model…",
    };
  }
  if (activeVals.includes("processing")) {
    return {
      mode: "processing",
      headline: "Transcribing audio on this machine.",
      subline: "Local Whisper + Silero VAD pipeline active.",
    };
  }
  const incomingCount = sessions.filter((s) => s.stage === "Incoming").length;
  const errorCount = sessions.filter(
    (s) => s.has_processing_error || s.has_extraction_error
  ).length;
  if (errorCount > 0) {
    return {
      mode: "error",
      headline: `${errorCount} ${errorCount === 1 ? "session needs" : "sessions need"} a retry.`,
      subline: "Open Inspect to view error details without leaving the app.",
    };
  }
  if (incomingCount > 0) {
    return {
      mode: "incoming",
      headline: `${incomingCount} ${incomingCount === 1 ? "session" : "sessions"} ready to process.`,
      subline: "Click Process to transcribe into Archive and extract summary.txt.",
    };
  }
  const addrCount = status?.addresses?.length ?? 0;
  return {
    mode: "listening",
    headline: status ? `Listening calmly on :${status.port}.` : "Starting quiet instrument…",
    subline: addrCount > 0
      ? "Encrypted HTTPS receiver ready for your paired phone over Tailscale or LAN."
      : "No LAN or Tailscale IP detected yet — you can still Import Audio to test locally.",
  };
}

export function computeGlyphBarSegments({
  status,
  sessions = [],
  llmReady = false,
  inFlightActions = new Map(),
} = {}) {
  const activeVals = Array.from(inFlightActions.values());
  const hasSummary = sessions.some((s) => s.has_summary_txt);
  const receiverState = !status ? "off" : status.receiver_error ? "error" : "ok";
  const hasTls = Boolean(status?.cert_sha256);
  const hasRoot = Boolean(status?.storage_root);

  return [
    { key: "RCV", label: "Receiver", target: "card-pairing", state: receiverState },
    { key: "TLS", label: "TLS Pin", target: "card-pairing", state: hasTls ? "ok" : "off" },
    { key: "STR", label: "Storage", target: "card-storage", state: hasRoot ? "ok" : "off" },
    {
      key: "ASR",
      label: "Whisper",
      target: "card-storage",
      state: activeVals.includes("processing") ? "active" : status ? "ok" : "off",
    },
    {
      key: "LLM",
      label: "Model",
      target: "card-llm",
      state: activeVals.includes("extracting") ? "active" : llmReady ? "ok" : "off",
    },
    { key: "TXT", label: "Notes", target: "card-sessions", state: hasSummary ? "ok" : "off" },
  ];
}
