import { ipc } from "./core/ipc.js";
import {
  createStore,
  fetchPhoneRecordingsWithFallback,
  selectActiveSession,
  selectVisibleSessions,
} from "./core/store.js";
import { mountInspector } from "./views/inspector.js";
import { mountSessionList } from "./views/session_list.js";
import { mountSettingsModal } from "./views/settings_modal.js";
import { mountSidebar } from "./views/sidebar.js";

const store = createStore();
let pollingBusy = false;
let lastReceiverError = "";
let lastPhoneError = "";

async function refreshAll() {
  try {
    const [status, llmConfig, hindsightConfig, sessions, phoneResult] = await Promise.all([
      ipc.getStatus(),
      ipc.getLlmConfig(),
      ipc.getHindsightConfig().catch(() => null),
      ipc.getSessions(),
      fetchPhoneRecordingsWithFallback(() => ipc.listPhoneRecordings(), store.getState().phoneRecordings),
    ]);
    lastReceiverError = status?.receiver_error || "";
    lastPhoneError = phoneResult.phoneError;
    store.setState({
      status,
      llmConfig,
      hindsightConfig,
      sessions,
      phoneRecordings: phoneResult.phoneRecordings,
      globalError: lastReceiverError || lastPhoneError,
    });
  } catch (err) {
    store.setState({ globalError: `Could not connect to workstation service: ${err}` });
  }
}

async function refreshSessionsOnly() {
  if (pollingBusy) return;
  pollingBusy = true;
  try {
    const [status, sessions, phoneResult] = await Promise.all([
      ipc.getStatus(),
      ipc.getSessions(),
      fetchPhoneRecordingsWithFallback(() => ipc.listPhoneRecordings(), store.getState().phoneRecordings),
    ]);
    const patch = { status, sessions, phoneRecordings: phoneResult.phoneRecordings };
    const nextReceiverError = status?.receiver_error || "";
    if (nextReceiverError) {
      lastReceiverError = nextReceiverError;
      patch.globalError = nextReceiverError;
    } else if (phoneResult.phoneError) {
      lastPhoneError = phoneResult.phoneError;
      patch.globalError = phoneResult.phoneError;
    } else if (lastReceiverError) {
      if (store.getState().globalError === lastReceiverError) {
        patch.globalError = "";
      }
      lastReceiverError = "";
    } else if (lastPhoneError) {
      if (store.getState().globalError === lastPhoneError) {
        patch.globalError = "";
      }
      lastPhoneError = "";
    }
    store.setState(patch);
  } catch (err) {
    store.setState({ globalError: `Could not refresh recordings: ${err}` });
  } finally {
    pollingBusy = false;
  }
}

async function handleImport() {
  try {
    const createdId = await ipc.pickAndImportAudio();
    if (!createdId) return;
    await refreshSessionsOnly();
    store.setState({ nav: "inbox", selectedId: createdId, globalError: "" });
  } catch (err) {
    store.setState({ globalError: `Could not import audio: ${err}` });
  }
}

async function handleTranscribe(sessionId) {
  if (store.getState().inFlight.has(sessionId)) return;
  store.setState({ globalError: "" });
  store.setJob(sessionId, "transcribing");
  try {
    await ipc.processSession(sessionId, store.getState().whisperModel);
    store.setState({ nav: "notes", selectedId: sessionId, inspectorTab: "summary" });
  } catch (err) {
    store.setState({ globalError: `Transcription failed: ${err}` });
  } finally {
    store.setJob(sessionId, null);
    await refreshSessionsOnly();
  }
}

async function handleSummarize(sessionId) {
  if (store.getState().inFlight.has(sessionId)) return;
  store.setState({ globalError: "" });
  store.setJob(sessionId, "summarizing");
  try {
    await ipc.extractSummary(sessionId);
    store.setState({ inspectorTab: "summary" });
  } catch (err) {
    store.setState({ globalError: `Could not summarize: ${err}` });
  } finally {
    store.setJob(sessionId, null);
    await refreshSessionsOnly();
  }
}

async function handleRetainMemory(sessionId) {
  if (store.getState().inFlight.has(sessionId)) return;
  store.setState({ globalError: "" });
  store.setJob(sessionId, "indexing");
  try {
    await ipc.retainSessionMemory(sessionId);
  } catch (err) {
    store.setState({ globalError: `Could not save to memory: ${err}` });
  } finally {
    store.setJob(sessionId, null);
    await refreshSessionsOnly();
  }
}

const bannerEl = document.getElementById("global-error");
const settingsDialog = document.getElementById("settings-dialog");
const settingsModal = mountSettingsModal(settingsDialog, store, {
  onRefreshAll: refreshAll,
});
const renderSidebar = mountSidebar(document.getElementById("sidebar"), store, {
  onImport: handleImport,
  onOpenSettings: (tab) => settingsModal.open(tab),
});
const sessionList = mountSessionList(document.getElementById("list-pane"), store);
const renderInspector = mountInspector(document.getElementById("inspector-pane"), store, {
  onTranscribe: handleTranscribe,
  onSummarize: handleSummarize,
  onRetainMemory: handleRetainMemory,
  onImport: handleImport,
  onOpenSettings: (tab) => settingsModal.open(tab),
});

store.subscribe((state) => {
  if (state.globalError) {
    bannerEl.hidden = false;
    bannerEl.textContent = state.globalError;
  } else {
    bannerEl.hidden = true;
    bannerEl.textContent = "";
  }
  renderSidebar(state);
  sessionList.render(state);
  renderInspector(state);
});

// macOS-style keyboard shortcuts
document.addEventListener("keydown", (e) => {
  const mod = e.metaKey || e.ctrlKey;
  if (mod && e.key === ",") {
    e.preventDefault();
    settingsModal.open("phone");
  } else if (mod && e.key.toLowerCase() === "f") {
    e.preventDefault();
    sessionList.focusSearch();
  } else if (e.key === "ArrowDown" || e.key === "ArrowUp") {
    if (settingsDialog?.open) return;
    const tag = document.activeElement?.tagName;
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return;
    const list = selectVisibleSessions(store.getState());
    if (!list.length) return;
    const current = selectActiveSession(store.getState());
    const idx = list.findIndex((s) => s.session_id === current?.session_id);
    const nextIdx = e.key === "ArrowDown"
      ? Math.min(list.length - 1, idx + 1)
      : Math.max(0, idx - 1);
    store.setState({ selectedId: list[nextIdx].session_id });
  }
});

refreshAll();
setInterval(refreshSessionsOnly, 3000);
