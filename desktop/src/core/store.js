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
    nav: "inbox", // "inbox" | "notes" | "retry" | "memory"
    search: "",
    selectedId: null,
    inspectorTab: "summary", // "summary" | "transcript" | "files"
    status: null,
    sessions: [],
    phoneRecordings: [],
    phoneSync: null,
    phoneSyncDismissedAtMs: 0,
    llmConfig: null,
    hindsightConfig: null,
    memoryQuery: "",
    memoryMode: "recall", // "recall" | "reflect"
    memoryBudget: "mid", // "low" | "mid" | "high"
    memoryNetworkFilter: "",
    memoryTagFilter: "",
    memoryResults: null,
    memoryLoading: false,
    memoryError: "",
    memorySelectedSessionId: null,
    pendingSeek: null, // { sessionId, filename, offsetSec, nonce }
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

/**
 * Deduplicates phone-only manifest entries against locally present sessions by `session_id`.
 * Rust (`merge_phone_manifest_with_sessions`) additionally deduplicates by known `transfers`
 * SHA-256 digests before returning `phoneRecordings`. Android keeps `session_id` stable for the
 * lifetime of a recording; reinstalling the app may generate new ids unless matched by SHA-256.
 */
function onPhoneOnlyEntries(sessions = [], phoneRecordings = []) {
  const localIds = new Set((sessions ?? []).map((s) => s.session_id));
  const out = [];
  for (const r of phoneRecordings ?? []) {
    if (!r || r.sync_status !== "on_phone") continue;
    if (localIds.has(r.session_id)) continue;
    out.push({
      session_id: r.session_id,
      display_name: r.display_name || r.session_id,
      recorded_at_ms: r.recorded_at_ms,
      duration_ms: r.duration_ms ?? null,
      size_bytes: r.size_bytes ?? 0,
      sha256: r.sha256 ?? null,
      sync_status: "on_phone",
      on_phone: true,
      stage: "On phone",
      files: [],
      has_transcript: false,
      has_summary_txt: false,
      has_processing_error: false,
      has_extraction_error: false,
      error_preview: null,
    });
  }
  return out;
}

export function countUnimportedPhoneRecordings(sessions = [], phoneRecordings = []) {
  return onPhoneOnlyEntries(sessions, phoneRecordings).length;
}

export function isPhoneSyncActive(syncState) {
  const s = syncState?.state;
  return s === "waiting_for_phone" || s === "syncing" || s === "cancelling";
}

export function selectNavCounts(sessions = [], phoneRecordings = []) {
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
  inbox += onPhoneOnlyEntries(sessions, phoneRecordings).length;
  return { inbox, notes, retry };
}

export function sessionMatchesQuery(session, rawQuery = "") {
  const needle = String(rawQuery ?? "").trim().toLowerCase();
  if (!needle) return true;
  if (String(session?.session_id ?? "").toLowerCase().includes(needle)) return true;
  if (String(session?.display_name ?? "").toLowerCase().includes(needle)) return true;
  if (String(session?.error_preview ?? "").toLowerCase().includes(needle)) return true;
  if ((session?.files ?? []).some((f) => String(f?.filename ?? "").toLowerCase().includes(needle))) {
    return true;
  }
  const meta = session?.metadata;
  if (meta && typeof meta === "object") {
    const fields = [
      meta.display_name,
      meta.source,
      meta.recorded_at,
      meta.primary_audio_file,
      meta.primary_audio_sha256,
      meta.network_name,
      meta.orientation_mode,
      meta.codec,
      meta.language,
      meta.hindsight_document_id,
      ...(Array.isArray(meta.audio_filenames) ? meta.audio_filenames : []),
      ...(Array.isArray(meta.tags) ? meta.tags : []),
    ];
    if (fields.some((v) => String(v ?? "").toLowerCase().includes(needle))) return true;
  }
  return false;
}

export function selectVisibleSessions(state) {
  const needle = (state.search ?? "").trim().toLowerCase();
  const baseSessions = state.sessions ?? [];
  if (state.nav === "memory") {
    return baseSessions;
  }
  const candidates =
    state.nav === "inbox"
      ? [...baseSessions, ...onPhoneOnlyEntries(baseSessions, state.phoneRecordings)]
      : baseSessions;
  return candidates.filter((s) => {
    if (
      state.nav === "inbox" &&
      !s.on_phone &&
      s.stage !== "Incoming" &&
      s.stage !== "Processing"
    ) {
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
    return sessionMatchesQuery(s, needle);
  });
}

export async function fetchPhoneRecordingsWithFallback(listPhoneRecordings, currentRecordings = []) {
  try {
    const recordings = await listPhoneRecordings();
    return { phoneRecordings: recordings, phoneError: "" };
  } catch (err) {
    return {
      phoneRecordings: currentRecordings,
      phoneError: `Could not load phone recordings list: ${err}`,
    };
  }
}

export function selectActiveSession(state) {
  if (state.nav === "memory") {
    if (!state.memorySelectedSessionId) return null;
    return (state.sessions ?? []).find((s) => s.session_id === state.memorySelectedSessionId) ?? null;
  }
  const visible = selectVisibleSessions(state);
  if (state.selectedId) {
    const exact = visible.find((s) => s.session_id === state.selectedId);
    if (exact) return exact;
  }
  return visible[0] ?? null;
}
