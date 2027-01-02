/**
 * Single owner of plain-English human copy across the Desktop Workstation.
 * Zero engineer jargon (no "Incoming/Processing/Archive", no "/v1", no "cert_sha256")
 * on primary surfaces; technical terms live strictly inside Connection details.
 */
export const NAV_ITEMS = [
  { id: "inbox", label: "Inbox", emptyTitle: "Your inbox is clear", emptyBody: "New recordings from your phone or imported audio files appear here." },
  { id: "notes", label: "All Notes", emptyTitle: "No notes yet", emptyBody: "Once a recording is transcribed, its summary and transcript live here." },
  { id: "retry", label: "Needs Retry", emptyTitle: "Nothing needs attention", emptyBody: "If transcription or note summarization fails, you can retry it here." },
];

export const AI_PRESETS = [
  { id: "omlx", label: "oMLX (Apple Silicon)", baseUrl: "http://127.0.0.1:8000/v1" },
  { id: "ollama", label: "Ollama", baseUrl: "http://127.0.0.1:11434/v1" },
  { id: "lmstudio", label: "LM Studio", baseUrl: "http://127.0.0.1:1234/v1" },
  { id: "custom", label: "Custom", baseUrl: "" },
];

export const WHISPER_PROFILES = [
  { value: "tiny", label: "Fast (smaller model)" },
  { value: "base", label: "Balanced (recommended)" },
  { value: "small", label: "Detailed (slower)" },
  { value: "medium", label: "Highest accuracy (slowest)" },
];

export function stageLabel(session) {
  if (session.has_processing_error) return "Transcription failed";
  if (session.has_extraction_error) return "Notes failed";
  if (session.has_hindsight_error) return "Sync failed";
  if (session.has_summary_txt) return "Notes ready";
  if (session.has_transcript) return "Transcribed";
  if (session.stage === "Processing") return "In progress";
  return "Ready to transcribe";
}

export function memoryStatusMeta(status) {
  if (status === "indexed") return { label: "Indexed", tone: "ok" };
  if (status === "pending") return { label: "Pending", tone: "amber" };
  if (status === "failed") return { label: "Sync failed", tone: "live" };
  return null;
}

export function sessionDotTone(session, activeJob) {
  if (activeJob) return "amber";
  if (session.has_processing_error || session.has_extraction_error || session.has_hindsight_error) {
    return "live";
  }
  if (session.has_summary_txt || session.has_transcript) return "ok";
  if (session.stage === "Processing") return "amber";
  return "";
}

export function humanSessionTitle(sessionId = "") {
  return String(sessionId)
    .replace(/^import_\d+_/, "")
    .replace(/[_-]+/g, " ")
    .trim() || "Untitled recording";
}

export function pluralize(count, singular, plural = `${singular}s`) {
  return `${count} ${count === 1 ? singular : plural}`;
}

export function formatBytes(bytes = 0) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function formatSpeedBps(speedBps = 0) {
  if (typeof speedBps !== "number" || !Number.isFinite(speedBps) || speedBps <= 0) return "";
  return `${formatBytes(speedBps)}/s`;
}

export function formatEtaSecs(etaSecs) {
  if (typeof etaSecs !== "number" || !Number.isFinite(etaSecs) || etaSecs < 0) return "";
  const whole = Math.ceil(etaSecs);
  if (whole === 0) return "Almost done";
  if (whole < 60) return `~${whole}s left`;
  const m = Math.floor(whole / 60);
  const s = whole % 60;
  return s > 0 ? `~${m}m ${s}s left` : `~${m}m left`;
}

