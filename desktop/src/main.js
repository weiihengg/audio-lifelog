import { invoke } from "@tauri-apps/api/core";
import { open, save } from "@tauri-apps/plugin-dialog";
import { checkLatestDesktopRelease, detectDesktopPlatform } from "./updater.js";
import {
  extractOrigin,
  filterSessions,
  formatExtractionButtonLabel,
  formatProbeStatus,
  formatTranscriptJsonForDisplay,
  pluralize,
} from "./llm_ui.js";
import {
  GRID_SIZE,
  applyRipple,
  computeGlyphBarSegments,
  deriveWorkstationGlyphState,
  isInMask,
  renderGlyphFrame,
} from "./glyph_matrix.js";
import {
  isTactileSoundEnabled,
  playClick,
  playErrorDetent,
  playLockIn,
  playTick,
  setTactileSoundEnabled,
} from "./tactile_audio.js";
import QRCode from "qrcode";

let currentStatus = null;
let savedLlmOrigin = null;
let hasSavedApiKey = false;
let clearKeyPending = false;
let cachedSessions = [];
let activeStageFilter = "All";
let activeSearchQuery = "";
let updateChannel = "stable";
let pendingDownloadUrl = null;
let isRefreshingSessions = false;
let rotateConfirmUntil = 0;
const inFlightActions = new Map(); // sessionId -> "processing" | "extracting"
let activeInspectorSession = null;
let llmReadyForGlyph = false;
let glyphStartMs = performance.now();
let glyphRippleStartMs = -1;
const prefersReducedMotion =
  globalThis.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches ?? false;

const GLYPH_COLORS = {
  neutral: [17, 24, 39],
  amber: [217, 119, 6],
  crimson: [220, 38, 38],
  green: [5, 150, 105],
};

function drawHeroGlyphMatrix() {
  const canvas = document.getElementById("hero-glyph-canvas");
  if (!canvas) return;
  const ctx = canvas.getContext("2d");
  if (!ctx) return;
  const state = deriveWorkstationGlyphState({
    status: currentStatus,
    sessions: cachedSessions,
    inFlightActions,
  });
  const headlineEl = document.getElementById("hero-headline");
  const sublineEl = document.getElementById("hero-subline");
  if (headlineEl.textContent !== state.headline) headlineEl.textContent = state.headline;
  if (sublineEl.textContent !== state.subline) sublineEl.textContent = state.subline;

  const size = Math.min(canvas.width, canvas.height);
  const cell = size / GRID_SIZE;
  const pad = cell * 0.16;
  const radius = cell * 0.24;
  ctx.clearRect(0, 0, canvas.width, canvas.height);

  const now = performance.now();
  const phase = prefersReducedMotion ? 0 : (now - glyphStartMs) / 1000;
  let frame = renderGlyphFrame(state.mode, phase);
  if (glyphRippleStartMs >= 0) {
    const age = (now - glyphRippleStartMs) / 1000;
    if (age <= 0.9) {
      const rippleAccent =
        state.mode === "error"
          ? "crimson"
          : state.mode === "processing" || state.mode === "incoming"
          ? "amber"
          : "green";
      frame = applyRipple(frame, age, rippleAccent);
    } else {
      glyphRippleStartMs = -1;
    }
  }

  for (let y = 0; y < GRID_SIZE; y += 1) {
    for (let x = 0; x < GRID_SIZE; x += 1) {
      if (!isInMask(x, y)) continue;
      const idx = y * GRID_SIZE + x;
      const rx = x * cell + pad;
      const ry = y * cell + pad;
      const rw = cell - pad * 2;

      ctx.fillStyle = "#eceef1";
      ctx.beginPath();
      ctx.roundRect(rx, ry, rw, rw, radius);
      ctx.fill();

      const level = frame.brightness[idx];
      if (level <= 0.02) continue;
      const [r, g, b] = GLYPH_COLORS[frame.accent[idx]] ?? GLYPH_COLORS.neutral;
      ctx.fillStyle = `rgba(${r}, ${g}, ${b}, ${level.toFixed(3)})`;
      ctx.beginPath();
      ctx.roundRect(rx, ry, rw, rw, radius);
      ctx.fill();
    }
  }
}

