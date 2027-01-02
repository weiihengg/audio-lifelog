import {
  DEFAULT_WAVEFORM_BARS,
  audioMimeType,
  formatPlayerTime,
  mergeChannelPeaks,
  normalizeToUint8Array,
} from "../core/waveform.js";

/**
 * Calm inline audio player with a real-amplitude voice waveform scrubber.
 * Keeps playback alive across tab switches inside the inspector and never draws fake bars.
 */
async function defaultDecodePeaks(uint8) {
  const AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
  if (!AudioCtx || !uint8.byteLength) return [];
  let ctx;
  try {
    ctx = new AudioCtx();
    // decodeAudioData detaches the buffer it receives, so always pass a fresh slice.
    const copy = uint8.buffer.slice(uint8.byteOffset, uint8.byteOffset + uint8.byteLength);
    const decoded = await ctx.decodeAudioData(copy);
    const channels = [];
    for (let c = 0; c < decoded.numberOfChannels; c += 1) {
      channels.push(decoded.getChannelData(c));
    }
    return {
      peaks: mergeChannelPeaks(channels, DEFAULT_WAVEFORM_BARS),
      duration: Number.isFinite(decoded.duration) ? decoded.duration : 0,
    };
  } catch {
    return { peaks: [], duration: 0 };
  } finally {
    ctx?.close?.().catch?.(() => {});
  }
}

