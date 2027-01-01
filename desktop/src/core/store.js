const UPDATE_CHANNEL_KEY = "lifelog.updateChannel";

function defaultStorage() {
  try {
    return globalThis.localStorage ?? null;
  } catch {
    return null;
  }
}

function normalizeUpdateChannel(value) {
  return value === "beta" ? "beta" : "stable";
}

function readStoredUpdateChannel(storage) {
  try {
    return normalizeUpdateChannel(storage?.getItem?.(UPDATE_CHANNEL_KEY));
  } catch {
    return "stable";
  }
}

function writeStoredUpdateChannel(storage, channel) {
  try {
    storage?.setItem?.(UPDATE_CHANNEL_KEY, normalizeUpdateChannel(channel));
  } catch {
    // Ignore storage quota/privacy-mode errors; keep in-memory choice working.
  }
}

/**
 * Tiny reactive state store for the 3-pane Desktop Workstation.
 * Pure ES module so selection, filtering, counts, and job locking are unit-testable.
 */
export function createStore({ storage = defaultStorage(), ...initial } = {}) {
  let state = {
    nav: "inbox", // "inbox" | "notes" | "retry"
    search: "",
    selectedId: null,
    inspectorTab: "summary", // "summary" | "transcript" | "files"
    status: null,
    sessions: [],
    llmConfig: null,
    hindsightConfig: null,
    modelCatalog: null,
    modelCatalogError: "",
    modelCatalogLoading: false,
    whisperModel: "base",
    updateChannel: readStoredUpdateChannel(storage),
    globalError: "",
    inFlight: new Map(), // sessionId -> "transcribing" | "summarizing" | "indexing"
    ...initial,
  };

  const listeners = new Set();

  function notify() {
    for (const fn of listeners) {
      fn(state);
    }
  }

  return {
    getState() {
      return state;
    },
    setState(patch) {
      const nextPatch =
        patch && "updateChannel" in patch
          ? { ...patch, updateChannel: normalizeUpdateChannel(patch.updateChannel) }
          : patch;
      state = { ...state, ...nextPatch };
      if (nextPatch && "updateChannel" in nextPatch) {
        writeStoredUpdateChannel(storage, state.updateChannel);
      }
      notify();
    },
    setJob(sessionId, jobKind) {
      const next = new Map(state.inFlight);
      if (jobKind) {
        next.set(sessionId, jobKind);
      } else {
        next.delete(sessionId);
      }
      state = { ...state, inFlight: next };
      notify();
    },
    subscribe(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
  };
}

export function selectNavCounts(sessions = []) {
  let inbox = 0;
  let notes = 0;
  let retry = 0;
  for (const s of sessions) {
    if (s.has_processing_error || s.has_extraction_error || s.has_hindsight_error) {
      retry += 1;
    }
    if (s.stage === "Incoming" || s.stage === "Processing") {
      inbox += 1;
    } else if (s.stage === "Archive") {
      notes += 1;
    }
  }
  return { inbox, notes, retry };
}

export function selectVisibleSessions(state) {
  const needle = (state.search ?? "").trim().toLowerCase();
  return (state.sessions ?? []).filter((s) => {
    if (state.nav === "inbox" && s.stage !== "Incoming" && s.stage !== "Processing") {
      return false;
    }
    if (state.nav === "notes" && s.stage !== "Archive") {
      return false;
    }
    if (
      state.nav === "retry" &&
      !s.has_processing_error &&
      !s.has_extraction_error &&
      !s.has_hindsight_error
    ) {
      return false;
    }
    if (!needle) return true;
    return (
      s.session_id.toLowerCase().includes(needle) ||
      (s.error_preview ?? "").toLowerCase().includes(needle) ||
      (s.files ?? []).some((f) => f.filename.toLowerCase().includes(needle))
    );
  });
}

export function selectActiveSession(state) {
  const visible = selectVisibleSessions(state);
  if (state.selectedId) {
    const exact = visible.find((s) => s.session_id === state.selectedId);
    if (exact) return exact;
  }
  return visible[0] ?? null;
}