function renderHeroGlyphBar() {
  const bar = document.getElementById("hero-glyph-bar");
  if (!bar) return;
  const segments = computeGlyphBarSegments({
    status: currentStatus,
    sessions: cachedSessions,
    llmReady: llmReadyForGlyph,
    inFlightActions,
  });
  const frag = document.createDocumentFragment();
  for (const seg of segments) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = `glyph-seg ${seg.state}`;
    btn.title = `${seg.label}: ${seg.state}`;
    btn.setAttribute("aria-label", `${seg.label} (${seg.state})`);
    const barEl = document.createElement("span");
    barEl.className = "glyph-seg-bar";
    const lbl = document.createElement("span");
    lbl.textContent = seg.key;
    btn.appendChild(barEl);
    btn.appendChild(lbl);
    btn.addEventListener("click", () => {
      playTick();
      const target = document.getElementById(seg.target);
      if (target) {
        target.scrollIntoView({ behavior: prefersReducedMotion ? "auto" : "smooth", block: "center" });
        target.classList.add("card-highlight");
        setTimeout(() => target.classList.remove("card-highlight"), 900);
      }
    });
    frag.appendChild(btn);
  }
  bar.replaceChildren(frag);
}

function startGlyphLoop() {
  const tick = () => {
    if (!document.hidden) {
      drawHeroGlyphMatrix();
    }
    if (!prefersReducedMotion) {
      setTimeout(() => requestAnimationFrame(tick), 60);
    }
  };
  tick();
}

function showGlobalError(msg) {
  const el = document.getElementById("global-error");
  if (!msg) {
    el.hidden = true;
    el.textContent = "";
    return;
  }
  el.textContent = msg;
  el.hidden = false;
}

function setBadge(el, text, variant = "") {
  el.textContent = text;
  el.className = variant ? `badge tabular ${variant}` : "badge tabular";
}

function updateRemoteLlmWarning() {
  const note = document.getElementById("llm-remote-note");
  const raw = document.getElementById("llm-base-url").value.trim();
  const origin = extractOrigin(raw);
  if (!origin) {
    note.hidden = true;
    return;
  }
  const host = new URL(origin).hostname.toLowerCase();
  const isLocal =
    host === "localhost" ||
    host === "127.0.0.1" ||
    host === "[::1]" ||
    host.endsWith(".local") ||
    host.endsWith(".ts.net") ||
    /^10\./.test(host) ||
    /^192\.168\./.test(host) ||
    /^100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\./.test(host);
  note.hidden = isLocal;
}

function buildPairingPayload() {
  const select = document.getElementById("address-select");
  const host = select.value || "127.0.0.1";
  const hostFormatted = host.includes(":") && !host.startsWith("[") ? `[${host}]` : host;
  const url = `https://${hostFormatted}:${currentStatus.port}`;
  return {
    url,
    payload: JSON.stringify({
      url,
      token: currentStatus.token,
      cert_sha256: currentStatus.cert_sha256,
    }),
  };
}

async function renderQr() {
  if (!currentStatus) return;
  const { payload } = buildPairingPayload();
  const canvas = document.getElementById("qr-canvas");
  await QRCode.toCanvas(canvas, payload, { width: 140, margin: 1 });
}

