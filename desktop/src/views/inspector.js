import QRCode from "qrcode";
import { createAudioPlayer } from "../components/audio_player.js";
import {
  formatBytes,
  formatDurationMs,
  formatTimeOfDay,
  formatTranscript,
  humanSessionTitle,
  memoryStatusMeta,
  parseTranscriptSegments,
  pluralize,
  stageLabel,
} from "../core/copy.js";
import { ipc } from "../core/ipc.js";
import { isPhoneSyncActive, selectActiveSession } from "../core/store.js";
import { findPrimaryAudioFile } from "../core/waveform.js";

export function mountOnboarding(status, { onImport, onOpenSettings }) {
  const wrap = document.createElement("div");
  wrap.className = "onboarding";

  const heading = document.createElement("h2");
  heading.textContent = "Welcome to Audio Lifelog";
  const body = document.createElement("p");
  body.textContent =
    "Pair your Android phone to automatically receive recordings, or drop in an audio file to transcribe and summarize locally.";

  wrap.append(heading, body);

  if (status && status.addresses?.length > 0) {
    const qrFrame = document.createElement("div");
    qrFrame.className = "onboarding-qr";
    const canvas = document.createElement("canvas");
    canvas.width = 168;
    canvas.height = 168;
    canvas.setAttribute("aria-label", "Pairing QR code");
    const host = status.addresses[0].ip;
    const hostFmt = host.includes(":") && !host.startsWith("[") ? `[${host}]` : host;
    const payload = JSON.stringify({
      url: `https://${hostFmt}:${status.port}`,
      token: status.token,
      cert_sha256: status.cert_sha256,
    });
    QRCode.toCanvas(canvas, payload, { width: 168, margin: 1 }).catch(() => {});
    qrFrame.appendChild(canvas);
    wrap.appendChild(qrFrame);
  }

  const row = document.createElement("div");
  row.className = "btn-row";
  const importBtn = document.createElement("button");
  importBtn.type = "button";
  importBtn.className = "btn primary";
  importBtn.textContent = "Import Audio File…";
  importBtn.addEventListener("click", onImport);

  const pairBtn = document.createElement("button");
  pairBtn.type = "button";
  pairBtn.className = "btn";
  pairBtn.textContent = "Phone Settings…";
  pairBtn.addEventListener("click", () => onOpenSettings("phone"));

  row.append(importBtn, pairBtn);
  wrap.appendChild(row);
  return wrap;
}

