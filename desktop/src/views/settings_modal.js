import QRCode from "qrcode";
import { AI_PRESETS, WHISPER_PROFILES, detectPresetId } from "../core/copy.js";
import { ipc } from "../core/ipc.js";
import {
  accuracyBarMeta,
  cardActionState,
  formatModelBytes,
  formatProgressSummary,
} from "../core/model_catalog.js";
import { extractOrigin, formatProbeStatus } from "../llm_ui.js";
import { LOCAL_TOOLS, checkLocalToolUpdates, resolveToolEndpoint } from "../local_tools.js";
import {
  isTactileSoundEnabled,
  playClick,
  playErrorDetent,
  playLockIn,
  setTactileSoundEnabled,
} from "../tactile_audio.js";
import { checkLatestDesktopRelease, detectDesktopPlatform } from "../updater.js";

/** Native-feeling tabbed Settings sheet (⌘,) with progressive disclosure. */
export function mountSettingsModal(dialog, store, { onRefreshAll }) {
  let activeTab = "phone";
  let rotateArmedUntil = 0;
  let clearKeyPending = false;
  let clearMemKeyPending = false;
  let pendingUpdate = null;
  let checkingUpdates = false;
  let updateCheckSeq = 0;
  let installingUpdate = false;
  let updateFailedFallbackUrl = null;
  let updateMsg = "";
  let updateTone = "";
  let probeMsg = "";
  let probeTone = "";
  let memProbeMsg = "";
  let memProbeTone = "";
  let llmStatusState = "idle"; // "idle" | "checking" | "ok" | "err"
  let memStatusState = "idle"; // "idle" | "checking" | "ok" | "err"
  let checkingToolUpdates = false;
  let toolUpdatesMap = null;
  let toolUpdatesMsg = "";
  let toolUpdatesTone = "";
  let discoveredModels = [];
  let modelMsg = "";
  let modelTone = "";
  let deleteArmedId = null;
  let catalogFetchInFlight = false;
  let modelCardRefs = new Map();
  let lastRenderedCatalogSig = "";
  let lastRenderedTranscribing = false;

  function isAnyTranscriptionActive(state) {
    if (!state?.inFlight || typeof state.inFlight.values !== "function") return false;
    for (const kind of state.inFlight.values()) {
      if (kind === "transcribing") return true;
    }
    return false;
  }

  function catalogStructureSignature(catalog) {
    const models = catalog?.models ?? [];
    return JSON.stringify({
      activeDownload: catalog?.active_download_model_id ?? null,
      selected: catalog?.selection?.selected_model_id ?? null,
      needsReselect: Boolean(catalog?.selection?.needs_reselect),
      migrationNote: catalog?.selection?.migration_note ?? null,
      items: models.map((m) => [
        m.spec?.id ?? "",
        m.state ?? "",
        Boolean(m.is_selected),
        Boolean(m.is_recommended),
        m.error_code ?? null,
        m.error_message ?? null,
      ]),
    });
  }

  function patchCatalogProgressInPlace(catalog) {
    const models = catalog?.models ?? [];
    let patched = false;
    for (const entry of models) {
      const ref = modelCardRefs.get(entry.spec?.id);
      if (!ref) continue;
      if (ref.track && ref.fill && ref.text) {
        const pct = Math.max(0, Math.min(100, Number(entry.percent ?? 0)));
        ref.track.setAttribute("aria-valuenow", String(pct));
        ref.fill.style.width = `${pct}%`;
        ref.text.textContent = formatProgressSummary(entry);
        patched = true;
      }
    }
    return patched;
  }

  async function refreshModels(force = false) {
    if (catalogFetchInFlight && !force) return;
    catalogFetchInFlight = true;
    store.setState({ modelCatalogLoading: true, modelCatalogError: "" });
    try {
      const next = await ipc.listTranscriptionModels();
      store.setState({
        modelCatalog: next,
        modelCatalogError: "",
        modelCatalogLoading: false,
      });
    } catch (err) {
      modelMsg = String(err);
      modelTone = "err";
      store.setState({
        modelCatalogError: `Could not load local model catalog: ${err}`,
        modelCatalogLoading: false,
      });
    } finally {
      catalogFetchInFlight = false;
    }
    if (dialog.open && activeTab === "transcription") {
      renderTranscriptionTab(store.getState());
    }
  }

  const header = document.createElement("div");
  header.className = "sheet-header";
  const seg = document.createElement("div");
  seg.className = "segmented";
  seg.setAttribute("role", "tablist");
  seg.setAttribute("aria-label", "Settings sections");
  const tabs = [
    { id: "phone", label: "Phone & Sync" },
    { id: "transcription", label: "Transcription" },
    { id: "ai", label: "AI Notes" },
    { id: "memory", label: "Memory" },
    { id: "updates", label: "Updates & Privacy" },
  ];
  const tabBtns = new Map();
  for (const t of tabs) {
    const b = document.createElement("button");
    b.type = "button";
    b.className = "seg-btn";
    b.setAttribute("role", "tab");
    b.setAttribute("aria-selected", "false");
    b.textContent = t.label;
    b.addEventListener("click", () => {
      activeTab = t.id;
      render();
      if (t.id === "transcription") {
        const st = store.getState();
        if (!st.modelCatalog || st.modelCatalogError) {
          refreshModels();
        }
      }
    });
    seg.appendChild(b);
    tabBtns.set(t.id, b);
  }
  const doneBtn = document.createElement("button");
  doneBtn.type = "button";
  doneBtn.className = "btn primary";
  doneBtn.textContent = "Done";
  doneBtn.addEventListener("click", () => dialog.close());
  header.append(seg, doneBtn);

  const body = document.createElement("div");
  body.className = "sheet-body";
  dialog.replaceChildren(header, body);

  function renderPhoneTab(state) {
    const status = state.status;
    if (!status) {
      const p = document.createElement("p");
      p.className = "setting-hint";
      p.textContent = "Loading connection details…";
      body.replaceChildren(p);
      return;
    }

    const intro = document.createElement("p");
    intro.className = "setting-hint";
    intro.textContent =
      "Open Audio Lifelog on your Android phone, go to Settings → Scan Pairing QR, and point your camera here.";

    const qrFrame = document.createElement("div");
    qrFrame.className = "qr-frame";
    const canvas = document.createElement("canvas");
    canvas.className = "qr-canvas";
    canvas.width = 160;
    canvas.height = 160;
    canvas.setAttribute("aria-label", "Pairing QR code");

    const right = document.createElement("div");
    right.className = "setting-row";
    right.style.flex = "1";
    right.style.minWidth = "200px";

    const addrLabel = document.createElement("label");
    addrLabel.className = "setting-label";
    addrLabel.setAttribute("for", "settings-address-select");
    addrLabel.textContent = "Address";
    const addrSelect = document.createElement("select");
    addrSelect.id = "settings-address-select";
    addrSelect.className = "select";
    const hasReal = status.addresses?.length > 0;
    const addrs = hasReal ? status.addresses : [{ kind: "this computer only", ip: "127.0.0.1" }];
    const describeKind = (kind) => {
      if (kind === "tailscale") return "Tailscale — works anywhere";
      if (kind === "lan") return "Local Wi-Fi";
      return kind;
    };
    for (const a of addrs) {
      const opt = document.createElement("option");
      opt.value = a.ip;
      opt.textContent = `${a.ip} (${describeKind(a.kind)})`;
      addrSelect.appendChild(opt);
    }

    const buildPayload = () => {
      const host = addrSelect.value || "127.0.0.1";
      const fmt = host.includes(":") && !host.startsWith("[") ? `[${host}]` : host;
      return JSON.stringify({
        url: `https://${fmt}:${status.port}`,
        token: status.token,
        cert_sha256: status.cert_sha256,
      });
    };
    const drawQr = () => {
      QRCode.toCanvas(canvas, buildPayload(), { width: 160, margin: 1 }).catch((err) => {
        store.setState({ globalError: `Could not render pairing QR code: ${err}` });
      });
    };
    addrSelect.addEventListener("change", drawQr);
    drawQr();

    right.append(addrLabel, addrSelect);
    if (!hasReal) {
      const warn = document.createElement("p");
      warn.className = "feedback-warn";
      warn.style.margin = "4px 0 0 0";
      warn.textContent = "Connect to Wi-Fi or Tailscale so your phone can reach this computer.";
      right.appendChild(warn);
    }
    qrFrame.append(canvas, right);

    // Progressive disclosure: technical credentials tucked away cleanly.
    const details = document.createElement("details");
    details.className = "details-block";
    const sum = document.createElement("summary");
    sum.textContent = "Connection details";
    details.appendChild(sum);

    const keyRow = document.createElement("div");
    keyRow.className = "setting-row";
    const kLabel = document.createElement("span");
    kLabel.className = "setting-label";
    kLabel.textContent = "Pairing key";
    const kInline = document.createElement("div");
    kInline.className = "btn-row";
    const kVal = document.createElement("code");
    kVal.className = "mono";
    kVal.textContent =
      status.token.length > 12 ? `${status.token.slice(0, 8)}…${status.token.slice(-4)}` : status.token;
    const copyBtn = document.createElement("button");
    copyBtn.type = "button";
    copyBtn.className = "btn";
    copyBtn.textContent = "Copy";
    copyBtn.addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(status.token);
        copyBtn.textContent = "Copied";
        setTimeout(() => { copyBtn.textContent = "Copy"; }, 1400);
      } catch (err) {
        store.setState({ globalError: `Could not copy pairing key: ${err}` });
      }
    });
    const resetBtn = document.createElement("button");
    resetBtn.type = "button";
    resetBtn.className = "btn";
    resetBtn.textContent = "Reset Key";
    resetBtn.addEventListener("click", async () => {
      if (Date.now() > rotateArmedUntil) {
        rotateArmedUntil = Date.now() + 4000;
        resetBtn.textContent = "Confirm Reset?";
        setTimeout(() => {
          if (Date.now() >= rotateArmedUntil) resetBtn.textContent = "Reset Key";
        }, 4100);
        return;
      }
      rotateArmedUntil = 0;
      try {
        await ipc.rotateToken();
        await onRefreshAll();
        render();
      } catch (err) {
        resetBtn.textContent = "Reset Key";
        store.setState({ globalError: `Could not reset pairing key: ${err}` });
      }
    });
    const copyJsonBtn = document.createElement("button");
    copyJsonBtn.type = "button";
    copyJsonBtn.className = "btn";
    copyJsonBtn.textContent = "Copy Setup Code";
    let copyJsonTimer = 0;
    copyJsonBtn.addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(buildPayload());
        copyJsonBtn.textContent = "Copied";
        clearTimeout(copyJsonTimer);
        copyJsonTimer = setTimeout(() => { copyJsonBtn.textContent = "Copy Setup Code"; }, 1400);
      } catch (err) {
        store.setState({ globalError: `Could not copy setup code: ${err}` });
      }
    });
    kInline.append(kVal, copyBtn, copyJsonBtn, resetBtn);
    keyRow.append(kLabel, kInline);

    const fp = document.createElement("p");
    fp.className = "setting-hint mono";
    fp.style.marginTop = "10px";
    fp.style.wordBreak = "break-all";
    fp.textContent = `Security fingerprint: ${status.cert_sha256}`;
    details.append(keyRow, fp);

    body.replaceChildren(intro, qrFrame, details);
  }

  function renderTranscriptionTab(state) {
    const prevActive = document.activeElement;
    const prevFocusModelId = prevActive?.dataset?.modelId ?? null;
    const prevFocusAction = prevActive?.dataset?.action ?? null;

    const catalog = state.modelCatalog;
    const models = catalog?.models ?? [];
    const activeDownloadId = catalog?.active_download_model_id ?? null;
    const transcribingActive = isAnyTranscriptionActive(state);
    modelCardRefs = new Map();
    lastRenderedCatalogSig = catalogStructureSignature(catalog);
    lastRenderedTranscribing = transcribingActive;

    // Active engine (faster-whisper) profile selector — keeps verify_audio.py contract valid.
    const legacyRow = document.createElement("div");
    legacyRow.className = "setting-row";
    const legacyLbl = document.createElement("label");
    legacyLbl.className = "setting-label";
    legacyLbl.htmlFor = "whisper-profile-select";
    legacyLbl.textContent = "Active transcription profile (faster-whisper)";
    const legacySelect = document.createElement("select");
    legacySelect.id = "whisper-profile-select";
    legacySelect.className = "input";
    for (const profile of WHISPER_PROFILES) {
      const opt = document.createElement("option");
      opt.value = profile.value;
      opt.textContent = profile.label;
      if ((state.whisperModel ?? "base") === profile.value) {
        opt.selected = true;
      }
      legacySelect.appendChild(opt);
    }
    legacySelect.addEventListener("change", () => {
      store.setState({ whisperModel: legacySelect.value });
      playClick();
    });
    const legacyHint = document.createElement("p");
    legacyHint.className = "setting-hint";
    legacyHint.textContent =
      "Used when you click Transcribe today (backend/verify_audio.py). The catalog below manages GGML downloads for the upcoming native engine.";
    legacyRow.append(legacyLbl, legacySelect, legacyHint);

    const introRow = document.createElement("div");
    introRow.className = "setting-row";
    const heading = document.createElement("span");
    heading.className = "setting-label";
    heading.textContent = "Local transcription models (upcoming native engine)";
    const introHint = document.createElement("p");
    introHint.className = "setting-hint";
    introHint.textContent =
      "Models run offline on this computer and are never downloaded automatically. Accuracy bars show English LibriSpeech test-clean scores (100% − WER).";
    introRow.append(heading, introHint);

    if (catalog?.selection?.migration_note) {
      const note = document.createElement("p");
      note.className = catalog.selection.needs_reselect ? "feedback-warn" : "setting-hint";
      note.textContent = catalog.selection.migration_note;
      introRow.appendChild(note);
    }

    const feedback = document.createElement("p");
    feedback.className =
      modelTone === "ok" ? "feedback-ok" : modelTone === "err" ? "feedback-err" : "setting-hint";
    feedback.setAttribute("role", "status");
    feedback.setAttribute("aria-live", "polite");
    feedback.textContent = modelMsg;

    const listEl = document.createElement("div");
    listEl.className = "model-catalog-list";

    if (!models.length) {
      if (state.modelCatalogError) {
        const errWrap = document.createElement("div");
        errWrap.className = "setting-row";
        const errText = document.createElement("p");
        errText.className = "feedback-err";
        errText.textContent = state.modelCatalogError;
        const retryBtn = document.createElement("button");
        retryBtn.type = "button";
        retryBtn.className = "btn";
        retryBtn.dataset.action = "retry-catalog";
        retryBtn.textContent = "Retry";
        retryBtn.addEventListener("click", () => refreshModels(true));
        errWrap.append(errText, retryBtn);
        listEl.appendChild(errWrap);
      } else if (state.modelCatalogLoading) {
        const loading = document.createElement("p");
        loading.className = "setting-hint";
        loading.textContent = "Loading local model catalog…";
        listEl.appendChild(loading);
      } else {
        const emptyWrap = document.createElement("div");
        emptyWrap.className = "setting-row";
        const empty = document.createElement("p");
        empty.className = "setting-hint";
        empty.textContent = "Local model catalog is not available yet.";
        const retryBtn = document.createElement("button");
        retryBtn.type = "button";
        retryBtn.className = "btn";
        retryBtn.dataset.action = "retry-catalog";
        retryBtn.textContent = "Load catalog";
        retryBtn.addEventListener("click", () => refreshModels(true));
        emptyWrap.append(empty, retryBtn);
        listEl.appendChild(emptyWrap);
      }
    }

    for (const entry of models) {
      const spec = entry.spec;
      const action = cardActionState(entry, activeDownloadId, {
        isTranscribing: transcribingActive,
      });
      const acc = accuracyBarMeta(spec);

      const card = document.createElement("article");
      card.className = entry.is_selected ? "model-card is-selected" : "model-card";
      card.dataset.modelId = spec.id;

      const top = document.createElement("div");
      top.className = "model-card-header";
      const titleGroup = document.createElement("div");
      titleGroup.className = "model-card-titles";
      const name = document.createElement("h3");
      name.className = "model-card-name";
      name.textContent = spec.display_name;
      const family = document.createElement("span");
      family.className = "model-card-family";
      family.textContent = spec.family_label;
      titleGroup.append(name, family);

      const badges = document.createElement("div");
      badges.className = "model-card-badges";
      const addBadge = (text, cls = "model-badge") => {
        const b = document.createElement("span");
        b.className = cls;
        b.textContent = text;
        badges.appendChild(b);
      };
      if (entry.is_selected) addBadge("Active", "model-badge is-active");
      if (spec.is_default) addBadge("Default (native engine)");
      if (entry.is_recommended) addBadge("Recommended for this laptop");
      if (!spec.is_default && spec.highlight_tag) addBadge(spec.highlight_tag);
      addBadge(action.statusLabel, entry.state === "failed" ? "model-badge is-err" : "model-badge");
      top.append(titleGroup, badges);

      const meta = document.createElement("p");
      meta.className = "model-card-meta tabular";
      meta.textContent = `${formatModelBytes(spec.total_bytes)} download · ${spec.working_memory_label} memory · ${spec.license}`;

      const recReason = entry.recommendation_reason ? document.createElement("p") : null;
      if (recReason) {
        recReason.className = "model-card-note";
        recReason.textContent = `Recommendation: ${entry.recommendation_reason}.`;
      }

      const accWrap = document.createElement("div");
      accWrap.className = "model-accuracy";
      const accHeader = document.createElement("div");
      accHeader.className = "model-accuracy-header tabular";
      const accLbl = document.createElement("span");
      accLbl.textContent = "Word accuracy on LibriSpeech clean (100% − WER)";
      const accVal = document.createElement("span");
      accVal.textContent = `${acc.acc.toFixed(2)}% (WER ${acc.wer.toFixed(2)}%)`;
      accHeader.append(accLbl, accVal);

      const meter = document.createElement("div");
      meter.className = "model-bar-track";
      meter.setAttribute("role", "meter");
      meter.setAttribute("aria-label", `${spec.display_name} word accuracy on LibriSpeech clean`);
      meter.setAttribute("aria-valuemin", "0");
      meter.setAttribute("aria-valuemax", "100");
      meter.setAttribute("aria-valuenow", acc.acc.toFixed(2));
      meter.setAttribute("aria-valuetext", acc.label);
      const fill = document.createElement("div");
      fill.className = "model-bar-fill";
      fill.style.width = `${acc.widthPercent}%`;
      meter.appendChild(fill);

      const accNote = document.createElement("p");
      accNote.className = "model-card-note";
      accNote.textContent = acc.caveat
        ? `${acc.caption}. ${acc.caveat}`
        : `${acc.caption}.`;
      accWrap.append(accHeader, meter, accNote);

      const attrNote = document.createElement("p");
      attrNote.className = "model-card-note";
      attrNote.textContent = spec.attribution;

      card.append(top, meta);
      if (recReason) card.appendChild(recReason);
      card.append(accWrap, attrNote);

      let progRefs = null;
      if (action.showProgress) {
        const progWrap = document.createElement("div");
        progWrap.className = "model-progress";
        const track = document.createElement("div");
        track.className = "model-bar-track";
        track.setAttribute("role", "progressbar");
        track.setAttribute("aria-label", `${spec.display_name} download progress`);
        track.setAttribute("aria-valuemin", "0");
        track.setAttribute("aria-valuemax", "100");
        track.setAttribute("aria-valuenow", String(entry.percent ?? 0));
        const pFill = document.createElement("div");
        pFill.className = "model-bar-fill is-progress";
        pFill.style.width = `${Math.max(0, Math.min(100, entry.percent ?? 0))}%`;
        track.appendChild(pFill);
        const progText = document.createElement("p");
        progText.className = "model-card-note tabular";
        progText.textContent = formatProgressSummary(entry);
        progWrap.append(track, progText);
        card.appendChild(progWrap);
        progRefs = { track, fill: pFill, text: progText };
      }
      modelCardRefs.set(spec.id, { card, ...(progRefs ?? {}) });

      if (entry.error_message) {
        const errP = document.createElement("p");
        errP.className = "feedback-err";
        errP.style.margin = "0";
        errP.textContent = entry.error_message;
        card.appendChild(errP);
      }

      const actionsRow = document.createElement("div");
      actionsRow.className = "btn-row";
      if (action.isActiveState) {
        const activeLabel = document.createElement("span");
        activeLabel.className = "model-card-note";
        activeLabel.textContent = "Selected for upcoming native engine";
        actionsRow.appendChild(activeLabel);
      }
      if (action.primaryLabel) {
        const primaryBtn = document.createElement("button");
        primaryBtn.type = "button";
        primaryBtn.className =
          action.primaryAction === "download" || action.primaryAction === "select"
            ? "btn primary"
            : "btn";
        primaryBtn.dataset.modelId = spec.id;
        primaryBtn.dataset.action = action.primaryAction ?? "primary";
        primaryBtn.textContent = action.primaryLabel;
        primaryBtn.disabled = action.primaryDisabled;
        if (action.disabledReason) primaryBtn.title = action.disabledReason;
        primaryBtn.addEventListener("click", async () => {
          modelMsg = "";
          try {
            if (action.primaryAction === "download") {
              modelMsg = `Starting download for ${spec.display_name}…`;
              modelTone = "";
              playClick();
              const updated = await ipc.downloadTranscriptionModel(spec.id);
              store.setState({ modelCatalog: updated });
              modelMsg = `${spec.display_name} downloaded and verified.`;
              modelTone = "ok";
              playLockIn();
              render();
            } else if (action.primaryAction === "cancel") {
              await ipc.cancelTranscriptionModelDownload(spec.id);
              modelMsg = `Cancelled ${spec.display_name} download.`;
              modelTone = "";
              await refreshModels(true);
            } else if (action.primaryAction === "select") {
              await ipc.selectTranscriptionModel(spec.id);
              modelMsg = `${spec.display_name} is selected for the upcoming native engine.`;
              modelTone = "ok";
              playClick();
              await refreshModels(true);
            }
          } catch (err) {
            modelMsg = String(err);
            modelTone = "err";
            playErrorDetent();
            await refreshModels(true);
          }
        });
        actionsRow.appendChild(primaryBtn);
      }

      if (action.showVerify) {
        const verifyBtn = document.createElement("button");
        verifyBtn.type = "button";
        verifyBtn.className = "btn";
        verifyBtn.dataset.modelId = spec.id;
        verifyBtn.dataset.action = "verify";
        verifyBtn.textContent = "Verify integrity";
        verifyBtn.addEventListener("click", async () => {
          modelMsg = `Verifying ${spec.display_name} checksum…`;
          modelTone = "";
          feedback.textContent = modelMsg;
          try {
            const ok = await ipc.verifyTranscriptionModel(spec.id);
            if (ok) {
              modelMsg = `${spec.display_name} passed SHA-256 integrity verification.`;
              modelTone = "ok";
            } else {
              modelMsg = `${spec.display_name} failed integrity verification. Re-download to repair.`;
              modelTone = "err";
            }
          } catch (err) {
            modelMsg = String(err);
            modelTone = "err";
            playErrorDetent();
          }
          render();
        });
        actionsRow.appendChild(verifyBtn);
      }

      if (action.showDelete) {
        const delBtn = document.createElement("button");
        delBtn.type = "button";
        delBtn.className = "btn";
        delBtn.dataset.modelId = spec.id;
        delBtn.dataset.action = "delete";
        delBtn.disabled = Boolean(action.deleteDisabled);
        if (action.deleteDisabledReason) delBtn.title = action.deleteDisabledReason;
        delBtn.textContent = deleteArmedId === spec.id ? "Confirm Delete?" : "Delete";
        delBtn.addEventListener("click", async () => {
          if (delBtn.disabled) return;
          if (deleteArmedId !== spec.id) {
            deleteArmedId = spec.id;
            modelMsg = `Click Confirm Delete? again to remove ${spec.display_name}.`;
            modelTone = "";
            render();
            return;
          }
          deleteArmedId = null;
          try {
            const updated = await ipc.deleteTranscriptionModel(spec.id);
            store.setState({ modelCatalog: updated });
            modelMsg = `Deleted ${spec.display_name}.`;
            modelTone = "ok";
            render();
          } catch (err) {
            modelMsg = String(err);
            modelTone = "err";
            playErrorDetent();
            render();
          }
        });
        actionsRow.appendChild(delBtn);
        if (action.deleteDisabledReason) {
          const delHint = document.createElement("span");
          delHint.className = "model-card-note";
          delHint.textContent = action.deleteDisabledReason;
          actionsRow.appendChild(delHint);
        }
      }

      if (action.disabledReason) {
        const hint = document.createElement("span");
        hint.className = "model-card-note";
        hint.textContent = action.disabledReason;
        actionsRow.appendChild(hint);
      }

      card.appendChild(actionsRow);
      listEl.appendChild(card);
    }

    const engineNote = catalog?.engine_status?.note
      ? (() => {
          const d = document.createElement("details");
          d.className = "details-block";
          const s = document.createElement("summary");
          s.textContent = "Engine runtime & update strategy";
          const p = document.createElement("p");
          p.className = "setting-hint";
          p.textContent = `${catalog.engine_status.note} ${catalog.engine_status.update_strategy}`;
          d.append(s, p);
          return d;
        })()
      : null;

    const fRow = document.createElement("div");
    fRow.className = "setting-row";
    const fLbl = document.createElement("span");
    fLbl.className = "setting-label";
    fLbl.textContent = "Where recordings are saved";
    const fPath = document.createElement("code");
    fPath.className = "mono";
    fPath.textContent = state.status?.storage_root ?? "~/Lifelog";
    const fBtns = document.createElement("div");
    fBtns.className = "btn-row";
    const changeBtn = document.createElement("button");
    changeBtn.type = "button";
    changeBtn.className = "btn";
    changeBtn.textContent = "Choose Folder…";
    changeBtn.addEventListener("click", async () => {
      try {
        const picked = await ipc.chooseStorageRoot();
        if (picked) {
          await onRefreshAll();
          render();
        }
      } catch (err) {
        store.setState({ globalError: `Could not change folder: ${err}` });
      }
    });
    const openBtn = document.createElement("button");
    openBtn.type = "button";
    openBtn.className = "btn";
    openBtn.textContent = "Show in Folder";
    openBtn.addEventListener("click", () => {
      ipc.revealFolder(null).catch((err) => {
        store.setState({ globalError: `Could not open folder: ${err}` });
      });
    });
    fBtns.append(changeBtn, openBtn);
    fRow.append(fLbl, fPath, fBtns);

    const children = [legacyRow, introRow, feedback, listEl];
    if (engineNote) children.push(engineNote);
    children.push(fRow);
    body.replaceChildren(...children);

    if (prevFocusModelId && prevFocusAction) {
      const target = body.querySelector?.(
        `[data-model-id="${prevFocusModelId}"][data-action="${prevFocusAction}"]`
      );
      target?.focus?.();
    }
  }

  function createStatusBadge(label, tone = "") {
    const pill = document.createElement("span");
    pill.className = tone ? `status-pill is-${tone}` : "status-pill";
    pill.textContent = label;
    return pill;
  }

  function renderAiTab(state) {
    const cfg = state.llmConfig ?? {
      base_url: "http://127.0.0.1:11434/v1",
      model: "",
      has_api_key: false,
      auto_extract: false,
    };
    const savedOrigin = extractOrigin(cfg.base_url);

    const card = document.createElement("section");
    card.className = "settings-card";
    card.setAttribute("aria-label", "Summarization (Local LLM)");

    const cardHeader = document.createElement("div");
    cardHeader.className = "settings-card-header";
    const cardTitle = document.createElement("h3");
    cardTitle.className = "settings-card-title";
    cardTitle.textContent = "Summarization (Local LLM)";
    const llmBadgeText =
      llmStatusState === "checking"
        ? "Checking…"
        : llmStatusState === "ok"
          ? "Connected"
          : llmStatusState === "err"
            ? "Unreachable"
            : "Not tested";
    const llmBadgeTone =
      llmStatusState === "ok"
        ? "ok"
        : llmStatusState === "err"
          ? "live"
          : llmStatusState === "checking"
            ? "amber"
            : "";
    const statusBadge = createStatusBadge(llmBadgeText, llmBadgeTone);
    cardHeader.append(cardTitle, statusBadge);

    const presetRow = document.createElement("div");
    presetRow.className = "setting-row";
    const pLbl = document.createElement("span");
    pLbl.className = "setting-label";
    pLbl.textContent = "Provider";
    const pSeg = document.createElement("div");
    pSeg.className = "segmented";

    const urlInput = document.createElement("input");
    urlInput.id = "settings-ai-url";
    urlInput.type = "url";
    urlInput.className = "input mono";
    urlInput.value = cfg.base_url;
    urlInput.placeholder = "http://127.0.0.1:8000/v1";

    const modelInput = document.createElement("input");
    modelInput.id = "settings-ai-model";
    modelInput.type = "text";
    modelInput.className = "input";
    modelInput.setAttribute("list", "settings-model-list");
    modelInput.value = cfg.model;
    modelInput.placeholder = "e.g. qwen2.5:7b";
    const datalist = document.createElement("datalist");
    datalist.id = "settings-model-list";
    for (const m of discoveredModels) {
      const opt = document.createElement("option");
      opt.value = m;
      datalist.appendChild(opt);
    }

    const keyInput = document.createElement("input");
    keyInput.id = "settings-ai-key";
    keyInput.type = "password";
    keyInput.className = "input";
    const updateKeyHint = () => {
      const same = savedOrigin && extractOrigin(urlInput.value) === savedOrigin;
      keyInput.placeholder =
        cfg.has_api_key && !clearKeyPending && same
          ? "Saved for this address"
          : "Optional";
      clearBtn.hidden = !(cfg.has_api_key && !clearKeyPending && same);
    };

    const clearBtn = document.createElement("button");
    clearBtn.type = "button";
    clearBtn.className = "btn";
    clearBtn.textContent = "Clear Key";
    clearBtn.addEventListener("click", () => {
      clearKeyPending = true;
      keyInput.value = "";
      updateKeyHint();
    });

    const adv = document.createElement("details");
    adv.className = "details-block";

    const activePreset = detectPresetId(cfg.base_url);
    adv.open = activePreset === "custom";
    for (const p of AI_PRESETS) {
      const b = document.createElement("button");
      b.type = "button";
      b.className = p.id === activePreset ? "seg-btn active" : "seg-btn";
      b.textContent = p.label;
      b.addEventListener("click", () => {
        for (const el of pSeg.querySelectorAll(".seg-btn")) el.classList.remove("active");
        b.classList.add("active");
        if (p.baseUrl) {
          urlInput.value = p.baseUrl;
          adv.open = false;
        } else {
          adv.open = true;
        }
        updateKeyHint();
      });
      pSeg.appendChild(b);
    }
    presetRow.append(pLbl, pSeg);

    const mRow = document.createElement("div");
    mRow.className = "setting-row";
    const mLbl = document.createElement("label");
    mLbl.className = "setting-label";
    mLbl.setAttribute("for", "settings-ai-model");
    mLbl.textContent = "Model name";
    mRow.append(mLbl, modelInput, datalist);

    const autoRow = document.createElement("label");
    autoRow.className = "setting-inline";
    const autoCopy = document.createElement("span");
    autoCopy.className = "setting-label";
    autoCopy.textContent = "Summarize automatically after transcribing";
    const autoSwitch = document.createElement("input");
    autoSwitch.type = "checkbox";
    autoSwitch.className = "switch-input";
    autoSwitch.checked = Boolean(cfg.auto_extract);
    autoRow.append(autoCopy, autoSwitch);

    const advSum = document.createElement("summary");
    advSum.textContent = "Advanced (Address & API key)";
    const uLbl = document.createElement("label");
    uLbl.className = "setting-label";
    uLbl.setAttribute("for", "settings-ai-url");
    uLbl.textContent = "Address";
    const kLbl = document.createElement("label");
    kLbl.className = "setting-label";
    kLbl.setAttribute("for", "settings-ai-key");
    kLbl.style.marginTop = "8px";
    kLbl.textContent = "API key (optional)";
    const kRow = document.createElement("div");
    kRow.className = "btn-row";
    kRow.append(keyInput, clearBtn);
    keyInput.style.flex = "1";
    urlInput.addEventListener("input", () => {
      clearKeyPending = false;
      updateKeyHint();
    });
    adv.append(advSum, uLbl, urlInput, kLbl, kRow);
    updateKeyHint();

    const feedback = document.createElement("p");
    feedback.className = probeTone === "ok" ? "feedback-ok" : probeTone === "err" ? "feedback-err" : "setting-hint";
    feedback.setAttribute("role", "status");
    feedback.setAttribute("aria-live", "polite");
    feedback.textContent = probeMsg;

    const btnRow = document.createElement("div");
    btnRow.className = "btn-row";
    const testBtn = document.createElement("button");
    testBtn.type = "button";
    testBtn.className = "btn";
    testBtn.textContent = "Test Connection";
    testBtn.addEventListener("click", async () => {
      if (testBtn.disabled) return;
      testBtn.disabled = true;
      llmStatusState = "checking";
      statusBadge.className = "status-pill is-amber";
      statusBadge.textContent = "Checking…";
      probeMsg = "Checking connection…";
      probeTone = "";
      feedback.textContent = probeMsg;
      try {
        const res = await ipc.probeLlm({
          baseUrl: urlInput.value,
          model: modelInput.value,
          apiKey: keyInput.value || null,
        });
        discoveredModels = res.models || [];
        probeMsg = formatProbeStatus(res);
        probeTone = res.reachable ? "ok" : "err";
        llmStatusState = res.reachable ? "ok" : "err";
        if (!modelInput.value && discoveredModels.length) {
          modelInput.value = discoveredModels[0];
        }
        if (res.reachable) playLockIn();
        else playErrorDetent();
      } catch (err) {
        discoveredModels = [];
        probeMsg = String(err);
        probeTone = "err";
        llmStatusState = "err";
        playErrorDetent();
      } finally {
        testBtn.disabled = false;
        statusBadge.className = llmStatusState === "ok" ? "status-pill is-ok" : "status-pill is-live";
        statusBadge.textContent = llmStatusState === "ok" ? "Connected" : "Unreachable";
        feedback.className = probeTone === "ok" ? "feedback-ok" : "feedback-err";
        feedback.textContent = probeMsg;
      }
    });

    const saveBtn = document.createElement("button");
    saveBtn.type = "button";
    saveBtn.className = "btn primary";
    saveBtn.textContent = "Save";
    saveBtn.addEventListener("click", async () => {
      if (saveBtn.disabled) return;
      saveBtn.disabled = true;
      try {
        const saved = await ipc.saveLlmConfig({
          baseUrl: urlInput.value,
          model: modelInput.value,
          apiKey: keyInput.value || null,
          clearApiKey: clearKeyPending,
          autoExtract: autoSwitch.checked,
          timeoutSecs: null,
        });
        clearKeyPending = false;
        store.setState({ llmConfig: saved });
        probeMsg = "Saved.";
        probeTone = "ok";
        playClick();
        render();
      } catch (err) {
        probeMsg = String(err);
        probeTone = "err";
        feedback.className = "feedback-err";
        feedback.textContent = probeMsg;
        playErrorDetent();
      } finally {
        saveBtn.disabled = false;
      }
    });
    btnRow.append(testBtn, saveBtn);

    card.append(cardHeader, presetRow, mRow, autoRow, adv, btnRow, feedback);

    // Single-line pointer to the dedicated Memory (Hindsight) tab
    const memRow = document.createElement("div");
    memRow.className = "setting-inline";
    memRow.style.borderTop = "1px solid var(--line)";
    memRow.style.paddingTop = "16px";
    const memEnabled = Boolean(state.hindsightConfig?.enabled);
    const memSummary = document.createElement("span");
    memSummary.className = "setting-hint";
    memSummary.textContent = memEnabled
      ? `Long-Term Memory (Hindsight) · Enabled (${state.hindsightConfig?.base_url ?? "http://127.0.0.1:8888"})`
      : "Long-Term Memory (Hindsight) · Off";
    const openMemBtn = document.createElement("button");
    openMemBtn.type = "button";
    openMemBtn.className = "btn";
    openMemBtn.textContent = "Configure Memory…";
    openMemBtn.addEventListener("click", () => {
      activeTab = "memory";
      render();
      tabBtns.get("memory")?.focus();
    });
    memRow.append(memSummary, openMemBtn);

    body.replaceChildren(card, memRow);
  }

  function renderMemoryTab(state) {
    const cfg = state.hindsightConfig ?? {
      enabled: false,
      base_url: "http://127.0.0.1:8888",
      bank_id: "lifelog",
      has_api_key: false,
      auto_retain: false,
      include_transcript: true,
      include_summary: true,
      timeout_secs: 30,
    };
    const savedOrigin = extractOrigin(cfg.base_url);

    const card = document.createElement("section");
    card.className = "settings-card";
    card.setAttribute("aria-label", "Long-Term Memory (Hindsight)");

    const cardHeader = document.createElement("div");
    cardHeader.className = "settings-card-header";
    const cardTitle = document.createElement("h3");
    cardTitle.className = "settings-card-title";
    cardTitle.textContent = "Long-Term Memory (Hindsight)";
    const memBadgeText =
      memStatusState === "checking"
        ? "Checking…"
        : memStatusState === "ok"
          ? "Connected"
          : memStatusState === "err"
            ? "Unreachable"
            : cfg.enabled
              ? "Enabled"
              : "Off";
    const memBadgeTone =
      memStatusState === "ok"
        ? "ok"
        : memStatusState === "err"
          ? "live"
          : memStatusState === "checking"
            ? "amber"
            : cfg.enabled
              ? "ok"
              : "";
    const statusBadge = createStatusBadge(memBadgeText, memBadgeTone);
    cardHeader.append(cardTitle, statusBadge);

    const makeSwitch = (labelText, checked, id) => {
      const row = document.createElement("label");
      row.className = "setting-inline";
      row.setAttribute("for", id);
      const copy = document.createElement("span");
      copy.className = "setting-label";
      copy.textContent = labelText;
      const input = document.createElement("input");
      input.id = id;
      input.type = "checkbox";
      input.className = "switch-input";
      input.checked = Boolean(checked);
      row.append(copy, input);
      return { row, input };
    };

    const enabledCtrl = makeSwitch("Enable long-term memory sync", cfg.enabled, "settings-mem-enabled");
    const autoCtrl = makeSwitch(
      "Automatically index new recordings",
      cfg.auto_retain,
      "settings-mem-auto"
    );
    const txCtrl = makeSwitch("Include transcript", cfg.include_transcript, "settings-mem-transcript");
    const sumCtrl = makeSwitch("Include notes (summary)", cfg.include_summary, "settings-mem-summary");

    const urlRow = document.createElement("div");
    urlRow.className = "setting-row";
    const uLbl = document.createElement("label");
    uLbl.className = "setting-label";
    uLbl.setAttribute("for", "settings-mem-url");
    uLbl.textContent = "Server address";
    const urlInput = document.createElement("input");
    urlInput.id = "settings-mem-url";
    urlInput.type = "url";
    urlInput.className = "input mono";
    urlInput.value = cfg.base_url;
    urlInput.placeholder = "http://127.0.0.1:8888";
    const uHint = document.createElement("p");
    uHint.className = "setting-hint";
    uHint.textContent = "Use http:// on localhost or Tailscale, or https:// for remote servers.";
    urlRow.append(uLbl, urlInput, uHint);

    const bankRow = document.createElement("div");
    bankRow.className = "setting-row";
    const bLbl = document.createElement("label");
    bLbl.className = "setting-label";
    bLbl.setAttribute("for", "settings-mem-bank");
    bLbl.textContent = "Memory bank";
    const bankInput = document.createElement("input");
    bankInput.id = "settings-mem-bank";
    bankInput.type = "text";
    bankInput.className = "input";
    bankInput.value = cfg.bank_id;
    bankInput.placeholder = "lifelog";
    bankRow.append(bLbl, bankInput);

    const keyDetails = document.createElement("details");
    keyDetails.className = "details-block";
    keyDetails.open = Boolean(cfg.has_api_key && !clearMemKeyPending);
    const keySum = document.createElement("summary");
    keySum.textContent = "Advanced (API key)";
    const kLbl = document.createElement("label");
    kLbl.className = "setting-label";
    kLbl.setAttribute("for", "settings-mem-key");
    kLbl.textContent = "API key (optional)";
    const keyInput = document.createElement("input");
    keyInput.id = "settings-mem-key";
    keyInput.type = "password";
    keyInput.className = "input";
    keyInput.style.flex = "1";
    const clearBtn = document.createElement("button");
    clearBtn.type = "button";
    clearBtn.className = "btn";
    clearBtn.textContent = "Clear Key";
    const updateKeyHint = () => {
      const same = savedOrigin && extractOrigin(urlInput.value) === savedOrigin;
      keyInput.placeholder =
        cfg.has_api_key && !clearMemKeyPending && same ? "Saved for this address" : "Optional";
      clearBtn.hidden = !(cfg.has_api_key && !clearMemKeyPending && same);
    };
    clearBtn.addEventListener("click", () => {
      clearMemKeyPending = true;
      keyInput.value = "";
      updateKeyHint();
    });
    urlInput.addEventListener("input", () => {
      clearMemKeyPending = false;
      updateKeyHint();
    });
    const kInline = document.createElement("div");
    kInline.className = "btn-row";
    kInline.append(keyInput, clearBtn);
    keyDetails.append(keySum, kLbl, kInline);
    updateKeyHint();

    const feedback = document.createElement("p");
    feedback.className =
      memProbeTone === "ok" ? "feedback-ok" : memProbeTone === "err" ? "feedback-err" : "setting-hint";
    feedback.setAttribute("role", "status");
    feedback.setAttribute("aria-live", "polite");
    feedback.textContent = memProbeMsg;

    const btnRow = document.createElement("div");
    btnRow.className = "btn-row";
    const testBtn = document.createElement("button");
    testBtn.type = "button";
    testBtn.className = "btn";
    testBtn.textContent = "Test Connection";
    testBtn.addEventListener("click", async () => {
      if (testBtn.disabled) return;
      testBtn.disabled = true;
      memStatusState = "checking";
      statusBadge.className = "status-pill is-amber";
      statusBadge.textContent = "Checking…";
      memProbeMsg = "Checking connection…";
      memProbeTone = "";
      feedback.textContent = memProbeMsg;
      try {
        const res = await ipc.probeHindsight({
          baseUrl: urlInput.value,
          bankId: bankInput.value,
          apiKey: keyInput.value || null,
        });
        memProbeMsg = `Connected (${res.latency_ms} ms) — bank "${res.bank_id}" ready.`;
        memProbeTone = "ok";
        memStatusState = "ok";
        playLockIn();
      } catch (err) {
        memProbeMsg = String(err);
        memProbeTone = "err";
        memStatusState = "err";
        playErrorDetent();
      } finally {
        testBtn.disabled = false;
        statusBadge.className = memStatusState === "ok" ? "status-pill is-ok" : "status-pill is-live";
        statusBadge.textContent = memStatusState === "ok" ? "Connected" : "Unreachable";
        feedback.className = memProbeTone === "ok" ? "feedback-ok" : "feedback-err";
        feedback.textContent = memProbeMsg;
      }
    });

    const saveBtn = document.createElement("button");
    saveBtn.type = "button";
    saveBtn.className = "btn primary";
    saveBtn.textContent = "Save";
    saveBtn.addEventListener("click", async () => {
      if (saveBtn.disabled) return;
      saveBtn.disabled = true;
      try {
        const saved = await ipc.saveHindsightConfig({
          enabled: enabledCtrl.input.checked,
          baseUrl: urlInput.value,
          bankId: bankInput.value,
          apiKey: keyInput.value || null,
          clearApiKey: clearMemKeyPending,
          autoRetain: autoCtrl.input.checked,
          includeTranscript: txCtrl.input.checked,
          includeSummary: sumCtrl.input.checked,
          timeoutSecs: null,
        });
        clearMemKeyPending = false;
        const prevCfg = store.getState().hindsightConfig;
        const resetMem =
          !saved?.enabled ||
          (prevCfg && (prevCfg.base_url !== saved.base_url || prevCfg.bank_id !== saved.bank_id));
        store.setState(
          resetMem
            ? { hindsightConfig: saved, memoryResults: null, memorySelectedSessionId: null, memoryError: "", memoryLoading: false, pendingSeek: null }
            : { hindsightConfig: saved }
        );
        memProbeMsg = "Saved.";
        memProbeTone = "ok";
        playClick();
        render();
      } catch (err) {
        memProbeMsg = String(err);
        memProbeTone = "err";
        feedback.className = "feedback-err";
        feedback.textContent = memProbeMsg;
        playErrorDetent();
      } finally {
        saveBtn.disabled = false;
      }
    });
    btnRow.append(testBtn, saveBtn);

    card.append(
      cardHeader,
      enabledCtrl.row,
      urlRow,
      bankRow,
      txCtrl.row,
      sumCtrl.row,
      autoCtrl.row,
      keyDetails,
      btnRow,
      feedback
    );

    body.replaceChildren(card);
  }

  function renderUpdatesTab(state) {
    const chRow = document.createElement("div");
    chRow.className = "setting-inline";
    const chLbl = document.createElement("span");
    chLbl.className = "setting-label";
    chLbl.textContent = "Update channel";
    const chSeg = document.createElement("div");
    chSeg.className = "segmented";
    for (const ch of ["stable", "beta"]) {
      const b = document.createElement("button");
      b.type = "button";
      b.className = state.updateChannel === ch ? "seg-btn active" : "seg-btn";
      b.textContent = ch === "stable" ? "Stable" : "Beta";
      b.disabled = checkingUpdates || installingUpdate;
      b.addEventListener("click", () => {
        if (checkingUpdates || installingUpdate) return;
        updateCheckSeq += 1;
        pendingUpdate = null;
        updateFailedFallbackUrl = null;
        updateMsg = "";
        store.setState({ updateChannel: ch });
        render();
      });
      chSeg.appendChild(b);
    }
    chRow.append(chLbl, chSeg);

    const updRow = document.createElement("div");
    updRow.className = "btn-row";
    const checkBtn = document.createElement("button");
    checkBtn.type = "button";
    checkBtn.className = "btn";
    checkBtn.textContent = checkingUpdates ? "Checking…" : "Check for Updates";
    checkBtn.disabled = checkingUpdates || installingUpdate;
    checkBtn.addEventListener("click", async () => {
      if (checkingUpdates || installingUpdate) return;
      const seq = ++updateCheckSeq;
      checkingUpdates = true;
      updateFailedFallbackUrl = null;
      updateMsg = "Checking…";
      updateTone = "";
      render();
      try {
        const res = await checkLatestDesktopRelease({
          currentVersion: state.status?.version ?? "0.0.0",
          platform: detectDesktopPlatform(navigator.userAgent),
          channel: state.updateChannel,
        });
        if (seq !== updateCheckSeq) return;
        updateMsg = res.message;
        updateTone = res.status === "error" ? "err" : "ok";
        if (res.status === "update-available" && res.downloadUrl && !res.expectedSha256) {
          pendingUpdate = null;
          updateTone = "err";
          updateMsg = `Automatic update blocked for ${res.latestVersion}: missing required SHA-256 checksum.`;
          updateFailedFallbackUrl = res.releaseUrl ?? null;
        } else {
          pendingUpdate =
            res.status === "update-available" && res.downloadUrl
              ? {
                  downloadUrl: res.downloadUrl,
                  assetName: res.assetName,
                  expectedSha256: res.expectedSha256,
                  releaseUrl: res.releaseUrl ?? null,
                  latestVersion: res.latestVersion,
                }
              : null;
          if (res.status === "update-available" && !res.downloadUrl && res.releaseUrl) {
            updateTone = "err";
            updateMsg = `No installer found for this OS in ${res.latestVersion}.`;
            updateFailedFallbackUrl = res.releaseUrl;
          }
        }
      } finally {
        if (seq === updateCheckSeq) {
          checkingUpdates = false;
          render();
        }
      }
    });
    updRow.appendChild(checkBtn);
    if (pendingUpdate) {
      const installBtn = document.createElement("button");
      installBtn.type = "button";
      installBtn.className = "btn primary";
      installBtn.textContent = installingUpdate ? "Installing…" : "Update & Restart";
      installBtn.disabled = checkingUpdates || installingUpdate;
      installBtn.addEventListener("click", async () => {
        if (installingUpdate || !pendingUpdate) return;
        const target = pendingUpdate;
        installingUpdate = true;
        updateFailedFallbackUrl = null;
        updateTone = "";
        updateMsg = "Downloading and installing update… The app will restart automatically.";
        render();
        try {
          const res = await ipc.installDesktopUpdate({
            downloadUrl: target.downloadUrl,
            assetName: target.assetName,
            channel: state.updateChannel,
            expectedSha256: target.expectedSha256,
          });
          updateTone = "ok";
          updateMsg = res?.message || "Restarting to finish update…";
          setTimeout(() => {
            if (!installingUpdate) return;
            installingUpdate = false;
            updateTone = "err";
            updateMsg = "The app did not restart automatically. Try again or open the release page.";
            updateFailedFallbackUrl = target.releaseUrl ?? null;
            render();
          }, 5000);
        } catch (err) {
          installingUpdate = false;
          updateTone = "err";
          updateMsg = `Automatic update failed: ${err}`;
          updateFailedFallbackUrl = target.releaseUrl ?? null;
          playErrorDetent();
        }
        render();
      });
      updRow.appendChild(installBtn);
    }
    if (updateFailedFallbackUrl && !installingUpdate) {
      const fallbackBtn = document.createElement("button");
      fallbackBtn.type = "button";
      fallbackBtn.className = "btn";
      fallbackBtn.textContent = "Open release page";
      fallbackBtn.addEventListener("click", () => {
        ipc.openExternalUrl(updateFailedFallbackUrl).catch((err) => {
          store.setState({ globalError: `Could not open update link: ${err}` });
        });
      });
      updRow.appendChild(fallbackBtn);
    }
    const updStatus = document.createElement("p");
    updStatus.className = updateTone === "err" ? "feedback-err" : "setting-hint";
    updStatus.setAttribute("role", "status");
    updStatus.setAttribute("aria-live", "polite");
    updStatus.textContent = updateMsg || `Version ${state.status?.version ?? "—"}`;

    const toolsCard = document.createElement("section");
    toolsCard.className = "settings-card";
    toolsCard.setAttribute("aria-label", "Local Tools & Updates");
    const toolsHeader = document.createElement("div");
    toolsHeader.className = "settings-card-header";
    const toolsTitle = document.createElement("h3");
    toolsTitle.className = "settings-card-title";
    toolsTitle.textContent = "Local Tools & Updates";
    const checkToolsBtn = document.createElement("button");
    checkToolsBtn.id = "settings-check-tool-updates-btn";
    checkToolsBtn.type = "button";
    checkToolsBtn.className = "btn";
    checkToolsBtn.textContent = checkingToolUpdates ? "Checking…" : "Check Tool Updates";
    checkToolsBtn.disabled = checkingToolUpdates;
    checkToolsBtn.addEventListener("click", async () => {
      if (checkingToolUpdates) return;
      const configuredTools = LOCAL_TOOLS.filter(
        (tool) =>
          resolveToolEndpoint(tool, {
            llmConfig: state.llmConfig,
            hindsightConfig: state.hindsightConfig,
          }).configured
      );
      if (!configuredTools.length) {
        toolUpdatesMap = null;
        toolUpdatesMsg =
          "No preset-matched local tools are configured yet. Configure oMLX, Ollama, or enable Hindsight in AI Notes or Memory to check updates.";
        toolUpdatesTone = "";
        render();
        body.querySelector("#settings-check-tool-updates-btn")?.focus();
        return;
      }
      checkingToolUpdates = true;
      toolUpdatesMsg = "Checking official upstream releases…";
      toolUpdatesTone = "";
      render();
      try {
        const checked = await checkLocalToolUpdates({ tools: configuredTools });
        toolUpdatesMap = checked;
        const values = Object.values(checked);
        const okCount = values.filter((r) => r.status === "ok").length;
        const skippedCount = values.filter((r) => r.status === "skipped").length;
        toolUpdatesMsg =
          okCount === configuredTools.length
            ? `Checked latest releases for ${okCount} configured ${okCount === 1 ? "tool" : "tools"}.`
            : okCount > 0 || skippedCount > 0
              ? `Checked ${okCount} of ${configuredTools.length} configured tools${skippedCount ? ` (${skippedCount} skipped)` : ""}.`
              : "Could not reach GitHub Releases. Use official links below when online.";
        toolUpdatesTone = okCount > 0 ? "ok" : skippedCount > 0 ? "" : "err";
      } catch {
        toolUpdatesMsg = "Could not check tool updates right now.";
        toolUpdatesTone = "err";
      } finally {
        checkingToolUpdates = false;
        render();
        body.querySelector("#settings-check-tool-updates-btn")?.focus();
      }
    });
    toolsHeader.append(toolsTitle, checkToolsBtn);

    const toolsHint = document.createElement("p");
    toolsHint.className = toolUpdatesTone === "err" ? "feedback-err" : "setting-hint";
    toolsHint.setAttribute("role", "status");
    toolsHint.setAttribute("aria-live", "polite");
    toolsHint.textContent =
      toolUpdatesMsg ||
      "Checks run only when you click above. External tools are never auto-downloaded or modified silently.";

    const toolList = document.createElement("div");
    toolList.className = "tool-update-list";
    for (const tool of LOCAL_TOOLS) {
      const { endpoint, configured } = resolveToolEndpoint(tool, {
        llmConfig: state.llmConfig,
        hindsightConfig: state.hindsightConfig,
      });
      const result = configured ? (toolUpdatesMap?.[tool.id] ?? null) : null;

      const row = document.createElement("div");
      row.className = "tool-update-row";
      const meta = document.createElement("div");
      meta.className = "tool-update-meta";

      const titleLine = document.createElement("div");
      titleLine.className = "btn-row";
      const nameEl = document.createElement("span");
      nameEl.className = "setting-label";
      nameEl.textContent = tool.name;
      titleLine.appendChild(nameEl);
      if (configured) {
        titleLine.appendChild(createStatusBadge("Configured", "ok"));
      }
      const endpointEl = document.createElement("code");
      endpointEl.className = "mono setting-hint";
      endpointEl.textContent = endpoint;
      meta.append(titleLine, endpointEl);

      if (result) {
        const resEl = document.createElement("span");
        resEl.className = result.status === "ok" ? "feedback-ok" : "setting-hint";
        resEl.textContent = result.message;
        meta.appendChild(resEl);
      }

      const actions = document.createElement("div");
      actions.className = "btn-row";
      if (tool.homebrewCommand) {
        const cmdEl = document.createElement("code");
        cmdEl.className = "mono tool-update-cmd";
        cmdEl.textContent = tool.homebrewCommand;
        actions.appendChild(cmdEl);
      }
      const openRelBtn = document.createElement("button");
      openRelBtn.type = "button";
      openRelBtn.className = "btn";
      openRelBtn.textContent = "Releases";
      openRelBtn.addEventListener("click", () => {
        const targetUrl = result?.releaseUrl ?? tool.releasesUrl;
        ipc.openExternalUrl(targetUrl).catch((err) => {
          store.setState({ globalError: `Could not open release page: ${err}` });
        });
      });
      actions.appendChild(openRelBtn);
      row.append(meta, actions);
      toolList.appendChild(row);
    }
    toolsCard.append(toolsHeader, toolsHint, toolList);

    const soundRow = document.createElement("label");
    soundRow.className = "setting-inline";
    soundRow.style.borderTop = "1px solid var(--line)";
    soundRow.style.paddingTop = "16px";
    const sLbl = document.createElement("span");
    sLbl.className = "setting-label";
    sLbl.textContent = "Subtle tactile click sounds";
    const sToggle = document.createElement("input");
    sToggle.type = "checkbox";
    sToggle.className = "switch-input";
    sToggle.checked = isTactileSoundEnabled();
    sToggle.addEventListener("change", () => {
      setTactileSoundEnabled(sToggle.checked);
      if (sToggle.checked) playClick();
    });
    soundRow.append(sLbl, sToggle);

    const privacy = document.createElement("p");
    privacy.className = "setting-hint";
    privacy.style.borderTop = "1px solid var(--line)";
    privacy.style.paddingTop = "16px";
    privacy.textContent =
      "Privacy: Audio Lifelog stays strictly local — sandboxed storage, encrypted phone sync over LAN or Tailscale, and zero cloud telemetry.";

    body.replaceChildren(chRow, updRow, updStatus, toolsCard, soundRow, privacy);
  }

  function render() {
    for (const [id, btn] of tabBtns.entries()) {
      const active = id === activeTab;
      btn.classList.toggle("active", active);
      btn.setAttribute("aria-selected", String(active));
    }
    const state = store.getState();
    if (activeTab === "phone") renderPhoneTab(state);
    else if (activeTab === "transcription") renderTranscriptionTab(state);
    else if (activeTab === "ai") renderAiTab(state);
    else if (activeTab === "memory") renderMemoryTab(state);
    else renderUpdatesTab(state);
  }

  let lastRenderedCatalog = store.getState().modelCatalog;
  let lastRenderedCatalogErr = store.getState().modelCatalogError;
  let lastRenderedCatalogLoading = store.getState().modelCatalogLoading;
  store.subscribe((next) => {
    const transcribingNow = isAnyTranscriptionActive(next);
    const catalogChanged = next.modelCatalog !== lastRenderedCatalog;
    const errChanged = next.modelCatalogError !== lastRenderedCatalogErr;
    const loadingChanged = next.modelCatalogLoading !== lastRenderedCatalogLoading;
    const transcribingChanged = transcribingNow !== lastRenderedTranscribing;
    if (!catalogChanged && !errChanged && !loadingChanged && !transcribingChanged) return;
    lastRenderedCatalog = next.modelCatalog;
    lastRenderedCatalogErr = next.modelCatalogError;
    lastRenderedCatalogLoading = next.modelCatalogLoading;
    if (!dialog.open || activeTab !== "transcription") return;

    const nextSig = catalogStructureSignature(next.modelCatalog);
    if (
      !errChanged &&
      !loadingChanged &&
      !transcribingChanged &&
      nextSig === lastRenderedCatalogSig &&
      patchCatalogProgressInPlace(next.modelCatalog)
    ) {
      return;
    }
    renderTranscriptionTab(next);
  });

  return {
    open(tab = "phone") {
      activeTab = tab;
      probeMsg = "";
      memProbeMsg = "";
      render();
      if (!dialog.open) dialog.showModal();
      if (tab === "transcription") {
        const st = store.getState();
        if (!st.modelCatalog || st.modelCatalogError) {
          refreshModels();
        }
      }
    },
  };
}