async function refreshStatus() {
  try {
    currentStatus = await invoke("get_status");
    showGlobalError(currentStatus.receiver_error || "");
    const dot = document.getElementById("receiver-dot");
    dot.className = currentStatus.receiver_error ? "dot error" : "dot";
    dot.title = currentStatus.receiver_error
      ? currentStatus.receiver_error
      : `Listening on HTTPS port ${currentStatus.port}`;

    document.getElementById("version-badge").textContent = `v${currentStatus.version}`;
    document.getElementById("storage-path").textContent = currentStatus.storage_root;
    const tok = currentStatus.token || "";
    document.getElementById("token-display").textContent =
      tok.length > 12 ? `${tok.slice(0, 8)}…${tok.slice(-4)}` : tok || "—";
    document.getElementById("cert-fingerprint").textContent = currentStatus.cert_sha256
      ? `TLS pin: ${currentStatus.cert_sha256.slice(0, 16)}…`
      : "";

    const select = document.getElementById("address-select");
    const prevValue = select.value;
    select.innerHTML = "";
    const hasRealAddr = currentStatus.addresses && currentStatus.addresses.length > 0;
    const addrs = hasRealAddr
      ? currentStatus.addresses
      : [{ kind: "local", ip: "127.0.0.1" }];
    for (const addr of addrs) {
      const opt = document.createElement("option");
      opt.value = addr.ip;
      opt.textContent = `${addr.ip}:${currentStatus.port} (${addr.kind})`;
      select.appendChild(opt);
    }
    if (prevValue && addrs.some((a) => a.ip === prevValue)) {
      select.value = prevValue;
    }
    document.getElementById("address-warning").hidden = hasRealAddr;
    renderHeroGlyphBar();
    drawHeroGlyphMatrix();
    await renderQr();
  } catch (err) {
    showGlobalError(`Failed to load workstation status: ${err}`);
  }
}

function makeStatusPill(text, variant = "") {
  const pill = document.createElement("span");
  pill.className = variant ? `badge ${variant}` : "badge";
  pill.textContent = text;
  return pill;
}

