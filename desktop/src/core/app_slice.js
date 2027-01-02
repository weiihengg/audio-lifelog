const APP_SLICE_KEYS = [
  "globalError",
  "nav",
  "search",
  "selectedId",
  "inspectorTab",
  "status",
  "sessions",
  "llmConfig",
  "hindsightConfig",
  "whisperModel",
  "updateChannel",
  "inFlight",
  "memoryQuery",
  "memoryMode",
  "memoryBudget",
  "memoryNetworkFilter",
  "memoryTagFilter",
  "memoryResults",
  "memoryLoading",
  "memoryError",
  "memorySelectedSessionId",
  "pendingSeek",
];

/** Returns a predicate that is true only when a top-level shell field changes. */
export function createAppSliceGuard() {
  let prev = null;
  return (state) => {
    const next = {};
    for (const key of APP_SLICE_KEYS) next[key] = state[key];
    const changed = !prev || APP_SLICE_KEYS.some((key) => prev[key] !== next[key]);
    prev = next;
    return changed;
  };
}
