import { ipc } from "./core/ipc.js";
import { applyProgressEvent } from "./core/model_catalog.js";
import { createStore, selectActiveSession, selectVisibleSessions } from "./core/store.js";
import { mountInspector } from "./views/inspector.js";
import { mountSessionList } from "./views/session_list.js";
import { mountSettingsModal } from "./views/settings_modal.js";
import { mountSidebar } from "./views/sidebar.js";

const store = createStore();
let pollingBusy = false;
let lastReceiverError = "";

async function refreshAll() {
  store.setState({ modelCatalogLoading: true });
  try {
    const [status, llmConfig, hindsightConfig, modelCatalogResult, sessions] = await Promise.all([
      ipc.getStatus(),
      ipc.getLlmConfig(),
      ipc.getHindsightConfig().catch(() => null),
      ipc
        .listTranscriptionModels()
        .then((data) => ({ ok: true, data, error: "" }))
        .catch((err) => ({
          ok: false,
          data: store.getState().modelCatalog,
          error: `Could not load local model catalog: ${err}`,
        })),
      ipc.getSessions(),
    ]);
    lastReceiverError = status?.receiver_error || "";
    store.setState({
      status,
      llmConfig,
      hindsightConfig,
      modelCatalog: modelCatalogResult.data,
      modelCatalogError: modelCatalogResult.error,
      modelCatalogLoading: false,
      sessions,
      globalError: lastReceiverError,
    });
  } catch (err) {
    store.setState({
      modelCatalogLoading: false,
      globalError: `Could not connect to workstation service: ${err}`,
    });
  }
}

async function refreshSessionsOnly() {
  if (pollingBusy) return;
  pollingBusy = true;
  try {
    const [status, sessions] = await Promise.all([
      ipc.getStatus(),
      ipc.getSessions(),
    ]);
    const patch = { status, sessions };
    const nextReceiverError = status?.receiver_error || "";
    if (nextReceiverError) {
      lastReceiverError = nextReceiverError;
      patch.globalError = nextReceiverError;
    } else if (lastReceiverError) {
      if (store.getState().globalError === lastReceiverError) {
        patch.globalError = "";
      }
      lastReceiverError = "";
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

let prevAppSlice = null;
function hasAppSliceChanged(state) {
  const prev = prevAppSlice;
  const next = {
    globalError: state.globalError,
    nav: state.nav,
    search: state.search,
    selectedId: state.selectedId,
    inspectorTab: state.inspectorTab,
    status: state.status,
    sessions: state.sessions,
    llmConfig: state.llmConfig,
    hindsightConfig: state.hindsightConfig,
    whisperModel: state.whisperModel,
    updateChannel: state.updateChannel,
    inFlight: state.inFlight,
  };
  prevAppSlice = next;
  if (!prev) return true;
  return (
    prev.globalError !== next.globalError ||
    prev.nav !== next.nav ||
    prev.search !== next.search ||
    prev.selectedId !== next.selectedId ||
    prev.inspectorTab !== next.inspectorTab ||
    prev.status !== next.status ||
    prev.sessions !== next.sessions ||
    prev.llmConfig !== next.llmConfig ||
    prev.hindsightConfig !== next.hindsightConfig ||
    prev.whisperModel !== next.whisperModel ||
    prev.updateChannel !== next.updateChannel ||
    prev.inFlight !== next.inFlight
  );
}

store.subscribe((state) => {
  if (!hasAppSliceChanged(state)) return;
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

ipc.onTranscriptionModelProgress((event) => {
  const current = store.getState().modelCatalog;
  if (!current) return;
  store.setState({ modelCatalog: applyProgressEvent(current, event) });
}).catch((err) => {
  console.error("Failed to subscribe to transcription model progress events:", err);
  store.setState({
    modelCatalogError: `Live download progress updates are unavailable: ${err}`,
  });
});

refreshAll();
setInterval(refreshSessionsOnly, 3000);