function renderSessions() {
  const filtered = filterSessions(cachedSessions, {
    stage: activeStageFilter,
    query: activeSearchQuery,
  });
  document.getElementById("session-count").textContent = pluralize(
    filtered.length,
    "session"
  );
  const list = document.getElementById("session-list");
  if (!filtered.length) {
    const empty = document.createElement("p");
    empty.className = "muted empty";
    empty.textContent = cachedSessions.length
      ? "No sessions match the current filter."
      : "No sessions stored yet…";
    list.replaceChildren(empty);
    renderHeroGlyphBar();
    drawHeroGlyphMatrix();
    return;
  }

  const fragment = document.createDocumentFragment();
  for (const session of filtered) {
    const row = document.createElement("div");
    row.className = "transfer-item";
    row.dataset.sessionId = session.session_id;

    const info = document.createElement("div");
    info.className = "session-info";

    const titleRow = document.createElement("div");
    titleRow.className = "session-title-row";

    const dot = document.createElement("span");
    const hasErr = session.has_processing_error || session.has_extraction_error;
    dot.className = hasErr
      ? "dot error"
      : session.stage === "Processing"
      ? "dot warn"
      : "dot";
    dot.setAttribute("aria-hidden", "true");
    titleRow.appendChild(dot);

    const title = document.createElement("strong");
    title.textContent = session.session_id;
    titleRow.appendChild(title);
    titleRow.appendChild(makeStatusPill(session.stage));
    if (session.has_transcript) {
      titleRow.appendChild(makeStatusPill("Transcribed", "ok"));
    }
    if (session.has_summary_txt) {
      titleRow.appendChild(makeStatusPill("Summary .txt", "ok"));
    }
    if (session.has_processing_error) {
      titleRow.appendChild(makeStatusPill("Process failed", "error"));
    }
    if (session.has_extraction_error) {
      titleRow.appendChild(makeStatusPill("Extract failed", "error"));
    }
    info.appendChild(titleRow);

    if (session.error_preview) {
      const errPrev = document.createElement("div");
      errPrev.className = "session-error-preview";
      errPrev.textContent = session.error_preview;
      info.appendChild(errPrev);
    }

    const actions = document.createElement("div");
    actions.className = "btn-row";
    const activeJob = inFlightActions.get(session.session_id);

    const inspectBtn = document.createElement("button");
    inspectBtn.className = "btn small secondary";
    inspectBtn.type = "button";
    inspectBtn.textContent = "Inspect";
    inspectBtn.addEventListener("click", () => openInspector(session));
    actions.appendChild(inspectBtn);

    if (session.stage === "Incoming" || session.stage === "Processing") {
      const procBtn = document.createElement("button");
      procBtn.className = "btn small secondary";
      procBtn.type = "button";
      procBtn.disabled = Boolean(activeJob);
      procBtn.textContent =
        activeJob === "processing"
          ? "Processing…"
          : session.stage === "Processing"
          ? "Retry Process"
          : "Process";
      procBtn.addEventListener("click", async () => {
        if (inFlightActions.has(session.session_id)) return;
        const errEl = document.getElementById("session-error");
        errEl.hidden = true;
        errEl.textContent = "";
        inFlightActions.set(session.session_id, "processing");
        renderSessions();
        try {
          const whisperModel = document.getElementById("whisper-model-select").value;
          await invoke("process_session_command", {
            sessionId: session.session_id,
            whisperModel,
          });
        } catch (err) {
          errEl.textContent = `Processing failed for ${session.session_id}: ${err}`;
          errEl.hidden = false;
        } finally {
          inFlightActions.delete(session.session_id);
          await refreshSessions();
        }
      });
      actions.appendChild(procBtn);
    }

    if (session.stage === "Archive" && session.has_transcript) {
      const extractBtn = document.createElement("button");
      extractBtn.className = "btn small secondary";
      extractBtn.type = "button";
      extractBtn.disabled = Boolean(activeJob);
      extractBtn.textContent =
        activeJob === "extracting"
          ? "Extracting…"
          : formatExtractionButtonLabel(session);
      extractBtn.addEventListener("click", async () => {
        if (inFlightActions.has(session.session_id)) return;
        const errEl = document.getElementById("session-error");
        errEl.hidden = true;
        errEl.textContent = "";
        inFlightActions.set(session.session_id, "extracting");
        renderSessions();
        try {
          await invoke("extract_session_summary_command", {
            sessionId: session.session_id,
          });
        } catch (err) {
          errEl.textContent = `Summary extraction failed for ${session.session_id}: ${err}`;
          errEl.hidden = false;
        } finally {
          inFlightActions.delete(session.session_id);
          await refreshSessions();
        }
      });
      actions.appendChild(extractBtn);
    }

    for (const file of session.files) {
      const btn = document.createElement("button");
      btn.className = "btn small secondary";
      btn.type = "button";
      btn.textContent = `Save ${file.filename}`;
      btn.addEventListener("click", async () => {
        const errEl = document.getElementById("session-error");
        try {
          const dest = await save({ defaultPath: file.filename });
          if (!dest) return;
          await invoke("save_session_file_as", {
            sessionId: session.session_id,
            filename: file.filename,
            destination: dest,
          });
        } catch (err) {
          errEl.textContent = `Failed to save ${file.filename}: ${err}`;
          errEl.hidden = false;
        }
      });
      actions.appendChild(btn);
    }

    row.appendChild(info);
    row.appendChild(actions);
    fragment.appendChild(row);
  }
  list.replaceChildren(fragment);
  renderHeroGlyphBar();
  drawHeroGlyphMatrix();
}

async function refreshSessions() {
  if (isRefreshingSessions) return;
  isRefreshingSessions = true;
  try {
    cachedSessions = await invoke("get_sessions");
    renderSessions();
  } catch (err) {
    const errEl = document.getElementById("session-error");
    errEl.textContent = `Failed to list sessions: ${err}`;
    errEl.hidden = false;
  } finally {
    isRefreshingSessions = false;
  }
}