export function mountInspector(
  container,
  store,
  {
    onTranscribe,
    onSummarize,
    onRetainMemory = () => {},
    onImport,
    onImportPhone = () => {},
    onOpenSettings,
    audioPlayerOptions = {},
  }
) {
  let loadedKey = "";
  let loadedText = "";
  let loadedSegments = null;
  let loadedBodyEl = null;
  let loadedPending = false;
  let activePlayerKey = "";
  let activePlayer = null;
  let lastRenderSig = "";
  let copyTimer = 0;

  function disposeActivePlayer() {
    if (activePlayer) {
      activePlayer.dispose();
      activePlayer = null;
      activePlayerKey = "";
    }
  }

  const topbar = document.createElement("div");
  topbar.className = "inspector-topbar";
  const seg = document.createElement("div");
  seg.className = "segmented";
  seg.setAttribute("role", "tablist");
  seg.setAttribute("aria-label", "Recording views");
  const tabDefs = [
    { id: "summary", label: "Notes" },
    { id: "transcript", label: "Transcript" },
    { id: "files", label: "Files" },
  ];
  const tabBtns = new Map();
  for (let idx = 0; idx < tabDefs.length; idx += 1) {
    const t = tabDefs[idx];
    const b = document.createElement("button");
    b.type = "button";
    b.id = `inspector-tab-${t.id}`;
    b.className = "seg-btn";
    b.setAttribute("role", "tab");
    b.setAttribute("aria-controls", "inspector-tabpanel");
    b.textContent = t.label;
    b.addEventListener("click", () => store.setState({ inspectorTab: t.id }));
    b.addEventListener("keydown", (evt) => {
      if (evt.key === "ArrowRight" || evt.key === "ArrowLeft" || evt.key === "Home" || evt.key === "End") {
        evt.preventDefault?.();
        let nextIdx = idx;
        if (evt.key === "ArrowRight") nextIdx = (idx + 1) % tabDefs.length;
        else if (evt.key === "ArrowLeft") nextIdx = (idx - 1 + tabDefs.length) % tabDefs.length;
        else if (evt.key === "Home") nextIdx = 0;
        else if (evt.key === "End") nextIdx = tabDefs.length - 1;
        const nextDef = tabDefs[nextIdx];
        store.setState({ inspectorTab: nextDef.id });
        tabBtns.get(nextDef.id)?.focus?.();
      }
    });
    seg.appendChild(b);
    tabBtns.set(t.id, b);
  }

  const actionRow = document.createElement("div");
  actionRow.className = "btn-row";
  topbar.append(seg, actionRow);

  const scroll = document.createElement("div");
  scroll.id = "inspector-tabpanel";
  scroll.className = "inspector-scroll";
  scroll.setAttribute("role", "tabpanel");

  const copyLive = document.createElement("span");
  copyLive.className = "sr-only";
  copyLive.setAttribute("role", "status");
  copyLive.setAttribute("aria-live", "polite");

  const footer = document.createElement("div");
  footer.className = "inspector-footer";
  const footerLeft = document.createElement("span");
  footerLeft.textContent = "Stored privately on this computer.";
  const footerRight = document.createElement("span");
  footerRight.className = "tabular";
  footer.append(footerLeft, footerRight);

  container.replaceChildren(topbar, scroll, copyLive, footer);

  function renderTranscriptSegments(target, segments) {
    if (!segments.length) {
      const empty = document.createElement("p");
      empty.className = "doc-empty";
      empty.textContent = "No speech was detected in this recording.";
      target.replaceChildren(empty);
      return;
    }
    const list = document.createElement("div");
    list.className = "transcript-list";
    for (const seg of segments) {
      const row = document.createElement("div");
      row.className = "transcript-row";
      if (seg.label) {
        if (activePlayer) {
          const tsBtn = document.createElement("button");
          tsBtn.type = "button";
          tsBtn.className = "transcript-ts tabular";
          tsBtn.textContent = seg.label;
          tsBtn.setAttribute("aria-label", `Jump to ${seg.label}`);
          tsBtn.addEventListener("click", async () => {
            const player = activePlayer;
            if (!player) return;
            const ok = await player.ensureLoaded();
            if (ok && activePlayer === player) player.seekTo(seg.start);
          });
          row.appendChild(tsBtn);
        } else {
          const tsText = document.createElement("span");
          tsText.className = "transcript-ts tabular is-static";
          tsText.textContent = seg.label;
          row.appendChild(tsText);
        }
      } else {
        const spacer = document.createElement("span");
        spacer.setAttribute("aria-hidden", "true");
        row.appendChild(spacer);
      }
      const txt = document.createElement("p");
      txt.className = "transcript-text";
      txt.textContent = seg.text;
      row.appendChild(txt);
      list.appendChild(row);
    }
    target.replaceChildren(list);
  }

  async function ensureFileContent(session, tab, bodyEl) {
    const targetFile = tab === "summary" ? "summary.txt" : "transcript.json";
    const key = `${session.session_id}:${targetFile}:${session.has_summary_txt}:${session.has_transcript}`;
    loadedBodyEl = bodyEl;
    if (key === loadedKey) {
      if (loadedPending) {
        bodyEl.textContent = "Loading…";
      } else if (tab === "transcript" && loadedSegments) {
        renderTranscriptSegments(bodyEl, loadedSegments);
      } else {
        bodyEl.textContent = loadedText;
      }
      return;
    }
    loadedKey = key;
    loadedText = "";
    loadedSegments = null;
    loadedPending = true;
    bodyEl.textContent = "Loading…";
    try {
      const raw = await ipc.getFileText(session.session_id, targetFile);
      if (loadedKey !== key) return;
      loadedPending = false;
      const target = loadedBodyEl || bodyEl;
      if (tab === "transcript") {
        loadedSegments = parseTranscriptSegments(raw);
        loadedText = formatTranscript(raw);
        if (loadedSegments) renderTranscriptSegments(target, loadedSegments);
        else target.textContent = loadedText;
      } else {
        loadedText = raw.trim();
        target.textContent = loadedText;
      }
    } catch (err) {
      if (loadedKey !== key) return;
      const target = loadedBodyEl || bodyEl;
      loadedKey = "";
      loadedText = "";
      loadedSegments = null;
      loadedPending = false;
      target.textContent = `Could not open ${targetFile}: ${err}`;
    }
  }

  return function render(state) {
    const session = selectActiveSession(state);
    if (!session) {
      disposeActivePlayer();
      const hasOnPhone = (state.phoneRecordings ?? []).some((r) => r.sync_status === "on_phone");
      const emptySig = JSON.stringify([
        "empty",
        state.sessions.length,
        hasOnPhone,
        state.status?.addresses?.[0]?.ip ?? "",
        state.status?.addresses?.length ?? 0,
        state.status?.port ?? 0,
        state.status?.token ?? "",
        state.status?.cert_sha256 ?? "",
      ]);
      if (emptySig === lastRenderSig) return;
      lastRenderSig = emptySig;
      topbar.style.display = "none";
      footerRight.textContent = "";
      if (!state.sessions.length && !hasOnPhone) {
        scroll.replaceChildren(mountOnboarding(state.status, { onImport, onOpenSettings }));
      } else {
        const empty = document.createElement("p");
        empty.className = "doc-empty";
        empty.textContent = "Select a recording on the left to read its notes and transcript.";
        scroll.replaceChildren(empty);
      }
      return;
    }

    if (session.on_phone) {
      disposeActivePlayer();
      const phoneSig = JSON.stringify([
        "phone",
        session.session_id,
        session.display_name ?? "",
        session.recorded_at_ms ?? 0,
        session.duration_ms ?? 0,
        session.size_bytes ?? 0,
        isPhoneSyncActive(state.phoneSync),
      ]);
      if (phoneSig === lastRenderSig) return;
      lastRenderSig = phoneSig;
      topbar.style.display = "none";
      const article = document.createElement("article");
      article.className = "inspector-article";

      const h = document.createElement("h2");
      h.className = "doc-title";
      h.textContent = session.display_name || humanSessionTitle(session.session_id);

      const meta = document.createElement("p");
      meta.className = "doc-meta tabular";
      const badge = document.createElement("span");
      badge.className = "on-phone-badge";
      const badgeIcon = document.createElement("span");
      badgeIcon.setAttribute("aria-hidden", "true");
      badgeIcon.textContent = "↗";
      const badgeText = document.createElement("span");
      badgeText.textContent = "On phone";
      badge.append(badgeIcon, badgeText);
      meta.appendChild(badge);

      const parts = [];
      const timeStr = formatTimeOfDay(session.recorded_at_ms);
      if (timeStr) parts.push(timeStr);
      const durStr = formatDurationMs(session.duration_ms);
      if (durStr) parts.push(durStr);
      if (typeof session.size_bytes === "number" && session.size_bytes > 0) {
        parts.push(formatBytes(session.size_bytes));
      }
      if (parts.length) {
        const detail = document.createElement("span");
        detail.textContent = ` · ${parts.join(" · ")}`;
        meta.appendChild(detail);
      }

      const disabledDeck = document.createElement("div");
      disabledDeck.className = "audio-disabled-note";
      disabledDeck.setAttribute("role", "note");
      const playBtn = document.createElement("button");
      playBtn.type = "button";
      playBtn.className = "play-toggle";
      playBtn.disabled = true;
      playBtn.textContent = "Play";
      playBtn.setAttribute("aria-disabled", "true");
      const noteText = document.createElement("span");
      noteText.textContent = "Audio is still on your phone. Import this recording to play and transcribe it.";
      const importBtn = document.createElement("button");
      importBtn.type = "button";
      importBtn.className = "btn primary";
      const syncActive = isPhoneSyncActive(state.phoneSync);
      importBtn.disabled = syncActive;
      importBtn.textContent = syncActive ? "Syncing…" : "Import from Phone";
      importBtn.addEventListener("click", () => onImportPhone([session.session_id]));
      disabledDeck.append(playBtn, noteText, importBtn);

      article.append(h, meta, disabledDeck);
      scroll.replaceChildren(article);
      footerRight.textContent = session.session_id;
      return;
    }

    const activeJob = state.inFlight.get(session.session_id) ?? "";
    const renderSig = JSON.stringify([
      session.session_id,
      session.stage,
      Boolean(session.has_summary_txt),
      Boolean(session.has_transcript),
      Boolean(session.has_processing_error),
      Boolean(session.has_extraction_error),
      session.error_preview ?? "",
      Boolean(state.hindsightConfig?.enabled),
      session.hindsight_status ?? "",
      Boolean(session.has_hindsight_error),
      session.hindsight_error ?? "",
      state.inspectorTab,
      activeJob,
      (session.files ?? []).map((f) => [f.filename, f.size_bytes ?? 0]),
    ]);
    if (renderSig === lastRenderSig) return;
    lastRenderSig = renderSig;

    topbar.style.display = "flex";
    scroll.setAttribute("aria-labelledby", `inspector-tab-${state.inspectorTab}`);
    for (const [id, btn] of tabBtns.entries()) {
      const active = state.inspectorTab === id;
      btn.classList.toggle("active", active);
      btn.setAttribute("aria-selected", String(active));
      btn.setAttribute("tabindex", active ? "0" : "-1");
    }

    // Header actions tailored to current session state
    const acts = [];
    if (session.stage === "Incoming" || session.stage === "Processing") {
      const primary = document.createElement("button");
      primary.type = "button";
      primary.className = "btn primary";
      primary.disabled = Boolean(activeJob);
      primary.textContent =
        activeJob === "transcribing"
          ? "Transcribing…"
          : session.has_processing_error
          ? "Try Again"
          : "Transcribe";
      primary.addEventListener("click", () => onTranscribe(session.session_id));
      acts.push(primary);
    } else if (session.has_transcript) {
      const sumBtn = document.createElement("button");
      sumBtn.type = "button";
      sumBtn.className = session.has_summary_txt ? "btn" : "btn primary";
      sumBtn.disabled = Boolean(activeJob);
      sumBtn.textContent =
        activeJob === "summarizing"
          ? "Summarizing…"
          : session.has_summary_txt
          ? "Regenerate"
          : "Summarize";
      sumBtn.addEventListener("click", () => onSummarize(session.session_id));
      acts.push(sumBtn);

      const memoryEnabled = Boolean(state.hindsightConfig?.enabled);
      if (memoryEnabled || session.hindsight_status) {
        const memBtn = document.createElement("button");
        memBtn.type = "button";
        memBtn.className = session.has_hindsight_error ? "btn primary" : "btn";
        memBtn.disabled = Boolean(activeJob) || !memoryEnabled;
        memBtn.textContent =
          activeJob === "indexing"
            ? "Indexing…"
            : session.has_hindsight_error
            ? "Retry Sync"
            : session.hindsight_status === "indexed"
            ? "Re-index"
            : "Save to Memory";
        memBtn.addEventListener("click", () => onRetainMemory(session.session_id));
        acts.push(memBtn);
      }
    }

    if (
      (state.inspectorTab === "summary" && session.has_summary_txt) ||
      (state.inspectorTab === "transcript" && session.has_transcript)
    ) {
      const copyBtn = document.createElement("button");
      copyBtn.type = "button";
      copyBtn.className = "btn";
      copyBtn.textContent = "Copy";
      copyBtn.addEventListener("click", async () => {
        if (!loadedText) return;
        try {
          await navigator.clipboard.writeText(loadedText);
          copyBtn.textContent = "Copied";
          copyLive.textContent = "";
          copyLive.textContent = "Copied to clipboard.";
          clearTimeout(copyTimer);
          copyTimer = setTimeout(() => {
            copyBtn.textContent = "Copy";
          }, 1400);
        } catch (err) {
          store.setState({ globalError: `Could not copy text: ${err}` });
        }
      });
      acts.push(copyBtn);
    }

    const revealBtn = document.createElement("button");
    revealBtn.type = "button";
    revealBtn.className = "btn ghost";
    revealBtn.textContent = "Show in Folder";
    revealBtn.addEventListener("click", () => {
      ipc.revealFolder(session.session_id).catch((err) => {
        store.setState({ globalError: `Could not open folder: ${err}` });
      });
    });
    acts.push(revealBtn);
    actionRow.replaceChildren(...acts);

    // Article body
    const article = document.createElement("article");
    article.className = "inspector-article";

    const h = document.createElement("h2");
    h.className = "doc-title";
    h.textContent = humanSessionTitle(session.session_id);

    const meta = document.createElement("p");
    meta.className = "doc-meta tabular";
    const metaText = document.createElement("span");
    metaText.textContent = `${stageLabel(session)} · ${pluralize(session.files.length, "file")} `;
    meta.appendChild(metaText);
    const memMeta = memoryStatusMeta(session.hindsight_status);
    if (memMeta) {
      const pill = document.createElement("span");
      pill.className = `status-pill is-${memMeta.tone}`;
      const dot = document.createElement("span");
      dot.className = `status-dot ${memMeta.tone}`;
      dot.setAttribute("aria-hidden", "true");
      const pillText = document.createElement("span");
      pillText.textContent = memMeta.label;
      pill.append(dot, pillText);
      meta.appendChild(pill);
    }
    article.append(h, meta);

    const primaryAudio = findPrimaryAudioFile(session.files);
    if (primaryAudio) {
      const nextKey = `${session.session_id}:${primaryAudio.filename}`;
      if (nextKey !== activePlayerKey) {
        disposeActivePlayer();
        activePlayerKey = nextKey;
        activePlayer = createAudioPlayer(session.session_id, primaryAudio, {
          loadAudioBytes: (sid, fname) => ipc.getSessionAudioBytes(sid, fname),
          ...audioPlayerOptions,
        });
      }
      article.appendChild(activePlayer.element);
    } else {
      disposeActivePlayer();
    }

    if (session.error_preview) {
      const callout = document.createElement("div");
      callout.className = "doc-callout";
      callout.setAttribute("role", "alert");
      callout.textContent = session.error_preview;
      article.appendChild(callout);
    }
    if (session.has_hindsight_error && session.hindsight_error) {
      const memCallout = document.createElement("div");
      memCallout.className = "doc-callout";
      memCallout.setAttribute("role", "alert");
      memCallout.textContent = `Memory sync failed: ${session.hindsight_error}`;
      article.appendChild(memCallout);
    }

    if (state.inspectorTab === "files") {
      const list = document.createElement("div");
      list.className = "file-list";
      for (const f of session.files) {
        const row = document.createElement("div");
        row.className = "file-row";
        const left = document.createElement("div");
        const fn = document.createElement("div");
        fn.style.fontWeight = "500";
        fn.textContent = f.filename;
        const sz = document.createElement("div");
        sz.className = "setting-hint tabular";
        sz.textContent = formatBytes(f.size_bytes);
        left.append(fn, sz);

        const saveBtn = document.createElement("button");
        saveBtn.type = "button";
        saveBtn.className = "btn";
        saveBtn.textContent = "Save As…";
        saveBtn.addEventListener("click", () => {
          ipc.saveFileAs(session.session_id, f.filename).catch((err) => {
            store.setState({ globalError: `Could not save ${f.filename}: ${err}` });
          });
        });
        row.append(left, saveBtn);
        list.appendChild(row);
      }
      article.appendChild(list);
    } else if (state.inspectorTab === "summary") {
      if (!session.has_summary_txt) {
        const empty = document.createElement("p");
        empty.className = "doc-empty";
        empty.textContent = session.has_transcript
          ? "No notes yet. Click Summarize to create concise notes with your local AI model."
          : "Transcribe this recording first to read its transcript and generate notes.";
        article.appendChild(empty);
      } else {
        const prose = document.createElement("pre");
        prose.className = "doc-prose";
        prose.style.fontFamily = "inherit";
        article.appendChild(prose);
        ensureFileContent(session, "summary", prose);
      }
    } else {
      if (!session.has_transcript) {
        const empty = document.createElement("p");
        empty.className = "doc-empty";
        empty.textContent = "This recording hasn't been transcribed yet. Click Transcribe to begin.";
        article.appendChild(empty);
      } else {
        const wrap = document.createElement("div");
        wrap.className = "doc-transcript-wrap";
        article.appendChild(wrap);
        ensureFileContent(session, "transcript", wrap);
      }
    }

    scroll.replaceChildren(article);
    footerRight.textContent = session.session_id;
  };
}
