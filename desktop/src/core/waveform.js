/**
 * Pure audio metadata and real-amplitude waveform helpers for Desktop inline playback.
 * Never invents fake random bars — returns [] when audio samples are empty or unavailable.
 */
export const AUDIO_EXTENSIONS = ["ogg", "opus", "m4a", "wav", "mp3"];
export const DEFAULT_WAVEFORM_BARS = 64;

export function audioExtension(filename = "") {
  const parts = String(filename).toLowerCase().split(".");
  return parts.length > 1 ? parts.pop() : "";
}

export function isAudioFilename(filename = "") {
  return AUDIO_EXTENSIONS.includes(audioExtension(filename));
}

export function audioMimeType(filename = "") {
  switch (audioExtension(filename)) {
    case "ogg":
    case "opus":
      return "audio/ogg";
    case "m4a":
      return "audio/mp4";
    case "wav":
      return "audio/wav";
    case "mp3":
      return "audio/mpeg";
    default:
      return "application/octet-stream";
  }
}

export function findPrimaryAudioFile(files = []) {
  if (!Array.isArray(files)) return null;
  const audioFiles = files
    .filter((f) => f && typeof f.filename === "string" && isAudioFilename(f.filename))
    .slice()
    .sort((a, b) => a.filename.localeCompare(b.filename));
  return audioFiles[0] ?? null;
}

export function normalizeToUint8Array(raw) {
  if (raw instanceof Uint8Array) return raw;
  if (raw instanceof ArrayBuffer) return new Uint8Array(raw);
  if (ArrayBuffer.isView(raw)) {
    return new Uint8Array(raw.buffer, raw.byteOffset, raw.byteLength);
  }
  if (Array.isArray(raw)) return Uint8Array.from(raw);
  return new Uint8Array(0);
}

function rawWaveformBins(samples, barCount) {
  if (!samples || !samples.length || !Number.isFinite(barCount) || barCount <= 0) {
    return [];
  }
  const bars = Math.min(Math.floor(barCount), samples.length);
  const bins = new Array(bars).fill(0);
  for (let i = 0; i < samples.length; i += 1) {
    const raw = samples[i];
    const amp = Number.isFinite(raw) ? Math.abs(raw) : 0;
    const bin = Math.min(bars - 1, Math.floor((i * bars) / samples.length));
    if (amp > bins[bin]) bins[bin] = amp;
  }
  return bins;
}

function normalizeBins(bins) {
  if (!bins.length) return [];
  let maxPeak = 0;
  for (let i = 0; i < bins.length; i += 1) {
    if (bins[i] > maxPeak) maxPeak = bins[i];
  }
  if (maxPeak === 0) return bins;
  return bins.map((v) => Math.max(0, Math.min(1, v / maxPeak)));
}

export function computeWaveformPeaks(samples, barCount = DEFAULT_WAVEFORM_BARS) {
  return normalizeBins(rawWaveformBins(samples, barCount));
}

export function mergeChannelPeaks(channelArrays, barCount = DEFAULT_WAVEFORM_BARS) {
  if (!Array.isArray(channelArrays) || channelArrays.length === 0) return [];
  const valid = channelArrays.filter((ch) => ch && ch.length > 0);
  if (valid.length === 0) return [];
  if (valid.length === 1) return computeWaveformPeaks(valid[0], barCount);

  const perChannel = valid.map((ch) => rawWaveformBins(ch, barCount));
  const bars = Math.min(...perChannel.map((p) => p.length));
  if (bars <= 0) return [];

  const merged = new Array(bars).fill(0);
  for (let i = 0; i < bars; i += 1) {
    let peak = 0;
    for (let c = 0; c < perChannel.length; c += 1) {
      if (perChannel[c][i] > peak) peak = perChannel[c][i];
    }
    merged[i] = peak;
  }
  return normalizeBins(merged);
}

export function formatPlayerTime(seconds = 0) {
  const safe = Number.isFinite(seconds) && seconds > 0 ? Math.floor(seconds) : 0;
  const h = Math.floor(safe / 3600);
  const m = Math.floor((safe % 3600) / 60);
  const s = safe % 60;
  if (h > 0) {
    return `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  }
  return `${m}:${String(s).padStart(2, "0")}`;
}