export function syncBannerSummary(syncState) {
  if (!syncState || !syncState.state) {
    return null;
  }
  const cancelled = syncState.cancelled_count ?? 0;
  if (syncState.state === "idle") {
    if (cancelled > 0) {
      return {
        title: syncState.error || "Sync cancelled.",
        percent: 0,
        metricsText: `${pluralize(cancelled, "recording")} cancelled`,
        isActive: false,
        isCancelling: false,
        isCancelled: true,
        isError: false,
      };
    }
    return null;
  }
  const completed = syncState.completed_count ?? 0;
  const total = syncState.total_count ?? 0;
  const failed = syncState.failed_count ?? 0;
  const percent = Math.max(0, Math.min(100, Math.round(syncState.percent ?? 0)));
  let title = "Syncing from phone…";
  if (syncState.state === "waiting_for_phone") {
    title = "Waiting for your phone to send recordings…";
  } else if (syncState.state === "syncing") {
    title = "Importing recordings from your phone…";
  } else if (syncState.state === "cancelling") {
    title = "Cancelling sync…";
  } else if (syncState.state === "completed") {
    title = `Imported ${pluralize(completed, "recording")}.`;
  } else if (syncState.state === "partial") {
    title = syncState.error || `Imported ${completed} of ${total} recordings. ${pluralize(failed, "recording")} failed.`;
  } else if (syncState.state === "failed") {
    title = syncState.error || "Could not import recordings from your phone.";
  }

  const metrics = [];
  if (total > 0) {
    metrics.push(`${completed} of ${total}`);
  }
  if ((syncState.total_bytes ?? 0) > 0) {
    metrics.push(`${formatBytes(syncState.bytes_received ?? 0)} of ${formatBytes(syncState.total_bytes)}`);
  }
  const speed = formatSpeedBps(syncState.speed_bps);
  if (speed) metrics.push(speed);
  const eta = formatEtaSecs(syncState.eta_secs);
  if (eta) metrics.push(eta);

  return {
    title,
    percent,
    metricsText: metrics.join(" · "),
    isActive: syncState.state === "waiting_for_phone" || syncState.state === "syncing" || syncState.state === "cancelling",
    isCancelling: syncState.state === "cancelling",
    isError: syncState.state === "failed" || syncState.state === "partial",
  };
}

export function parseTranscriptSegments(rawJson) {
  try {
    const doc = JSON.parse(rawJson);
    if (!doc || typeof doc !== "object" || Array.isArray(doc) || !Array.isArray(doc.segments)) {
      return null;
    }
    const out = [];
    for (const s of doc.segments) {
      if (!s || typeof s !== "object") continue;
      const start = typeof s.start === "number" && Number.isFinite(s.start) && s.start >= 0
        ? s.start
        : null;
      const text = typeof s.text === "string" ? s.text.trim() : "";
      if (!text) continue;
      out.push({ start, label: start !== null ? formatTime(start) : "", text });
    }
    return out;
  } catch {
    return null;
  }
}

export function formatTranscript(rawJson) {
  const segments = parseTranscriptSegments(rawJson);
  if (!segments) return rawJson;
  if (!segments.length) return "No speech was detected in this recording.";
  return segments
    .map((s) => (s.label ? `${s.label}  ${s.text}` : s.text))
    .join("\n\n");
}

export function formatTime(seconds) {
  const whole = Math.max(0, Math.floor(seconds));
  const m = Math.floor(whole / 60);
  const s = whole % 60;
  return `${m}:${String(s).padStart(2, "0")}`;
}

export function detectPresetId(baseUrl = "") {
  const norm = String(baseUrl).trim().replace(/\/+$/, "").toLowerCase();
  if (norm === "http://127.0.0.1:8000/v1" || norm === "http://localhost:8000/v1") return "omlx";
  if (norm === "http://127.0.0.1:11434/v1" || norm === "http://localhost:11434/v1") return "ollama";
  if (norm === "http://127.0.0.1:1234/v1" || norm === "http://localhost:1234/v1") return "lmstudio";
  return "custom";
}