async function refreshTransfers() {
  try {
    const transfers = await invoke("get_transfers");
    document.getElementById("transfer-count").textContent = pluralize(
      transfers.length,
      "file"
    );
    const list = document.getElementById("transfer-list");
    if (!transfers.length) {
      const empty = document.createElement("p");
      empty.className = "muted empty";
      empty.textContent = "Waiting for incoming sessions…";
      list.replaceChildren(empty);
      return;
    }
    const fragment = document.createDocumentFragment();
    for (const item of transfers) {
      const row = document.createElement("div");
      row.className = "transfer-item";

      const left = document.createElement("div");
      const strong = document.createElement("strong");
      strong.textContent = item.session_id;
      left.appendChild(strong);
      left.appendChild(document.createTextNode(` / ${item.filename}`));
      const meta = document.createElement("div");
      meta.className = "muted tabular";
      meta.textContent = `${(item.size_bytes / 1024).toFixed(1)} KB · ${String(item.sha256).slice(0, 12)}…`;
      left.appendChild(meta);

      const badge = document.createElement("span");
      badge.className = item.verified ? "sha-ok" : "sha-unverified";
      badge.textContent = item.verified ? "SHA-256 OK" : "UNVERIFIED";

      row.appendChild(left);
      row.appendChild(badge);
      fragment.appendChild(row);
    }
    list.replaceChildren(fragment);
  } catch (err) {
    showGlobalError(`Failed to load transfer history: ${err}`);
  }
}

async function loadInspectorFile(sessionId, filename) {
  const body = document.getElementById("inspector-content");
  body.textContent = "Loading…";
  try {
    const text = await invoke("get_session_file_text", { sessionId, filename });
    body.textContent =
      filename === "transcript.json" ? formatTranscriptJsonForDisplay(text) : text;
  } catch (err) {
    body.textContent = `Failed to read ${filename}: ${err}`;
  }
}

async function openInspector(session) {
  activeInspectorSession = session;
  document.getElementById("inspector-title").textContent = session.session_id;
  document.getElementById("inspector-subtitle").textContent =
    `${session.stage} · ${pluralize(session.files.length, "file")}`;
  const tabs = document.getElementById("inspector-tabs");
  tabs.innerHTML = "";
  const textFiles = session.files.filter((f) =>
    /\.(txt|json|md|log)$/i.test(f.filename)
  );
  if (!textFiles.length) {
    document.getElementById("inspector-content").textContent =
      "No text files yet. Click Process to transcribe this session.";
  } else {
    textFiles.sort((a, b) => {
      const rank = (n) =>
        n === "summary.txt"
          ? 0
          : n === "transcript.json"
          ? 1
          : n.endsWith("_error.txt")
          ? 2
          : 3;
      return rank(a.filename) - rank(b.filename);
    });
    textFiles.forEach((f, idx) => {
      const tab = document.createElement("button");
      tab.className = idx === 0 ? "seg-btn active" : "seg-btn";
      tab.type = "button";
      tab.role = "tab";
      tab.textContent = f.filename;
      tab.addEventListener("click", () => {
        for (const el of tabs.querySelectorAll(".seg-btn")) {
          el.classList.remove("active");
        }
        tab.classList.add("active");
        loadInspectorFile(session.session_id, f.filename);
      });
      tabs.appendChild(tab);
    });
    await loadInspectorFile(session.session_id, textFiles[0].filename);
  }
  document.getElementById("inspector-dialog").showModal();
}

function syncKeyPlaceholder() {
  const keyInput = document.getElementById("llm-api-key");
  const clearBtn = document.getElementById("llm-clear-key-btn");
  const currentOrigin = extractOrigin(document.getElementById("llm-base-url").value);
  const sameOrigin = savedLlmOrigin && currentOrigin && savedLlmOrigin === currentOrigin;
  if (hasSavedApiKey && !clearKeyPending && sameOrigin) {
    keyInput.placeholder = "Saved for this host (leave blank to keep)";
    clearBtn.hidden = false;
  } else {
    keyInput.placeholder = "Leave blank if not required";
    clearBtn.hidden = true;
  }
}

