/**
 * Zero-dependency Web Audio micro-detent synthesizer for subtle Braun / Nothing-inspired
 * mechanical clicks. Off by default (user opt-in via the Sound toggle pill).
 */
let audioCtx = null;
let soundEnabled = false;

export function isTactileSoundEnabled() {
  return soundEnabled;
}

export function setTactileSoundEnabled(enabled) {
  soundEnabled = Boolean(enabled);
  if (soundEnabled) {
    ensureContext();
  }
}

function ensureContext() {
  if (audioCtx) {
    if (audioCtx.state === "suspended") {
      audioCtx.resume().catch(() => {});
    }
    return audioCtx;
  }
  const Ctx = globalThis.AudioContext || globalThis.webkitAudioContext;
  if (!Ctx) return null;
  try {
    audioCtx = new Ctx();
    return audioCtx;
  } catch {
    return null;
  }
}

function playTone({ freqStart, freqEnd, durationMs, gainPeak, type = "sine" }) {
  if (!soundEnabled) return;
  const ctx = ensureContext();
  if (!ctx) return;
  const now = ctx.currentTime;
  const osc = ctx.createOscillator();
  const gain = ctx.createGain();
  osc.type = type;
  osc.frequency.setValueAtTime(freqStart, now);
  osc.frequency.exponentialRampToValueAtTime(Math.max(40, freqEnd), now + durationMs / 1000);
  gain.gain.setValueAtTime(0.0001, now);
  gain.gain.linearRampToValueAtTime(gainPeak, now + 0.004);
  gain.gain.exponentialRampToValueAtTime(0.0001, now + durationMs / 1000);
  osc.connect(gain);
  gain.connect(ctx.destination);
  osc.start(now);
  osc.stop(now + durationMs / 1000 + 0.01);
}

export function playTick() {
  playTone({ freqStart: 1350, freqEnd: 620, durationMs: 18, gainPeak: 0.035, type: "triangle" });
}

export function playClick() {
  playTone({ freqStart: 880, freqEnd: 290, durationMs: 28, gainPeak: 0.045, type: "sine" });
}

export function playLockIn() {
  playTone({ freqStart: 520, freqEnd: 940, durationMs: 42, gainPeak: 0.038, type: "sine" });
  setTimeout(() => {
    playTone({ freqStart: 1080, freqEnd: 540, durationMs: 32, gainPeak: 0.04, type: "triangle" });
  }, 48);
}

export function playErrorDetent() {
  playTone({ freqStart: 240, freqEnd: 150, durationMs: 70, gainPeak: 0.045, type: "sawtooth" });
}
