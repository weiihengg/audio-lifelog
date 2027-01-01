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

export function formatTranscript(rawJson) {
  try {
    const doc = JSON.parse(rawJson);
    const segments = Array.isArray(doc?.segments) ? doc.segments : [];
    if (!segments.length) return "No speech was detected in this recording.";
    return segments
      .map((s) => {
        const start = typeof s.start === "number" ? formatTime(s.start) : "";
        const text = String(s.text ?? "").trim();
        return start ? `${start}  ${text}` : text;
      })
      .join("\n\n");
  } catch {
    return rawJson;
  }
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