async function refreshLlmConfig() {
  const errEl = document.getElementById("llm-error");
  try {
    const cfg = await invoke("get_llm_config");
    document.getElementById("llm-base-url").value = cfg.base_url || "";
    document.getElementById("llm-model").value = cfg.model || "";
    document.getElementById("llm-auto-extract").checked = Boolean(cfg.auto_extract);
    savedLlmOrigin = extractOrigin(cfg.base_url || "");
    hasSavedApiKey = Boolean(cfg.has_api_key);
    clearKeyPending = false;
    syncKeyPlaceholder();
    updateRemoteLlmWarning();
    llmReadyForGlyph = Boolean(cfg.model && cfg.model.trim());
    renderHeroGlyphBar();
  } catch (err) {
    errEl.textContent = `Failed to load model config: ${err}`;
    errEl.hidden = false;
  }
}

document.getElementById("address-select").addEventListener("change", () => {
  renderQr().catch((err) => showGlobalError(`QR render failed: ${err}`));
});

document.getElementById("qr-expand-btn").addEventListener("click", async () => {
  if (!currentStatus) return;
  const { url, payload } = buildPairingPayload();
  await QRCode.toCanvas(document.getElementById("qr-modal-canvas"), payload, {
    width: 240,
    margin: 2,
  });
  document.getElementById("qr-modal-url").textContent = url;
  document.getElementById("qr-modal-cert").textContent =
    `cert_sha256: ${currentStatus.cert_sha256}`;
  document.getElementById("qr-dialog").showModal();
});

document.getElementById("qr-dialog-close-btn").addEventListener("click", () => {
  document.getElementById("qr-dialog").close();
});

document.getElementById("copy-token-btn").addEventListener("click", async () => {
  if (!currentStatus) return;
  const btn = document.getElementById("copy-token-btn");
  try {
    await navigator.clipboard.writeText(currentStatus.token);
    btn.textContent = "Copied";
    setTimeout(() => {
      btn.textContent = "Copy";
    }, 1500);
  } catch (err) {
    showGlobalError(`Failed to copy token: ${err}`);
  }
});

document.getElementById("rotate-token-btn").addEventListener("click", async () => {
  const btn = document.getElementById("rotate-token-btn");
  const now = Date.now();
  if (now > rotateConfirmUntil) {
    rotateConfirmUntil = now + 4000;
    btn.textContent = "Confirm?";
    setTimeout(() => {
      if (Date.now() >= rotateConfirmUntil) btn.textContent = "Rotate";
    }, 4100);
    return;
  }
  rotateConfirmUntil = 0;
  btn.textContent = "Rotate";
  try {
    await invoke("rotate_token");
    await refreshStatus();
  } catch (err) {
    showGlobalError(`Failed to rotate token: ${err}`);
  }
});

document.getElementById("choose-root-btn").addEventListener("click", async () => {
  try {
    const selected = await open({ directory: true, multiple: false });
    if (selected) {
      await invoke("set_storage_root", { path: selected });
      await refreshStatus();
      await refreshSessions();
    }
  } catch (err) {
    showGlobalError(`Failed to change storage root: ${err}`);
  }
});

document.getElementById("reveal-root-btn").addEventListener("click", async () => {
  try {
    await invoke("reveal_in_finder", { sessionId: null });
  } catch (err) {
    showGlobalError(`Failed to open storage folder: ${err}`);
  }
});

document.getElementById("import-audio-btn").addEventListener("click", async () => {
  const errEl = document.getElementById("session-error");
  errEl.hidden = true;
  try {
    const selected = await open({
      multiple: false,
      filters: [
        { name: "Audio", extensions: ["ogg", "opus", "m4a", "wav", "mp3"] },
      ],
    });
    if (!selected) return;
    await invoke("import_audio_file", {
      sourcePath: selected,
      sessionId: null,
    });
    await refreshSessions();
  } catch (err) {
    errEl.textContent = `Audio import failed: ${err}`;
    errEl.hidden = false;
  }
});