export function createAudioPlayer(
  sessionId,
  fileInfo,
  {
    loadAudioBytes,
    decodePeaks = defaultDecodePeaks,
    createAudioElement = () => document.createElement("audio"),
    createObjectUrl = (blob) => URL.createObjectURL(blob),
    revokeObjectUrl = (url) => URL.revokeObjectURL(url),
  }
) {
  const root = document.createElement("section");
  root.className = "audio-deck";
  root.setAttribute("aria-label", `Audio player for ${fileInfo.filename}`);

  const row = document.createElement("div");
  row.className = "audio-deck-row";

  const playBtn = document.createElement("button");
  playBtn.type = "button";
  playBtn.className = "play-toggle";
  playBtn.setAttribute("aria-label", "Play recording");
  playBtn.setAttribute("aria-pressed", "false");
  playBtn.textContent = "Play";

  const track = document.createElement("div");
  track.className = "waveform-track";
  track.setAttribute("role", "slider");
  track.setAttribute("tabindex", "0");
  track.setAttribute("aria-label", "Playback position");
  track.setAttribute("aria-valuemin", "0");
  track.setAttribute("aria-valuemax", "0");
  track.setAttribute("aria-valuenow", "0");

  const barsWrap = document.createElement("div");
  barsWrap.className = "waveform-bars";
  barsWrap.setAttribute("aria-hidden", "true");

  const baseline = document.createElement("div");
  baseline.className = "waveform-baseline";
  baseline.setAttribute("aria-hidden", "true");
  const baselineFill = document.createElement("div");
  baselineFill.className = "waveform-baseline-fill";
  baseline.appendChild(baselineFill);

  const playhead = document.createElement("div");
  playhead.className = "waveform-playhead";
  playhead.setAttribute("aria-hidden", "true");

  track.append(baseline, barsWrap, playhead);

  const timeEl = document.createElement("span");
  timeEl.className = "audio-time tabular";
  timeEl.textContent = "0:00 / 0:00";

  row.append(playBtn, track, timeEl);

  const metaRow = document.createElement("div");
  metaRow.className = "audio-deck-meta";

  const stateWrap = document.createElement("span");
  stateWrap.className = "audio-state";
  stateWrap.setAttribute("role", "status");
  stateWrap.setAttribute("aria-live", "polite");
  const stateDot = document.createElement("span");
  stateDot.className = "status-dot";
  stateDot.setAttribute("aria-hidden", "true");
  const stateLabel = document.createElement("span");
  stateLabel.textContent = "Ready";
  stateWrap.append(stateDot, stateLabel);

  const fileLabel = document.createElement("span");
  fileLabel.className = "audio-filename";
  fileLabel.textContent = fileInfo.filename;
  metaRow.append(stateWrap, fileLabel);

  const errorEl = document.createElement("p");
  errorEl.className = "audio-error feedback-err";
  errorEl.setAttribute("role", "alert");
  errorEl.hidden = true;

  root.append(row, metaRow, errorEl);

  let disposed = false;
  let loaded = false;
  let loading = false;
  let loadPromise = null;
  let pendingSeekSec = null;
  let mode = "idle"; // idle | loading | playing | paused | error
  let duration = 0;
  let currentTime = 0;
  let peaks = [];
  let blobUrl = null;
  let barEls = [];
  let audioEl = null;

  function setMode(nextMode, labelOverride) {
    mode = nextMode;
    root.classList.toggle("is-playing", mode === "playing");
    root.classList.toggle("is-paused", mode === "paused");
    root.classList.toggle("is-error", mode === "error");

    stateDot.className = "status-dot";
    if (mode === "playing") {
      stateDot.classList.add("live");
      stateLabel.textContent = labelOverride || "Playing";
      playBtn.textContent = "Pause";
      playBtn.setAttribute("aria-label", "Pause recording");
      playBtn.setAttribute("aria-pressed", "true");
      playBtn.disabled = false;
    } else if (mode === "paused") {
      stateDot.classList.add("amber");
      stateLabel.textContent = labelOverride || "Paused";
      playBtn.textContent = "Play";
      playBtn.setAttribute("aria-label", "Resume recording");
      playBtn.setAttribute("aria-pressed", "false");
      playBtn.disabled = false;
    } else if (mode === "loading") {
      stateDot.classList.add("amber");
      stateLabel.textContent = labelOverride || "Loading audio…";
      playBtn.textContent = "Loading…";
      playBtn.setAttribute("aria-pressed", "false");
      playBtn.disabled = true;
    } else if (mode === "error") {
      stateDot.classList.add("live");
      stateLabel.textContent = labelOverride || "Unavailable";
      playBtn.textContent = "Play";
      playBtn.setAttribute("aria-label", "Retry playback");
      playBtn.setAttribute("aria-pressed", "false");
      playBtn.disabled = false;
    } else {
      stateLabel.textContent = labelOverride || "Ready";
      playBtn.textContent = "Play";
      playBtn.setAttribute("aria-label", "Play recording");
      playBtn.setAttribute("aria-pressed", "false");
      playBtn.disabled = false;
    }
  }

  function showError(message) {
    errorEl.textContent = message;
    errorEl.hidden = false;
    setMode("error", "Unavailable");
  }

  function clearError() {
    errorEl.textContent = "";
    errorEl.hidden = true;
  }

  function renderBars() {
    if (!peaks.length) {
      baseline.style.display = "block";
      barsWrap.style.display = "none";
      barsWrap.replaceChildren();
      barEls = [];
      return;
    }
    baseline.style.display = "none";
    barsWrap.style.display = "flex";
    barsWrap.replaceChildren();
    barEls = peaks.map((p) => {
      const bar = document.createElement("span");
      bar.className = "waveform-bar";
      const pct = Math.max(8, Math.round(p * 100));
      bar.style.height = `${pct}%`;
      barsWrap.appendChild(bar);
      return bar;
    });
    updateProgressVisual();
  }

  function updateProgressVisual() {
    const safeDur = duration > 0 ? duration : 0;
    const clamped = safeDur > 0 ? Math.max(0, Math.min(currentTime, safeDur)) : 0;
    const frac = safeDur > 0 ? clamped / safeDur : 0;

    timeEl.textContent = `${formatPlayerTime(clamped)} / ${formatPlayerTime(safeDur)}`;
    track.setAttribute("aria-valuemax", String(Math.round(safeDur)));
    track.setAttribute("aria-valuenow", String(Math.round(clamped)));
    track.setAttribute(
      "aria-valuetext",
      `${formatPlayerTime(clamped)} of ${formatPlayerTime(safeDur)}`
    );

    const pct = `${(frac * 100).toFixed(2)}%`;
    playhead.style.left = pct;
    baselineFill.style.width = pct;

    if (barEls.length) {
      for (let i = 0; i < barEls.length; i += 1) {
        const barCenter = (i + 0.5) / barEls.length;
        barEls[i].classList.toggle("is-played", barCenter <= frac && frac > 0);
      }
    }
  }

  function attachAudioElement(url) {
    audioEl = createAudioElement();
    audioEl.preload = "metadata";
    audioEl.src = url;
    audioEl.addEventListener("loadedmetadata", () => {
      if (disposed) return;
      if (Number.isFinite(audioEl.duration) && audioEl.duration > 0) {
        duration = audioEl.duration;
        if (pendingSeekSec !== null) {
          const target = Math.max(0, Math.min(pendingSeekSec, duration));
          pendingSeekSec = null;
          audioEl.currentTime = target;
          currentTime = target;
        }
        updateProgressVisual();
      }
    });
    audioEl.addEventListener("timeupdate", () => {
      if (disposed) return;
      currentTime = audioEl.currentTime || 0;
      if (Number.isFinite(audioEl.duration) && audioEl.duration > 0) {
        duration = audioEl.duration;
        if (pendingSeekSec !== null) {
          const target = Math.max(0, Math.min(pendingSeekSec, duration));
          pendingSeekSec = null;
          audioEl.currentTime = target;
          currentTime = target;
        }
      }
      updateProgressVisual();
    });
    audioEl.addEventListener("play", () => {
      if (disposed) return;
      clearError();
      setMode("playing");
    });
    audioEl.addEventListener("pause", () => {
      if (disposed || mode === "error") return;
      if (audioEl.ended) {
        currentTime = duration;
        updateProgressVisual();
      }
      setMode("paused", audioEl.ended ? "Finished" : "Paused");
    });
    audioEl.addEventListener("ended", () => {
      if (disposed) return;
      currentTime = duration;
      updateProgressVisual();
      setMode("paused", "Finished");
    });
    audioEl.addEventListener("error", () => {
      if (disposed) return;
      showError(
        "This audio format can't be played here. Use Show in Folder or Save As… to open it."
      );
    });
  }

  async function ensureLoaded() {
    if (disposed) return false;
    if (loaded) return true;
    if (loading && loadPromise) return loadPromise;
    loading = true;
    clearError();
    setMode("loading");
    loadPromise = (async () => {
      try {
        const raw = await loadAudioBytes(sessionId, fileInfo.filename);
        if (disposed) return false;
        const bytes = normalizeToUint8Array(raw);
        if (!bytes.byteLength) {
          throw new Error("Audio file is empty");
        }
        const mime = audioMimeType(fileInfo.filename);
        const blob = new Blob([bytes], { type: mime });
        blobUrl = createObjectUrl(blob);
        attachAudioElement(blobUrl);

        const decoded = await decodePeaks(bytes);
        if (disposed) return false;
        if (Array.isArray(decoded)) {
          peaks = decoded;
        } else if (decoded && Array.isArray(decoded.peaks)) {
          peaks = decoded.peaks;
          if (decoded.duration > 0 && duration === 0) duration = decoded.duration;
        }
        renderBars();
        updateProgressVisual();
        loaded = true;
        setMode("idle");
        return true;
      } catch (err) {
        if (disposed) return false;
        const detail = err?.message || String(err);
        showError(`Couldn't load audio: ${detail}`);
        return false;
      } finally {
        loading = false;
        loadPromise = null;
      }
    })();
    return loadPromise;
  }

  function seekTo(seconds) {
    if (!Number.isFinite(seconds) || seconds < 0) return;
    if (!loaded || !audioEl) return;
    const elReady = audioEl.readyState === undefined || audioEl.readyState >= 1;
    if (duration <= 0 || !elReady) {
      pendingSeekSec = seconds;
      return;
    }
    pendingSeekSec = null;
    const clamped = Math.max(0, Math.min(seconds, duration));
    audioEl.currentTime = clamped;
    currentTime = clamped;
    updateProgressVisual();
  }

  async function togglePlay() {
    if (mode === "playing" && audioEl) {
      audioEl.pause();
      return;
    }
    const ok = await ensureLoaded();
    if (!ok || !audioEl || disposed) return;
    if (audioEl.ended || (duration > 0 && currentTime >= duration)) {
      seekTo(0);
    }
    try {
      await audioEl.play();
      clearError();
      setMode("playing");
    } catch (err) {
      showError(
        `Couldn't play ${fileInfo.filename}. Use Show in Folder or Save As… to open it.`
      );
    }
  }

  playBtn.addEventListener("click", () => togglePlay());

  track.addEventListener("click", (evt) => {
    if (!loaded || duration <= 0) return;
    const rect = track.getBoundingClientRect?.();
    if (!rect || rect.width <= 0) return;
    const frac = Math.max(0, Math.min(1, (evt.clientX - rect.left) / rect.width));
    seekTo(frac * duration);
  });

  track.addEventListener("keydown", (evt) => {
    if (evt.key === " " || evt.key === "Enter") {
      evt.preventDefault?.();
      togglePlay();
      return;
    }
    if (!loaded || duration <= 0) return;
    if (evt.key === "ArrowRight") {
      evt.preventDefault?.();
      seekTo(currentTime + 5);
    } else if (evt.key === "ArrowLeft") {
      evt.preventDefault?.();
      seekTo(currentTime - 5);
    } else if (evt.key === "Home") {
      evt.preventDefault?.();
      seekTo(0);
    } else if (evt.key === "End") {
      evt.preventDefault?.();
      seekTo(duration);
    }
  });

  renderBars();
  updateProgressVisual();

  return {
    element: root,
    ensureLoaded,
    togglePlay,
    seekTo,
    getState: () => ({ mode, currentTime, duration, peakCount: peaks.length, loaded }),
    dispose() {
      disposed = true;
      if (audioEl) {
        try {
          audioEl.pause();
          audioEl.src = "";
        } catch {
          // ignore cleanup failures
        }
        audioEl = null;
      }
      if (blobUrl) {
        try {
          revokeObjectUrl(blobUrl);
        } catch {
          // ignore cleanup failures
        }
        blobUrl = null;
      }
    },
  };
}
