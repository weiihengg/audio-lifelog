import { syncBannerSummary } from "../core/copy.js";

/**
 * Persistent monochrome progress banner for phone sync/import (#132).
 * Lives outside the 3-pane views so it remains visible across navigation.
 */
export function mountSyncBanner(container, { onCancel, onDismiss }) {
  const row = document.createElement("div");
  row.className = "sync-banner-row";

  const statusWrap = document.createElement("div");
  statusWrap.className = "sync-banner-copy";
  statusWrap.setAttribute("role", "status");
  statusWrap.setAttribute("aria-live", "polite");
  const titleEl = document.createElement("span");
  titleEl.className = "sync-banner-title";
  const metricsEl = document.createElement("span");
  metricsEl.className = "sync-banner-metrics tabular";
  statusWrap.append(titleEl, metricsEl);

  const actionsWrap = document.createElement("div");
  actionsWrap.className = "sync-banner-actions";
  const percentEl = document.createElement("span");
  percentEl.className = "sync-banner-percent tabular";

  const cancelBtn = document.createElement("button");
  cancelBtn.type = "button";
  cancelBtn.className = "btn sync-banner-btn";
  cancelBtn.textContent = "Cancel";
  cancelBtn.addEventListener("click", () => onCancel?.());

  const dismissBtn = document.createElement("button");
  dismissBtn.type = "button";
  dismissBtn.className = "btn ghost sync-banner-btn";
  dismissBtn.textContent = "Dismiss";
  dismissBtn.addEventListener("click", () => onDismiss?.());

  actionsWrap.append(percentEl, cancelBtn, dismissBtn);
  row.append(statusWrap, actionsWrap);

  const track = document.createElement("div");
  track.className = "sync-progress-track";
  track.setAttribute("role", "progressbar");
  track.setAttribute("aria-live", "off");
  track.setAttribute("aria-label", "Phone sync progress");
  track.setAttribute("aria-valuemin", "0");
  track.setAttribute("aria-valuemax", "100");
  track.setAttribute("aria-valuenow", "0");

  const fill = document.createElement("div");
  fill.className = "sync-progress-fill";
  track.appendChild(fill);

  container.replaceChildren(row, track);

  return function render(state) {
    const sync = state.phoneSync;
    const summary = syncBannerSummary(sync);
    const dismissed =
      !summary?.isActive &&
      sync?.updated_at_ms &&
      state.phoneSyncDismissedAtMs >= sync.updated_at_ms;

    if (!summary || dismissed) {
      container.hidden = true;
      return;
    }

    container.hidden = false;
    container.classList.toggle("is-error", summary.isError);
    titleEl.textContent = summary.title;
    metricsEl.textContent = summary.metricsText;
    percentEl.hidden = Boolean(summary.isCancelled);
    percentEl.textContent = `${summary.percent}%`;

    track.hidden = Boolean(summary.isCancelled);
    track.setAttribute("aria-valuenow", String(summary.percent));
    track.setAttribute("aria-valuetext", `${summary.percent}% — ${summary.title}`);
    fill.style.width = `${summary.percent}%`;

    cancelBtn.hidden = !summary.isActive;
    cancelBtn.disabled = summary.isCancelling;
    cancelBtn.textContent = summary.isCancelling ? "Cancelling…" : "Cancel";
    dismissBtn.hidden = summary.isActive;
  };
}