document.getElementById("inspector-close-btn").addEventListener("click", () => {
  document.getElementById("inspector-dialog").close();
});

document.getElementById("inspector-open-folder-btn").addEventListener("click", async () => {
  if (!activeInspectorSession) return;
  try {
    await invoke("reveal_in_finder", {
      sessionId: activeInspectorSession.session_id,
    });
  } catch (err) {
    showGlobalError(`Failed to open session folder: ${err}`);
  }
});

document.getElementById("inspector-copy-btn").addEventListener("click", async () => {
  const btn = document.getElementById("inspector-copy-btn");
  try {
    await navigator.clipboard.writeText(
      document.getElementById("inspector-content").textContent
    );
    btn.textContent = "Copied";
    setTimeout(() => {
      btn.textContent = "Copy";
    }, 1500);
  } catch (err) {
    showGlobalError(`Failed to copy text: ${err}`);
  }
});

for (const btn of document.querySelectorAll("[data-stage]")) {
  btn.addEventListener("click", () => {
    activeStageFilter = btn.dataset.stage;
    for (const el of document.querySelectorAll("[data-stage]")) {
      el.classList.toggle("active", el === btn);
    }
    renderSessions();
  });
}

document.getElementById("session-search").addEventListener("input", (e) => {
  activeSearchQuery = e.target.value;
  renderSessions();
});

document.addEventListener("keydown", (e) => {
  if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "f") {
    e.preventDefault();
    document.getElementById("session-search").focus();
  }
});

for (const btn of document.querySelectorAll("[data-channel]")) {
  btn.addEventListener("click", () => {
    updateChannel = btn.dataset.channel;
    pendingDownloadUrl = null;
    document.getElementById("download-update-btn").hidden = true;
    document.getElementById("update-status").textContent = "";
    for (const el of document.querySelectorAll("[data-channel]")) {
      el.classList.toggle("active", el === btn);
    }
  });
}

const checkUpdateBtn = document.getElementById("check-update-btn");
const downloadUpdateBtn = document.getElementById("download-update-btn");
const updateStatusEl = document.getElementById("update-status");

checkUpdateBtn.addEventListener("click", async () => {
  checkUpdateBtn.disabled = true;
  downloadUpdateBtn.hidden = true;
  pendingDownloadUrl = null;
  updateStatusEl.style.color = "";
  updateStatusEl.textContent = "Checking…";
  try {
    const version = currentStatus?.version ?? "0.0.0";
    const result = await checkLatestDesktopRelease({
      currentVersion: version,
      platform: detectDesktopPlatform(navigator.userAgent),
      channel: updateChannel,
    });
    updateStatusEl.textContent = result.message;
    if (result.status === "error") {
      updateStatusEl.style.color = "var(--danger)";
    } else if (result.status === "update-available" && result.downloadUrl) {
      pendingDownloadUrl = result.downloadUrl;
      downloadUpdateBtn.textContent = `Download ${result.latestVersion}`;
      downloadUpdateBtn.hidden = false;
    }
  } finally {
    checkUpdateBtn.disabled = false;
  }
});

downloadUpdateBtn.addEventListener("click", async () => {
  if (!pendingDownloadUrl) return;
  try {
    await invoke("open_external_url", { url: pendingDownloadUrl });
  } catch (err) {
    updateStatusEl.textContent = String(err);
    updateStatusEl.style.color = "var(--danger)";
  }
});

document.getElementById("llm-base-url").addEventListener("input", () => {
  setBadge(document.getElementById("llm-probe-status"), "Not tested");
  clearKeyPending = false;
  syncKeyPlaceholder();
  updateRemoteLlmWarning();
});

document.getElementById("llm-model").addEventListener("input", () => {
  setBadge(document.getElementById("llm-probe-status"), "Not tested");
});