export function formatDurationMs(ms) {
  if (typeof ms !== "number" || !Number.isFinite(ms) || ms <= 0) return "";
  const totalSec = Math.round(ms / 1000);
  const h = Math.floor(totalSec / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  return `${m}:${String(s).padStart(2, "0")}`;
}

export function formatTimeOfDay(ms) {
  if (typeof ms !== "number" || !Number.isFinite(ms) || ms <= 0) return "";
  const d = new Date(ms);
  if (Number.isNaN(d.getTime())) return "";
  return d.toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit" });
}

function localDayKey(ms) {
  const d = new Date(ms);
  if (Number.isNaN(d.getTime())) return null;
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

export function extractRecordingTimestampMs(item) {
  if (item && typeof item.recorded_at_ms === "number" && Number.isFinite(item.recorded_at_ms) && item.recorded_at_ms > 0) {
    return item.recorded_at_ms;
  }
  const sid = String(item?.session_id ?? "");
  const importMatch = sid.match(/^import_(\d{9,13})_/);
  if (importMatch) {
    const raw = Number(importMatch[1]);
    if (Number.isFinite(raw) && raw > 0) {
      return raw < 10_000_000_000 ? raw * 1000 : raw;
    }
  }
  const isoDateMatch = sid.match(/(\d{4})-(\d{2})-(\d{2})/);
  if (isoDateMatch) {
    const parsed = new Date(Number(isoDateMatch[1]), Number(isoDateMatch[2]) - 1, Number(isoDateMatch[3]));
    if (!Number.isNaN(parsed.getTime())) return parsed.getTime();
  }
  const compactMatch = sid.match(/(?:^|_)(\d{4})(\d{2})(\d{2})(?:_|T|-|$)/);
  if (compactMatch) {
    const y = Number(compactMatch[1]);
    const mo = Number(compactMatch[2]);
    const da = Number(compactMatch[3]);
    if (y >= 2000 && y <= 2100 && mo >= 1 && mo <= 12 && da >= 1 && da <= 31) {
      const parsed = new Date(y, mo - 1, da);
      if (!Number.isNaN(parsed.getTime())) return parsed.getTime();
    }
  }
  return 0;
}

/**
 * Pure helper grouping recordings into ordered day buckets ("Today", "Yesterday", formatted date)
 * with accurate counts. Buckets are ordered newest-first; undated items appear last under "Earlier".
 */
export function groupRecordingsByDay(items = [], { now = Date.now() } = {}) {
  const nowDate = new Date(now);
  const todayStart = new Date(nowDate.getFullYear(), nowDate.getMonth(), nowDate.getDate());
  const todayKey = localDayKey(todayStart.getTime());
  const yesterdayStart = new Date(todayStart.getFullYear(), todayStart.getMonth(), todayStart.getDate() - 1);
  const yesterdayKey = localDayKey(yesterdayStart.getTime());

  const buckets = new Map();
  for (const item of items) {
    const ts = extractRecordingTimestampMs(item);
    const key = ts > 0 ? (localDayKey(ts) ?? "unknown") : "unknown";
    if (!buckets.has(key)) {
      let label = "Earlier";
      if (key === todayKey) {
        label = "Today";
      } else if (key === yesterdayKey) {
        label = "Yesterday";
      } else if (key !== "unknown") {
        const d = new Date(ts);
        label = d.toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
      }
      buckets.set(key, { key, label, items: [], _sortTs: ts });
    }
    const bucket = buckets.get(key);
    bucket.items.push({ item, _ts: ts });
    if (ts > bucket._sortTs) bucket._sortTs = ts;
  }

  return Array.from(buckets.values())
    .sort((a, b) => {
      if (a.key === "unknown" && b.key !== "unknown") return 1;
      if (b.key === "unknown" && a.key !== "unknown") return -1;
      return b.key.localeCompare(a.key);
    })
    .map((b) => {
      const sortedItems = b.items
        .sort((x, y) => y._ts - x._ts || String(y.item.session_id).localeCompare(String(x.item.session_id)))
        .map((x) => x.item);
      return {
        key: b.key,
        label: b.label,
        count: sortedItems.length,
        items: sortedItems,
      };
    });
}
