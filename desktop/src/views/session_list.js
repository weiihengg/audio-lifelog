import {
  NAV_ITEMS,
  formatBytes,
  formatDurationMs,
  formatTimeOfDay,
  groupRecordingsByDay,
  humanSessionTitle,
  pluralize,
  sessionDotTone,
  stageLabel,
} from "../core/copy.js";
import {
  countUnimportedPhoneRecordings,
  isPhoneSyncActive,
  selectActiveSession,
  selectVisibleSessions,
} from "../core/store.js";

function buildSessionMetaText(session, activeJob) {
  if (session.on_phone) {
    const parts = [];
    const timeStr = formatTimeOfDay(session.recorded_at_ms);
    if (timeStr) parts.push(timeStr);
    const durStr = formatDurationMs(session.duration_ms);
    if (durStr) parts.push(durStr);
    if (typeof session.size_bytes === "number" && session.size_bytes > 0) {
      parts.push(formatBytes(session.size_bytes));
    }
    return parts.join(" · ") || "Metadata only";
  }
  if (activeJob === "transcribing") return "Transcribing…";
  if (activeJob === "summarizing") return "Summarizing…";
  if (activeJob === "indexing") return "Indexing…";
  return stageLabel(session);
}

export function mountSessionList(
  container,
  store,
  { now = () => Date.now(), onSyncAllPhone = () => {}, onImportPhone = () => {} } = {}
) {
  const expandedDays = new Set();
  let defaultExpandedApplied = false;

  const header = document.createElement("div");
  header.className = "list-header";

  const titleRow = document.createElement("div");
  titleRow.className = "list-title-row";
  const titleEl = document.createElement("h2");
  titleEl.className = "list-title";
  const countEl = document.createElement("span");
  countEl.className = "nav-count";
  titleRow.append(titleEl, countEl);

  const syncAllBtn = document.createElement("button");
  syncAllBtn.type = "button";
  syncAllBtn.className = "btn primary sync-all-btn";
  syncAllBtn.hidden = true;
  syncAllBtn.addEventListener("click", () => onSyncAllPhone());

  const searchInput = document.createElement("input");
  searchInput.type = "search";
  searchInput.className = "input search-field";
  searchInput.placeholder = "Search…";
  searchInput.setAttribute("aria-label", "Search recordings");
  searchInput.addEventListener("input", () => {
    store.setState({ search: searchInput.value });
  });

  header.append(titleRow, syncAllBtn, searchInput);

  const scroll = document.createElement("div");
  scroll.className = "list-scroll";
  scroll.setAttribute("role", "listbox");

  container.replaceChildren(header, scroll);

  function render(state) {
    const navMeta = NAV_ITEMS.find((n) => n.id === state.nav) ?? NAV_ITEMS[0];
    titleEl.textContent = navMeta.label;
    const unimportedCount = countUnimportedPhoneRecordings(state.sessions, state.phoneRecordings);
    const syncActive = isPhoneSyncActive(state.phoneSync);
    if (unimportedCount > 0) {
      syncAllBtn.hidden = false;
      syncAllBtn.disabled = syncActive;
      syncAllBtn.textContent = syncActive
        ? "Syncing from Phone…"
        : `Sync All from Phone (${unimportedCount})`;
    } else {
      syncAllBtn.hidden = true;
    }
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

    const isSearching = Boolean((state.search ?? "").trim());
    const groups = groupRecordingsByDay(visible, { now: now() });
    if (!defaultExpandedApplied && groups.length > 0) {
      expandedDays.add(groups[0].key);
      defaultExpandedApplied = true;
    }

    const active = selectActiveSession(state);
    const frag = document.createDocumentFragment();

    for (const group of groups) {
      const isExpanded = isSearching || expandedDays.has(group.key);
      const section = document.createElement("div");
      section.className = "day-group";
      section.setAttribute("data-day-key", group.key);

      const groupHeader = document.createElement("button");
      groupHeader.type = "button";
      groupHeader.className = "day-group-header";
      groupHeader.setAttribute("aria-expanded", String(isExpanded));

      const chevron = document.createElement("span");
      chevron.className = "day-group-chevron";
      chevron.setAttribute("aria-hidden", "true");
      chevron.textContent = isExpanded ? "▾" : "▸";

      const label = document.createElement("span");
      label.className = "day-group-label";
      label.textContent = group.label;

      const gCount = document.createElement("span");
      gCount.className = "day-group-count tabular";
      gCount.textContent = String(group.count);

      groupHeader.append(chevron, label, gCount);
      groupHeader.addEventListener("click", () => {
        if (expandedDays.has(group.key)) {
          expandedDays.delete(group.key);
        } else {
          expandedDays.add(group.key);
        }
        render(store.getState());
      });
      section.appendChild(groupHeader);

      if (isExpanded) {
        const itemsWrap = document.createElement("div");
        itemsWrap.className = "day-group-items";
        for (const session of group.items) {
          const btn = document.createElement("button");
          btn.type = "button";
          btn.className = session.on_phone ? "session-row is-on-phone" : "session-row";
          btn.setAttribute("role", "option");
          if (session.on_phone) {
            btn.setAttribute("data-sync-status", "on_phone");
          }
          const isSelected = active?.session_id === session.session_id;
          btn.classList.toggle("selected", isSelected);
          btn.setAttribute("aria-selected", String(isSelected));

          const top = document.createElement("div");
          top.className = "session-row-top";
          const dot = document.createElement("span");
          const activeJob = state.inFlight.get(session.session_id);
          const tone = session.on_phone ? "" : sessionDotTone(session, activeJob);
          dot.className = tone ? `status-dot ${tone}` : "status-dot";
          dot.setAttribute("aria-hidden", "true");

          const name = document.createElement("span");
          name.className = "session-row-title";
          name.textContent = session.on_phone
            ? (session.display_name || humanSessionTitle(session.session_id))
            : humanSessionTitle(session.session_id);
          top.append(dot, name);

          if (session.on_phone) {
            const badge = document.createElement("span");
            badge.className = "on-phone-badge";
            const badgeIcon = document.createElement("span");
            badgeIcon.setAttribute("aria-hidden", "true");
            badgeIcon.textContent = "↗";
            const badgeText = document.createElement("span");
            badgeText.textContent = "On phone";
            badge.append(badgeIcon, badgeText);
            top.appendChild(badge);
          }

          const meta = document.createElement("div");
          meta.className = session.on_phone ? "session-row-meta tabular" : "session-row-meta";
          meta.textContent = buildSessionMetaText(session, activeJob);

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

          if (session.on_phone) {
            const rowWrap = document.createElement("div");
            rowWrap.className = "session-row-bottom";
            const importBtn = document.createElement("button");
            importBtn.type = "button";
            importBtn.className = "btn on-phone-import-btn";
            importBtn.disabled = syncActive;
            importBtn.textContent = syncActive ? "Queued" : "Import";
            importBtn.setAttribute(
              "aria-label",
              `Import ${session.display_name || humanSessionTitle(session.session_id)} from phone`
            );
            importBtn.addEventListener("click", () => onImportPhone([session.session_id]));
            rowWrap.append(btn, importBtn);
            itemsWrap.appendChild(rowWrap);
          } else {
            itemsWrap.appendChild(btn);
          }
        }
        section.appendChild(itemsWrap);
      }

      frag.appendChild(section);
    }
    scroll.replaceChildren(frag);
  }

  return {
    focusSearch() {
      searchInput.focus();
      searchInput.select();
    },
    render,
  };
}
