import { renderMemoryHit } from "../components/memory_hit.js";
import { pluralize } from "../core/copy.js";
import { ipc } from "../core/ipc.js";

const MODE_DEFS = [
  { id: "recall", label: "Recall", hint: "Find matching moments from your recordings." },
  { id: "reflect", label: "Reflect", hint: "Write an answer from your recordings and cite sources." },
];
const el = (tag, cls = "", text = "") => {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text) n.textContent = text;
  return n;
};

/** Quiet Instrument view for Memory queries (Recall & Reflect) with original audio jumps. */
export function mountMemorySearch(
  container,
  store,
  { onOpenSettings = () => {}, onOpenResult = () => {} } = {}
) {
  let seekNonce = 0;
  let activeReqSeq = 0;
  let prevEnabled = null;
  let prevMode = null;
  let lastControlsSig = "";
  let lastResultsSig = "";

  const header = el("div", "list-header");
  const titleRow = el("div", "list-title-row");
  const titleEl = el("h2", "list-title", "Ask Memory");
  const modeSeg = el("div", "segmented");
  modeSeg.setAttribute("role", "radiogroup");
  modeSeg.setAttribute("aria-label", "Memory search mode");
  const modeBtns = new Map();

  function selectMode(modeId, focus = false) {
    activeReqSeq += 1;
    store.setState({ memoryMode: modeId, memoryError: "", memoryLoading: false });
    if (focus) modeBtns.get(modeId)?.focus?.();
  }

  MODE_DEFS.forEach((def, i) => {
    const btn = el("button", "seg-btn", def.label);
    btn.type = "button";
    btn.setAttribute("role", "radio");
    btn.addEventListener("click", () => !btn.disabled && selectMode(def.id, false));
    btn.addEventListener("keydown", (evt) => {
      if (btn.disabled) return;
      const forward = evt.key === "ArrowRight" || evt.key === "ArrowDown";
      const backward = evt.key === "ArrowLeft" || evt.key === "ArrowUp";
      if (!forward && !backward) return;
      evt.preventDefault?.();
      selectMode(MODE_DEFS[(i + (forward ? 1 : MODE_DEFS.length - 1)) % MODE_DEFS.length].id, true);
    });
    modeSeg.appendChild(btn);
    modeBtns.set(def.id, btn);
  });
  titleRow.append(titleEl, modeSeg);

  const modeHint = el("p", "setting-hint memory-mode-hint");
  const form = el("form", "memory-search-form");
  const queryInput = el("input", "input search-field");
  queryInput.id = "memory-search-input";
  queryInput.type = "search";
  queryInput.placeholder = "Search your recordings…";
  queryInput.setAttribute("aria-label", "Search your recordings");
  queryInput.addEventListener("input", () => store.setState({ memoryQuery: queryInput.value }));

  const submitBtn = el("button", "btn primary", "Search");
  submitBtn.type = "submit";
  form.append(queryInput, submitBtn);

  const filters = el("details", "details-block memory-filters");
  filters.appendChild(el("summary", "", "Filters"));
  const addFilterInput = (id, labelText, placeholder, stateKey, extraClass = "") => {
    const lbl = el("label", extraClass ? `setting-label ${extraClass}` : "setting-label", labelText);
    lbl.setAttribute("for", id);
    const inp = el("input", "input");
    inp.id = id;
    inp.type = "text";
    inp.placeholder = placeholder;
    inp.addEventListener("input", () => store.setState({ [stateKey]: inp.value }));
    filters.append(lbl, inp);
    return inp;
  };
  const netInput = addFilterInput("memory-filter-network", "Location / Wi-Fi", "e.g. Campus_5G", "memoryNetworkFilter");
  const tagInput = addFilterInput("memory-filter-tag", "Tag", "e.g. lecture, english", "memoryTagFilter", "memory-filter-label");
  const depthLabel = el("label", "setting-label memory-filter-label", "Search depth");
  depthLabel.setAttribute("for", "memory-filter-budget");
  const depthSelect = el("select", "select");
  depthSelect.id = "memory-filter-budget";
  for (const [value, label] of [["low", "Low (fast)"], ["mid", "Balanced"], ["high", "Thorough"]]) {
    const opt = el("option", "", label);
    opt.value = value;
    depthSelect.appendChild(opt);
  }
  depthSelect.addEventListener("change", () => store.setState({ memoryBudget: depthSelect.value }));
  filters.append(depthLabel, depthSelect);

  const statusLine = el("p", "setting-hint tabular memory-status");
  statusLine.setAttribute("role", "status");
  statusLine.setAttribute("aria-live", "polite");
  const errorBox = el("div", "doc-callout memory-error");
  errorBox.setAttribute("role", "alert");
  errorBox.hidden = true;
  header.append(titleRow, modeHint, form, filters, statusLine, errorBox);

  const scroll = el("div", "list-scroll memory-results");
  container.replaceChildren(header, scroll);

  async function runQuery() {
    const st = store.getState();
    if (st.memoryLoading) return;
    if (!st.hindsightConfig?.enabled) {
      store.setState({ memoryError: "Turn on Memory in Settings before searching." });
      return;
    }
    const query = String(st.memoryQuery ?? "").trim();
    if (!query) {
      store.setState({ memoryError: "Enter a question or phrase to search." });
      return;
    }
    const tags = String(st.memoryTagFilter ?? "").split(",").map((t) => t.trim()).filter(Boolean);
    const reqSeq = ++activeReqSeq;
    store.setState({ memoryLoading: true, memoryError: "" });
    try {
      const res = await ipc.queryHindsight({
        query,
        mode: st.memoryMode || "recall",
        budget: st.memoryBudget || "mid",
        maxTokens: null,
        networkFilter: String(st.memoryNetworkFilter ?? "").trim() || null,
        tags,
        sessionId: null,
      });
      if (reqSeq !== activeReqSeq) return;
      const firstLocal = (res?.results ?? []).find((h) => h.matched_session_id);
      store.setState({
        memoryLoading: false,
        memoryResults: res,
        memorySelectedSessionId: firstLocal?.matched_session_id ?? null,
      });
    } catch (err) {
      if (reqSeq !== activeReqSeq) return;
      store.setState({
        memoryLoading: false,
        memoryResults: null,
        memorySelectedSessionId: null,
        memoryError: String(err?.message || err),
      });
    }
  }

  form.addEventListener("submit", (evt) => {
    evt.preventDefault?.();
    runQuery();
  });

  function openOriginalAudio(hit, action = "audio") {
    const sid = hit.matched_session_id || hit.original_audio?.session_id;
    if (!sid) return;
    const isNotes = action === "notes";
    const patch = {
      memorySelectedSessionId: sid,
      inspectorTab: isNotes ? "summary" : "transcript",
      pendingSeek: null,
    };
    if (!isNotes && hit.original_audio?.available && hit.original_audio.filename) {
      seekNonce += 1;
      patch.pendingSeek = {
        sessionId: sid,
        filename: hit.original_audio.filename,
        offsetSec: typeof hit.original_audio.part_offset_s === "number" ? hit.original_audio.part_offset_s : null,
        integrity: hit.original_audio.integrity || null,
        nonce: seekNonce,
      };
    }
    store.setState(patch);
    onOpenResult(hit, action);
  }

  return {
    focusSearch() {
      queryInput.focus();
      queryInput.select?.();
    },
    render(state) {
      const enabled = Boolean(state.hindsightConfig?.enabled);
      const mode = state.memoryMode === "reflect" ? "reflect" : "recall";
      const loading = Boolean(state.memoryLoading);
      if ((prevEnabled !== null && prevEnabled !== enabled) || (prevMode !== null && prevMode !== mode)) {
        activeReqSeq += 1;
      }
      prevEnabled = enabled;
      prevMode = mode;

      const controlsSig = JSON.stringify([
        enabled, mode, state.memoryQuery, state.memoryBudget,
        state.memoryNetworkFilter, state.memoryTagFilter, loading, state.memoryError,
      ]);
      if (controlsSig !== lastControlsSig) {
        lastControlsSig = controlsSig;
        for (const [id, btn] of modeBtns.entries()) {
          const active = id === mode;
          btn.classList.toggle("active", active);
          btn.setAttribute("aria-checked", String(active));
          btn.tabIndex = active ? 0 : -1;
          btn.disabled = !enabled || loading;
        }
        modeHint.textContent = MODE_DEFS.find((d) => d.id === mode)?.hint ?? "";
        for (const ctrl of [queryInput, netInput, tagInput, depthSelect]) ctrl.disabled = !enabled;
        if (queryInput.value !== (state.memoryQuery ?? "")) queryInput.value = state.memoryQuery ?? "";
        if (netInput.value !== (state.memoryNetworkFilter ?? "")) netInput.value = state.memoryNetworkFilter ?? "";
        if (tagInput.value !== (state.memoryTagFilter ?? "")) tagInput.value = state.memoryTagFilter ?? "";
        depthSelect.value = state.memoryBudget || "mid";
        submitBtn.disabled = loading || !enabled;
        submitBtn.textContent = loading
          ? (mode === "reflect" ? "Thinking…" : "Searching…")
          : (mode === "reflect" ? "Ask" : "Search");
        errorBox.hidden = !state.memoryError;
        errorBox.textContent = state.memoryError || "";
      }

      const resultsSig = JSON.stringify([enabled, mode, loading, state.memorySelectedSessionId, state.memoryResults]);
      if (resultsSig === lastResultsSig) return;
      lastResultsSig = resultsSig;

      if (!enabled) {
        statusLine.textContent = "";
        const wrap = el("div", "memory-empty");
        wrap.appendChild(el("p", "setting-hint", "Connect a memory server in Settings to search across your recordings and jump straight to the original audio."));
        const cfgBtn = el("button", "btn", "Configure Memory…");
        cfgBtn.type = "button";
        cfgBtn.addEventListener("click", () => onOpenSettings("memory"));
        wrap.appendChild(cfgBtn);
        scroll.replaceChildren(wrap);
        return;
      }

      const res = state.memoryResults;
      if (!res) {
        statusLine.textContent = loading ? (mode === "reflect" ? "Thinking…" : "Querying memory…") : "";
        scroll.replaceChildren(el("p", "setting-hint memory-empty-hint", "Ask a question or enter a topic to find matching memories and play the original audio."));
        return;
      }

      const hits = Array.isArray(res.results) ? res.results : [];
      const latency = typeof res.latency_ms === "number" ? ` · ${res.latency_ms} ms` : "";
      statusLine.textContent = loading
        ? (mode === "reflect" ? "Thinking…" : "Searching…")
        : res.abstained
        ? "No matching memories found"
        : res.mode === "reflect"
        ? `Answer ready · ${pluralize(hits.length, "source")}${latency}`
        : `${pluralize(hits.length, "match", "matches")}${latency}`;

      const nodes = [];
      if (res.mode === "reflect") {
        const answerBox = el("div", "memory-answer");
        answerBox.append(
          el("div", "setting-label", res.abstained ? "Not enough context" : "Answer"),
          el("p", "memory-answer-text", res.answer || "No matching memories were found to answer this question.")
        );
        nodes.push(answerBox);
      }
      if (!hits.length) {
        nodes.push(el("p", "setting-hint memory-empty-hint", res.mode === "reflect"
          ? "No source recordings were cited for this answer."
          : "No memories matched your search."));
      } else {
        for (const hit of hits) nodes.push(renderMemoryHit(hit, state.memorySelectedSessionId, openOriginalAudio));
      }
      scroll.replaceChildren(...nodes);
    },
  };
}
