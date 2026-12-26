export function formatProbeStatus(probe) {
  if (!probe || !probe.reachable) {
    return "Unreachable";
  }
  const models = Array.isArray(probe.models) ? probe.models : [];
  const latency = typeof probe.latency_ms === "number" ? `${probe.latency_ms} ms` : "? ms";
  if (probe.models_endpoint_unsupported) {
    return `Reachable · ${latency} · /models unsupported`;
  }
  const countLabel = models.length === 1 ? "1 model" : `${models.length} models`;
  return `Reachable · ${latency} · ${countLabel}`;
}

export function formatSessionLabel(session) {
  const parts = [session.stage];
  if (session.has_transcript) {
    parts.push("Transcribed");
  }
  if (session.has_summary_txt) {
    parts.push("Summary .txt");
  }
  if (session.has_processing_error) {
    parts.push("Process error");
  }
  if (session.has_extraction_error) {
    parts.push("Extract error");
  }
  return `${session.session_id} (${parts.join(" · ")})`;
}

export function formatExtractionButtonLabel(session) {
  return session.has_summary_txt ? "Re-extract .txt" : "Extract .txt";
}

export function pluralize(count, singular, plural = `${singular}s`) {
  return `${count} ${count === 1 ? singular : plural}`;
}

export function filterSessions(sessions, { stage = "All", query = "" } = {}) {
  const needle = query.trim().toLowerCase();
  return (Array.isArray(sessions) ? sessions : []).filter((session) => {
    if (stage !== "All" && session.stage !== stage) return false;
    if (!needle) return true;
    return (
      session.session_id.toLowerCase().includes(needle) ||
      (session.error_preview ?? "").toLowerCase().includes(needle) ||
      (session.files ?? []).some((f) => f.filename.toLowerCase().includes(needle))
    );
  });
}

export function extractOrigin(rawUrl) {
  try {
    return new URL(rawUrl.trim()).origin.toLowerCase();
  } catch {
    return null;
  }
}

export function formatTranscriptJsonForDisplay(rawJson) {
  try {
    const doc = JSON.parse(rawJson);
    const segments = Array.isArray(doc?.segments) ? doc.segments : [];
    if (!segments.length) return "(No speech segments found)";
    return segments
      .map((s) => {
        const start = typeof s.start === "number" ? s.start.toFixed(1) : "?";
        const end = typeof s.end === "number" ? s.end.toFixed(1) : "?";
        const part = s.part ? ` [${s.part}]` : "";
        return `[${start}s → ${end}s]${part} ${(s.text ?? "").trim()}`;
      })
      .join("\n");
  } catch {
    return rawJson;
  }
}
