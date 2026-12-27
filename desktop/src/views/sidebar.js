import { NAV_ITEMS } from "../core/copy.js";
import { selectNavCounts } from "../core/store.js";
import { mountGlyphIndicator } from "../components/glyph_indicator.js";

function deriveMiniMode(state) {
  if (state.status?.receiver_error) return "error";
  const jobs = Array.from(state.inFlight.values());
  if (jobs.includes("summarizing")) return "extracting";
  if (jobs.includes("transcribing")) return "processing";
  if (state.sessions.some((s) => s.has_processing_error || s.has_extraction_error)) return "error";
  if (state.sessions.some((s) => s.stage === "Incoming")) return "incoming";
  return "listening";
}

function statusSummary(state) {
  if (state.status?.receiver_error) return { label: "Connection issue", sub: "Click to inspect" };
  const jobs = Array.from(state.inFlight.values());
  if (jobs.includes("summarizing")) return { label: "Writing notes…", sub: "Running local AI" };
  if (jobs.includes("transcribing")) return { label: "Transcribing…", sub: "Working locally" };
  const realIps = state.status?.addresses?.length ?? 0;
  return {
    label: state.status ? "Ready" : "Starting…",
    sub: realIps > 0 ? "Listening for your phone" : "Local import ready",
  };
}

export function mountSidebar(container, store, { onImport, onOpenSettings }) {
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
  const canvas = document.createElement("canvas");
  canvas.className = "glyph-mini-canvas";
  canvas.width = 56;
  canvas.height = 56;
  canvas.setAttribute("aria-hidden", "true");
  const copyWrap = document.createElement("div");
  copyWrap.className = "sidebar-status-copy";
  const stLabel = document.createElement("span");
  stLabel.className = "sidebar-status-label";
  const stSub = document.createElement("span");
  stSub.className = "sidebar-status-sub";
  copyWrap.append(stLabel, stSub);
  statusBtn.append(canvas, copyWrap);
  statusBtn.addEventListener("click", () => onOpenSettings("phone"));

  actions.append(importBtn, settingsBtn, statusBtn);
  container.replaceChildren(brand, nav, spacer, actions);

  mountGlyphIndicator(canvas, () => deriveMiniMode(store.getState()));

  return function render(state) {
    const counts = selectNavCounts(state.sessions);
    for (const [id, refs] of buttons.entries()) {
      const active = state.nav === id;
      refs.btn.classList.toggle("active", active);
      refs.btn.setAttribute("aria-current", active ? "page" : "false");
      const val = counts[id] ?? 0;
      refs.count.textContent = val > 0 ? String(val) : "";
    }
    const summary = statusSummary(state);
    if (stLabel.textContent !== summary.label) stLabel.textContent = summary.label;
    if (stSub.textContent !== summary.sub) stSub.textContent = summary.sub;
  };
}
