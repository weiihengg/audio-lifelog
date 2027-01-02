import { NAV_ITEMS } from "../core/copy.js";
import { selectNavCounts } from "../core/store.js";

const CONNECTED_WINDOW_MS = 2 * 60_000;

function formatRelativeAgo(ageMs) {
  const secs = Math.max(0, Math.floor(ageMs / 1000));
  if (secs < 45) return "just now";
  const mins = Math.floor(secs / 60);
  if (mins < 60) return `${Math.max(1, mins)}m ago`;
  const hours = Math.floor(mins / 60);
  if (hours < 24) return `${hours}h ago`;
  const days = Math.floor(hours / 24);
  return `${days}d ago`;
}

function statusSummary(state, nowMs) {
  const st = state.status;
  if (st?.receiver_error) {
    return { key: "error", glyph: "alert-mark", pulsing: false, label: "Connection issue", sub: "Click to inspect" };
  }
  if (!st) {
    return { key: "starting", glyph: "hollow-dot", pulsing: false, label: "Starting…", sub: "Initializing receiver" };
  }
  if ((st.active_uploads ?? 0) > 0) {
    return { key: "transferring", glyph: "pulse-ring", pulsing: true, label: "Receiving audio…", sub: "Transferring from phone" };
  }
  const jobs = Array.from(state.inFlight.values());
  if (jobs.includes("summarizing")) {
    return { key: "working", glyph: "active-dot", pulsing: true, label: "Writing notes…", sub: "Running local AI" };
  }
  if (jobs.includes("transcribing")) {
    return { key: "working", glyph: "active-dot", pulsing: true, label: "Transcribing…", sub: "Working locally" };
  }
  if (jobs.includes("indexing")) {
    return { key: "working", glyph: "active-dot", pulsing: true, label: "Indexing…", sub: "Saving to memory" };
  }
  const lastSeen = st.last_peer_seen_at_ms;
  if (typeof lastSeen === "number" && Number.isFinite(lastSeen) && lastSeen > 0) {
    const ageMs = Math.max(0, nowMs - lastSeen);
    const ago = formatRelativeAgo(ageMs);
    if (ageMs <= CONNECTED_WINDOW_MS) {
      const hasValidUpload = typeof st.last_upload_at_ms === "number"
        && Number.isFinite(st.last_upload_at_ms)
        && st.last_upload_at_ms > 0;
      const sub = hasValidUpload
        ? `Last upload ${formatRelativeAgo(Math.max(0, nowMs - st.last_upload_at_ms))}`
        : `Seen ${ago}`;
      return { key: "connected", glyph: "solid-ring", pulsing: false, label: "Phone connected", sub };
    }
    return { key: "offline", glyph: "slashed-ring", pulsing: false, label: "Phone offline", sub: `Last seen ${ago}` };
  }
  const realIps = st.addresses?.length ?? 0;
  return realIps > 0
    ? { key: "waiting", glyph: "dashed-ring", pulsing: false, label: "Waiting for phone", sub: "Pair in Settings" }
    : { key: "local", glyph: "local-square", pulsing: false, label: "Local mode", sub: "Local import ready" };
}

export function mountSidebar(container, store, { onImport, onOpenSettings, now = () => Date.now() }) {
  const brand = document.createElement("div");
  brand.className = "sidebar-brand";
  const title = document.createElement("h1");
  title.className = "sidebar-title";
  title.textContent = "Audio Lifelog";
  brand.appendChild(title);

  const nav = document.createElement("nav");
  nav.className = "nav-group";
  nav.setAttribute("aria-label", "Recordings");

  const buttons = new Map();
  for (const item of NAV_ITEMS) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "nav-item";
    const lbl = document.createElement("span");
    lbl.textContent = item.label;
    const count = document.createElement("span");
    count.className = "nav-count";
    btn.append(lbl, count);
    btn.addEventListener("click", () => {
      store.setState({ nav: item.id, selectedId: null });
    });
    nav.appendChild(btn);
    buttons.set(item.id, { btn, count });
  }

  const spacer = document.createElement("div");
  spacer.className = "sidebar-spacer";

  const actions = document.createElement("div");
  actions.className = "sidebar-actions";

  const importBtn = document.createElement("button");
  importBtn.type = "button";
  importBtn.className = "btn full";
  importBtn.textContent = "Import Audio…";
  importBtn.addEventListener("click", onImport);

  const settingsBtn = document.createElement("button");
  settingsBtn.type = "button";
  settingsBtn.className = "btn ghost full";
  settingsBtn.style.justifyContent = "space-between";
  const sLabel = document.createElement("span");
  sLabel.textContent = "Settings";
  const sHint = document.createElement("span");
  sHint.className = "nav-count";
  sHint.textContent = "⌘,";
  settingsBtn.append(sLabel, sHint);
  settingsBtn.addEventListener("click", () => onOpenSettings("phone"));

  const statusBtn = document.createElement("button");
  statusBtn.type = "button";
  statusBtn.className = "sidebar-status";
  statusBtn.setAttribute("aria-label", "Connection status — open settings");
  const statusGlyph = document.createElement("span");
  statusGlyph.className = "connection-glyph";
  statusGlyph.setAttribute("aria-hidden", "true");
  const copyWrap = document.createElement("span");
  copyWrap.className = "sidebar-status-copy";
  const stLabel = document.createElement("span");
  stLabel.className = "sidebar-status-label";
  const stSub = document.createElement("span");
  stSub.className = "sidebar-status-sub";
  copyWrap.append(stLabel, stSub);
  const chevron = document.createElement("span");
  chevron.className = "sidebar-status-chevron";
  chevron.setAttribute("aria-hidden", "true");
  chevron.textContent = "›";
  statusBtn.append(statusGlyph, copyWrap, chevron);
  statusBtn.addEventListener("click", () => onOpenSettings("phone"));

  const statusLive = document.createElement("span");
  statusLive.className = "sr-only";
  statusLive.setAttribute("role", "status");
  statusLive.setAttribute("aria-live", "polite");
  let lastAnnouncedKey = "";

  actions.append(importBtn, settingsBtn, statusBtn, statusLive);
  container.replaceChildren(brand, nav, spacer, actions);

  return function render(state) {
    const counts = selectNavCounts(state.sessions, state.phoneRecordings);
    for (const [id, refs] of buttons.entries()) {
      const active = state.nav === id;
      refs.btn.classList.toggle("active", active);
      refs.btn.setAttribute("aria-current", active ? "page" : "false");
      const val = counts[id] ?? 0;
      refs.count.textContent = val > 0 ? String(val) : "";
    }
    const summary = statusSummary(state, now());
    statusBtn.setAttribute("data-connection-state", summary.key);
    statusBtn.classList.toggle("is-pulsing", Boolean(summary.pulsing));
    statusBtn.setAttribute(
      "aria-label",
      `${summary.label}. ${summary.sub}. Open connection settings.`
    );
    statusGlyph.setAttribute("data-glyph", summary.glyph);
    statusGlyph.className = `connection-glyph is-${summary.glyph}`;
    if (stLabel.textContent !== summary.label) stLabel.textContent = summary.label;
    if (stSub.textContent !== summary.sub) stSub.textContent = summary.sub;
    if (summary.key !== lastAnnouncedKey) {
      lastAnnouncedKey = summary.key;
      statusLive.textContent = `${summary.label}. ${summary.sub}`;
    }
  };
}
