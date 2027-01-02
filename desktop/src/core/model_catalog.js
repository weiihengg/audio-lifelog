/**
 * Pure view-model helpers for the Settings → Transcription local model catalog.
 * Kept DOM-free so every formatting rule and state transition is unit-tested in Node.
 */

export function formatModelBytes(bytes = 0) {
  const n = Math.max(0, Number(bytes) || 0);
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KiB`;
  if (n < 1024 * 1024 * 1024) return `${(n / (1024 * 1024)).toFixed(0)} MiB`;
  return `${(n / (1024 * 1024 * 1024)).toFixed(2)} GiB`;
}

export function formatSpeed(bytesPerSec = 0) {
  const n = Math.max(0, Number(bytesPerSec) || 0);
  if (n <= 0) return "—";
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(0)} KB/s`;
  return `${(n / (1024 * 1024)).toFixed(1)} MB/s`;
}

export function formatEta(seconds) {
  if (seconds == null || !Number.isFinite(seconds) || seconds < 0) return "Calculating…";
  const whole = Math.ceil(seconds);
  if (whole < 60) return `${whole}s left`;
  const m = Math.floor(whole / 60);
  const s = whole % 60;
  return `${m}m ${s}s left`;
}

export function formatProgressSummary(entry) {
  const pct = Math.max(0, Math.min(100, Number(entry?.percent ?? 0)));
  const total = Number(entry?.spec?.total_bytes ?? 0);
  const done = Math.max(0, Math.min(total || Number.MAX_SAFE_INTEGER, Number(entry?.downloaded_bytes ?? 0)));
  if (entry?.state === "verifying") {
    return "Verifying SHA-256 checksum…";
  }
  return `${pct}% · ${formatModelBytes(done)} / ${formatModelBytes(total)} · ${formatSpeed(entry?.speed_bytes_per_sec)} · ${formatEta(entry?.eta_seconds)}`;
}

export function accuracyBarMeta(spec = {}) {
  const acc = Number(spec.accuracy_percent ?? 0);
  const wer = Number(spec.wer_percent ?? 0);
  const widthPercent = Math.max(0, Math.min(100, acc));
  const label = `${acc.toFixed(2)}% word accuracy (WER ${wer.toFixed(2)}%)`;
  const caption = `LibriSpeech clean (100% − WER) · ${spec.benchmark_source ?? "Published benchmark"}`;
  const caveat = spec.quantized_caveat || null;
  return { widthPercent, acc, wer, label, caption, caveat };
}

export function cardActionState(entry, activeDownloadModelId = null, options = {}) {
  const state = entry?.state ?? "not_downloaded";
  const otherDownloading =
    Boolean(activeDownloadModelId) && activeDownloadModelId !== entry?.spec?.id;
  const unverified = entry?.spec?.hashes_verified === false;
  const isTranscribing = Boolean(options?.isTranscribing);
  const deleteDisabled = isTranscribing;
  const deleteDisabledReason = isTranscribing
    ? "Cannot delete while a transcription job is active."
    : null;

  if (state === "downloading") {
    return {
      statusLabel: "Downloading",
      primaryAction: "cancel",
      primaryLabel: "Cancel",
      primaryDisabled: false,
      disabledReason: null,
      showDelete: false,
      deleteDisabled: false,
      deleteDisabledReason: null,
      showVerify: false,
      showProgress: true,
      isActiveState: false,
    };
  }
  if (state === "verifying") {
    return {
      statusLabel: "Verifying",
      primaryAction: null,
      primaryLabel: "Verifying…",
      primaryDisabled: true,
      disabledReason: null,
      showDelete: false,
      deleteDisabled: false,
      deleteDisabledReason: null,
      showVerify: false,
      showProgress: true,
      isActiveState: false,
    };
  }
  if (state === "downloaded") {
    const isActive = Boolean(entry?.is_selected);
    return {
      statusLabel: isActive ? "Active" : "Downloaded",
      primaryAction: isActive ? null : "select",
      primaryLabel: isActive ? null : "Use Model",
      primaryDisabled: false,
      disabledReason: null,
      showDelete: true,
      deleteDisabled,
      deleteDisabledReason,
      showVerify: true,
      showProgress: false,
      isActiveState: isActive,
    };
  }
  if (state === "failed") {
    return {
      statusLabel: "Failed",
      primaryAction: "download",
      primaryLabel: unverified ? "Checksum pending" : "Retry",
      primaryDisabled: otherDownloading || unverified,
      disabledReason: unverified
        ? "SHA-256 checksums are pending live verification (follow-up task required before enabling downloads)."
        : otherDownloading
          ? "Wait for the current download to finish."
          : null,
      showDelete: false,
      deleteDisabled: false,
      deleteDisabledReason: null,
      showVerify: false,
      showProgress: false,
      isActiveState: false,
    };
  }
  return {
    statusLabel: "Not downloaded",
    primaryAction: "download",
    primaryLabel: unverified ? "Checksum pending" : "Download",
    primaryDisabled: otherDownloading || unverified,
    disabledReason: unverified
      ? "SHA-256 checksums are pending live verification (follow-up task required before enabling downloads)."
      : otherDownloading
        ? "Another model is downloading. Only one download runs at a time."
        : null,
    showDelete: false,
    deleteDisabled: false,
    deleteDisabledReason: null,
    showVerify: false,
    showProgress: false,
    isActiveState: false,
  };
}

export function applyProgressEvent(snapshot, event) {
  if (!snapshot || !event || !Array.isArray(snapshot.models)) return snapshot;
  const models = snapshot.models.map((entry) => {
    if (entry.spec?.id !== event.model_id) return entry;
    return {
      ...entry,
      state: event.state,
      percent: event.percent ?? entry.percent,
      downloaded_bytes: event.downloaded_bytes ?? entry.downloaded_bytes,
      speed_bytes_per_sec: event.speed_bytes_per_sec ?? 0,
      eta_seconds: event.eta_seconds ?? null,
      error_code: event.error_code ?? null,
      error_message: event.error_message ?? null,
    };
  });
  let activeDownloadModelId = snapshot.active_download_model_id ?? null;
  if (event.state === "downloading" || event.state === "verifying") {
    activeDownloadModelId = event.model_id;
  } else if (activeDownloadModelId === event.model_id) {
    activeDownloadModelId = null;
  }
  return {
    ...snapshot,
    models,
    active_download_model_id: activeDownloadModelId,
  };
}
