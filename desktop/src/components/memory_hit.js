import {
  formatMetadataLine,
  formatOffsetTime,
  humanSessionTitle,
  integrityBadgeMeta,
  matchReasonLabel,
} from "../core/copy.js";

/** Renders a single Hindsight memory hit with provenance metadata and original audio jump action. */
export function renderMemoryHit(hit, selectedSessionId, onOpenAudio) {
  const card = document.createElement("div");
  const isSelected = Boolean(
    hit.matched_session_id && hit.matched_session_id === selectedSessionId
  );
  card.className = isSelected ? "memory-hit selected" : "memory-hit";

  const text = document.createElement("p");
  text.className = "memory-hit-text";
  text.textContent = hit.text;
  card.appendChild(text);

  const sourceTitle = hit.matched_session_id
    ? hit.session_metadata?.display_name || humanSessionTitle(hit.matched_session_id)
    : hit.original_audio?.session_id
    ? humanSessionTitle(hit.original_audio.session_id)
    : "";
  const metaLine = formatMetadataLine(hit.original_audio || hit.session_metadata);
  if (sourceTitle || metaLine) {
    const meta = document.createElement("div");
    meta.className = "memory-hit-meta tabular";
    meta.textContent = [sourceTitle, metaLine].filter(Boolean).join(" · ");
    card.appendChild(meta);
  }

  if (hit.metadata_error) {
    const warn = document.createElement("p");
    warn.className = "setting-hint memory-hit-warning";
    warn.setAttribute("role", "note");
    warn.textContent = "Local metadata file is unreadable — verify in Files.";
    card.appendChild(warn);
  }

  const footerRow = document.createElement("div");
  footerRow.className = "memory-hit-footer";

  const badges = document.createElement("div");
  badges.className = "memory-hit-badges";
  if (hit.original_audio) {
    const intMeta = integrityBadgeMeta(hit.original_audio.integrity);
    const pill = document.createElement("span");
    pill.className = intMeta.tone ? `status-pill is-${intMeta.tone}` : "status-pill";
    const dot = document.createElement("span");
    dot.className = intMeta.tone ? `status-dot ${intMeta.tone}` : "status-dot";
    dot.setAttribute("aria-hidden", "true");
    const lbl = document.createElement("span");
    lbl.textContent = intMeta.label;
    pill.append(dot, lbl);
    badges.appendChild(pill);
  }
  const reason = matchReasonLabel(hit.matched_by);
  if (reason) {
    const reasonEl = document.createElement("span");
    reasonEl.className = "setting-hint";
    reasonEl.textContent = reason;
    badges.appendChild(reasonEl);
  }
  footerRow.appendChild(badges);

  if (hit.original_audio?.available) {
    const playBtn = document.createElement("button");
    playBtn.type = "button";
    playBtn.className = "btn memory-open-audio-btn tabular";
    const offLabel = formatOffsetTime(hit.original_audio.part_offset_s);
    playBtn.textContent = offLabel ? `Play at ${offLabel}` : "Open Original Audio";
    playBtn.addEventListener("click", () => onOpenAudio(hit, "audio"));
    footerRow.appendChild(playBtn);
  } else if (hit.matched_session_id) {
    const openBtn = document.createElement("button");
    openBtn.type = "button";
    openBtn.className = "btn memory-open-notes-btn";
    openBtn.textContent = "Open Notes";
    openBtn.addEventListener("click", () => onOpenAudio(hit, "notes"));
    footerRow.appendChild(openBtn);
  } else if (hit.original_audio && !hit.original_audio.available) {
    const miss = document.createElement("span");
    miss.className = "setting-hint";
    miss.textContent = "Audio not on this computer";
    footerRow.appendChild(miss);
  }

  card.appendChild(footerRow);
  return card;
}