document.getElementById("llm-clear-key-btn").addEventListener("click", () => {
  clearKeyPending = true;
  document.getElementById("llm-api-key").value = "";
  syncKeyPlaceholder();
});

document.getElementById("hero-glyph-btn").addEventListener("click", () => {
  if (!prefersReducedMotion) {
    glyphRippleStartMs = performance.now();
  }
  playLockIn();
  drawHeroGlyphMatrix();
});

document.getElementById("sound-toggle-btn").addEventListener("click", () => {
  const next = !isTactileSoundEnabled();
  setTactileSoundEnabled(next);
  const btn = document.getElementById("sound-toggle-btn");
  btn.textContent = next ? "Sound: Soft" : "Sound: Off";
  btn.setAttribute("aria-pressed", String(next));
  if (next) playClick();
});

document.getElementById("llm-test-btn").addEventListener("click", async () => {
  const btn = document.getElementById("llm-test-btn");
  const statusEl = document.getElementById("llm-probe-status");
  const errEl = document.getElementById("llm-error");
  const datalist = document.getElementById("llm-model-list");
  errEl.hidden = true;
  errEl.textContent = "";
  setBadge(statusEl, "Probing…");
  btn.disabled = true;
  try {
    const result = await invoke("probe_llm_connection", {
      baseUrl: document.getElementById("llm-base-url").value,
      model: document.getElementById("llm-model").value,
      apiKey: document.getElementById("llm-api-key").value || null,
    });
    setBadge(statusEl, formatProbeStatus(result), result.reachable ? "ok" : "error");
    llmReadyForGlyph = Boolean(result.reachable);
    renderHeroGlyphBar();
    if (result.reachable) playLockIn();
    else playErrorDetent();
    datalist.innerHTML = "";
    for (const modelId of result.models || []) {
      const opt = document.createElement("option");
      opt.value = modelId;
      datalist.appendChild(opt);
    }
    const modelInput = document.getElementById("llm-model");
    if (!modelInput.value && result.models && result.models.length > 0) {
      modelInput.value = result.models[0];
    }
  } catch (err) {
    datalist.innerHTML = "";
    llmReadyForGlyph = false;
    renderHeroGlyphBar();
    playErrorDetent();
    setBadge(statusEl, "Unreachable", "error");
    errEl.textContent = String(err);
    errEl.hidden = false;
  } finally {
    btn.disabled = false;
  }
});

document.getElementById("llm-save-btn").addEventListener("click", async () => {
  const btn = document.getElementById("llm-save-btn");
  const errEl = document.getElementById("llm-error");
  errEl.hidden = true;
  errEl.textContent = "";
  btn.disabled = true;
  try {
    const saved = await invoke("save_llm_config_command", {
      baseUrl: document.getElementById("llm-base-url").value,
      model: document.getElementById("llm-model").value,
      apiKey: document.getElementById("llm-api-key").value || null,
      clearApiKey: clearKeyPending,
      autoExtract: document.getElementById("llm-auto-extract").checked,
      timeoutSecs: null,
    });
    document.getElementById("llm-base-url").value = saved.base_url;
    document.getElementById("llm-model").value = saved.model;
    document.getElementById("llm-api-key").value = "";
    savedLlmOrigin = extractOrigin(saved.base_url);
    hasSavedApiKey = Boolean(saved.has_api_key);
    clearKeyPending = false;
    syncKeyPlaceholder();
    updateRemoteLlmWarning();
    btn.textContent = "Saved";
    setTimeout(() => {
      btn.textContent = "Save Model";
    }, 1500);
  } catch (err) {
    errEl.textContent = String(err);
    errEl.hidden = false;
  } finally {
    btn.disabled = false;
  }
});

refreshStatus();
refreshLlmConfig();
refreshTransfers();
refreshSessions();
renderHeroGlyphBar();
startGlyphLoop();
setInterval(() => {
  refreshTransfers();
  refreshSessions();
}, 3000);
