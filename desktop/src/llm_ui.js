export function formatProbeStatus(probe) {
  if (!probe || !probe.reachable) {
    return "Unreachable";
  }
  const models = Array.isArray(probe.models) ? probe.models : [];
  const latency = typeof probe.latency_ms === "number" ? `${probe.latency_ms} ms` : "? ms";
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
  return `${session.session_id} (${parts.join(" · ")})`;
}

export function formatExtractionButtonLabel(session) {
  return session.has_summary_txt ? "Re-extract .txt" : "Extract .txt";
}
