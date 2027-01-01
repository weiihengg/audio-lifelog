import {
  NAV_ITEMS,
  humanSessionTitle,
  pluralize,
  sessionDotTone,
  stageLabel,
} from "../core/copy.js";
import { selectActiveSession, selectVisibleSessions } from "../core/store.js";

export function mountSessionList(container, store) {
  const header = document.createElement("div");
  header.className = "list-header";

  const titleRow = document.createElement("div");
  titleRow.className = "list-title-row";
  const titleEl = document.createElement("h2");
  titleEl.className = "list-title";
  const countEl = document.createElement("span");
  countEl.className = "nav-count";
  titleRow.append(titleEl, countEl);

  const searchInput = document.createElement("input");
  searchInput.type = "search";
  searchInput.className = "input search-field";
  searchInput.placeholder = "Search…";
  searchInput.setAttribute("aria-label", "Search recordings");
  searchInput.addEventListener("input", () => {
    store.setState({ search: searchInput.value });
  });

  header.append(titleRow, searchInput);

  const scroll = document.createElement("div");
  scroll.className = "list-scroll";
  scroll.setAttribute("role", "listbox");

  container.replaceChildren(header, scroll);

  return {
    focusSearch() {
      searchInput.focus();
      searchInput.select();
    },
    render(state) {
      const navMeta = NAV_ITEMS.find((n) => n.id === state.nav) ?? NAV_ITEMS[0];
      titleEl.textContent = navMeta.label;
      const visible = selectVisibleSessions(state);
      countEl.textContent = visible.length ? pluralize(visible.length, "item") : "";

      if (!visible.length) {
        const empty = document.createElement("p");
        empty.className = "setting-hint";
        empty.style.padding = "12px 10px";
        empty.textContent = state.search.trim()
          ? "No recordings match your search."
          : navMeta.emptyBody;
        scroll.replaceChildren(empty);
        return;
      }

      const active = selectActiveSession(state);
      const frag = document.createDocumentFragment();
      for (const session of visible) {
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "session-row";
        btn.setAttribute("role", "option");
        const isSelected = active?.session_id === session.session_id;
        btn.classList.toggle("selected", isSelected);
        btn.setAttribute("aria-selected", String(isSelected));

        const top = document.createElement("div");
        top.className = "session-row-top";
        const dot = document.createElement("span");
        const activeJob = state.inFlight.get(session.session_id);
        const tone = sessionDotTone(session, activeJob);
        dot.className = tone ? `status-dot ${tone}` : "status-dot";
        dot.setAttribute("aria-hidden", "true");
        const name = document.createElement("span");
        name.className = "session-row-title";
        name.textContent = humanSessionTitle(session.session_id);
        top.append(dot, name);

        const meta = document.createElement("div");
        meta.className = "session-row-meta";
        meta.textContent = activeJob === "transcribing"
          ? "Transcribing…"
          : activeJob === "summarizing"
          ? "Summarizing…"
          : activeJob === "indexing"
          ? "Indexing…"
          : stageLabel(session);

        btn.append(top, meta);

        const rowErr = session.error_preview || session.hindsight_error;
        if (rowErr) {
          const err = document.createElement("div");
          err.className = "session-row-error";
          err.textContent = rowErr;
          btn.appendChild(err);
        }

        btn.addEventListener("click", () => {
          store.setState({ selectedId: session.session_id });
        });
        frag.appendChild(btn);
      }
      scroll.replaceChildren(frag);
    },
  };
}
