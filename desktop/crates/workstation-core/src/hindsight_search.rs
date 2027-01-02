use crate::hindsight::{
    read_hindsight_status, validate_query_request, HindsightClient, HindsightConfig,
    HindsightError, HindsightQueryRequest, HindsightRawHit, MemoryProvider,
};
use crate::metadata::{
    compute_file_sha256_hex, hindsight_document_id_for, load_or_synthesize_audio_metadata,
    sanitize_session_tag_value, sanitize_tag_value, strip_control_and_cap, AudioMetadataRecord,
    AudioMetadataSummary, HINDSIGHT_DOC_ID_PREFIX, MAX_HASH_VERIFY_BYTES,
};
use crate::storage::{
    hint_from_phone_manifest, is_allowed_audio_filename, is_safe_segment, is_valid_sha256_hex,
    load_phone_manifest, resolve_session_file, STAGES,
};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap};
use std::fs;
use std::path::Path;

const SESSION_TAG_PREFIX: &str = "session:";
const NETWORK_TAG_PREFIX: &str = "network:";

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum HindsightSearchMode {
    Recall,
    Reflect,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct HindsightSearchRequest {
    pub query: String,
    #[serde(default = "default_mode")]
    pub mode: HindsightSearchMode,
    #[serde(default = "default_budget")]
    pub budget: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_tokens: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub network_filter: Option<String>,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session_id: Option<String>,
}

fn default_mode() -> HindsightSearchMode {
    HindsightSearchMode::Recall
}

fn default_budget() -> String {
    "mid".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ResolvedOriginalAudio {
    pub session_id: String,
    pub stage: String,
    pub filename: String,
    pub size_bytes: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sha256: Option<String>,
    /// `"verified"` | `"mismatch"` | `"unverified"` | `"missing"`
    pub integrity: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session_offset_s: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub part_offset_s: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub recorded_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub duration_s: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub network_name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub orientation_mode: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub codec: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub language: Option<String>,
    pub available: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ResolvedMemoryHit {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub id: Option<String>,
    pub text: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub fact_type: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub score: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub context: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub document_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub chunk_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub chunk_text: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub occurred_start: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub occurred_end: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mentioned_at: Option<String>,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub metadata: BTreeMap<String, String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub matched_session_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub matched_stage: Option<String>,
    /// `"session_id"` | `"document_id"` | `"context"` | `"tag"` | `"remote_id"` | `"audio_sha256"`
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub matched_by: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub original_audio: Option<ResolvedOriginalAudio>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session_metadata: Option<AudioMetadataSummary>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub metadata_error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct HindsightSearchResponse {
    pub mode: HindsightSearchMode,
    pub query: String,
    pub bank_id: String,
    pub latency_ms: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub answer: Option<String>,
    #[serde(default)]
    pub abstained: bool,
    pub results: Vec<ResolvedMemoryHit>,
}

#[derive(Debug, Clone)]
struct LocalSessionEntry {
    stage: String,
    metadata: AudioMetadataRecord,
}

#[derive(Debug, Default)]
pub struct LocalAudioIndex {
    by_session_id: HashMap<String, LocalSessionEntry>,
    by_session_tag: HashMap<String, String>,
    by_document_id: HashMap<String, String>,
    by_remote_id: HashMap<String, String>,
    by_audio_sha256: HashMap<String, (String, String)>,
    metadata_errors: HashMap<String, (String, String)>,
}

impl LocalAudioIndex {
    pub fn build(root: &Path) -> Self {
        let mut idx = Self::default();
        let manifest = load_phone_manifest(root).ok();
        // Scan Archive first so processed sessions win over any stale Incoming duplicates.
        for stage in ["Archive", "Processing", "Incoming"] {
            debug_assert!(STAGES.contains(&stage));
            let stage_dir = root.join(stage);
            let Ok(stage_meta) = fs::symlink_metadata(&stage_dir) else {
                continue;
            };
            if !stage_meta.file_type().is_dir() || stage_meta.file_type().is_symlink() {
                continue;
            }
            let Ok(entries) = fs::read_dir(&stage_dir) else {
                continue;
            };
            let mut dirs: Vec<(String, std::path::PathBuf)> = entries
                .flatten()
                .filter_map(|entry| {
                    let ft = entry.file_type().ok()?;
                    if !ft.is_dir() || ft.is_symlink() {
                        return None;
                    }
                    let sid = entry.file_name().to_str()?.to_string();
                    is_safe_segment(&sid).then_some((sid, entry.path()))
                })
                .collect();
            dirs.sort_by(|a, b| a.0.cmp(&b.0));

            for (session_id, session_dir) in dirs {
                if idx.by_session_id.contains_key(&session_id)
                    || idx.metadata_errors.contains_key(&session_id)
                {
                    continue;
                }
                let phone_hint = manifest
                    .as_ref()
                    .and_then(|m| hint_from_phone_manifest(m, &session_id, None));
                let metadata = match load_or_synthesize_audio_metadata(
                    &session_dir,
                    &session_id,
                    phone_hint.as_ref(),
                ) {
                    Ok(m) => m,
                    Err(err) => {
                        idx.metadata_errors
                            .insert(session_id.clone(), (stage.to_string(), err));
                        continue;
                    }
                };
                let hs_status = read_hindsight_status(&session_dir).ok().flatten();

                let det_doc_id = hindsight_document_id_for(&session_id);
                idx.by_document_id.insert(det_doc_id, session_id.clone());
                if !metadata.hindsight_document_id.is_empty() {
                    idx.by_document_id
                        .insert(metadata.hindsight_document_id.clone(), session_id.clone());
                }
                if let Some(norm_tag) = sanitize_session_tag_value(&session_id) {
                    idx.by_session_tag
                        .entry(norm_tag)
                        .or_insert_with(|| session_id.clone());
                }

                let mut hindsight_audio_sha256 = None;
                let mut hindsight_primary_file = None;
                if let Some(st) = hs_status {
                    if let Some(doc_id) = st.document_id.filter(|s| !s.trim().is_empty()) {
                        idx.by_document_id.insert(doc_id, session_id.clone());
                    }
                    if let Some(remote_id) = st.remote_id.filter(|s| !s.trim().is_empty()) {
                        idx.by_remote_id.insert(remote_id, session_id.clone());
                    }
                    hindsight_audio_sha256 = st.audio_sha256;
                    hindsight_primary_file = st.primary_audio_file;
                }

                for af in &metadata.audio_files {
                    if let Some(ref sha) = af.sha256 {
                        idx.by_audio_sha256
                            .entry(sha.to_ascii_lowercase())
                            .or_insert_with(|| (session_id.clone(), af.filename.clone()));
                    }
                }
                if let (Some(ref sha), Some(ref fname)) =
                    (&hindsight_audio_sha256, &hindsight_primary_file)
                {
                    if is_safe_segment(fname) && is_allowed_audio_filename(fname) {
                        idx.by_audio_sha256
                            .entry(sha.to_ascii_lowercase())
                            .or_insert_with(|| (session_id.clone(), fname.clone()));
                    }
                }

                idx.by_session_id.insert(
                    session_id,
                    LocalSessionEntry {
                        stage: stage.to_string(),
                        metadata,
                    },
                );
            }
        }
        idx
    }
}

fn parse_clock_token(token: &str) -> Option<f64> {
    let parts: Vec<&str> = token.split(':').collect();
    match parts.as_slice() {
        [mm, ss] => {
            if ss.len() != 2
                || mm.is_empty()
                || mm.len() > 3
                || !mm.bytes().all(|b| b.is_ascii_digit())
                || !ss.bytes().all(|b| b.is_ascii_digit())
            {
                return None;
            }
            let m: u64 = mm.parse().ok()?;
            let s: u64 = ss.parse().ok()?;
            if s > 59 {
                return None;
            }
            Some((m * 60 + s) as f64)
        }
        [hh, mm, ss] => {
            if mm.len() != 2
                || ss.len() != 2
                || hh.is_empty()
                || hh.len() > 2
                || !hh.bytes().all(|b| b.is_ascii_digit())
                || !mm.bytes().all(|b| b.is_ascii_digit())
                || !ss.bytes().all(|b| b.is_ascii_digit())
            {
                return None;
            }
            let h: u64 = hh.parse().ok()?;
            let m: u64 = mm.parse().ok()?;
            let s: u64 = ss.parse().ok()?;
            if m > 59 || s > 59 {
                return None;
            }
            Some((h * 3600 + m * 60 + s) as f64)
        }
        _ => None,
    }
}

/// Extracts the first bracketed timestamp (`[MM:SS]` or `[HH:MM:SS]`) and optional audio part tag (`[part_001.opus]`).
/// Handles unclosed `[` brackets without swallowing subsequent valid tokens.
pub fn extract_timestamp_and_part_hint(text: &str) -> (Option<f64>, Option<String>) {
    let mut offset_s: Option<f64> = None;
    let mut part_filename: Option<String> = None;

    let mut rest = text;
    while let Some(open) = rest.find('[') {
        let after_open = &rest[open + 1..];
        let Some(close) = after_open.find(']') else {
            break;
        };
        // If another '[' appears before ']', advance past the unclosed '[' so we don't swallow valid tokens.
        if let Some(nested) = after_open[..close].find('[') {
            rest = &after_open[nested..];
            continue;
        }
        let token = after_open[..close].trim();
        if offset_s.is_none() {
            if let Some(secs) = parse_clock_token(token) {
                offset_s = Some(secs);
            }
        }
        if part_filename.is_none() && is_safe_segment(token) && is_allowed_audio_filename(token) {
            part_filename = Some(token.to_string());
        }
        if offset_s.is_some() && part_filename.is_some() {
            break;
        }
        rest = &after_open[close + 1..];
    }
    (offset_s, part_filename)
}

enum ParsedHashes {
    Empty,
    Valid(HashMap<String, String>),
    Malformed,
}

fn parse_expected_hashes_map(raw: Option<&String>) -> ParsedHashes {
    let Some(json) = raw.map(|s| s.trim()).filter(|s| !s.is_empty()) else {
        return ParsedHashes::Empty;
    };
    let Ok(parsed) = serde_json::from_str::<HashMap<String, String>>(json) else {
        return ParsedHashes::Malformed;
    };
    let mut out = HashMap::new();
    for (k, v) in parsed {
        let norm = v.trim().to_ascii_lowercase();
        if !is_valid_sha256_hex(&norm) {
            return ParsedHashes::Malformed;
        }
        out.insert(k, norm);
    }
    ParsedHashes::Valid(out)
}

fn parse_part_offsets_map(raw: Option<&String>) -> HashMap<String, f64> {
    let Some(json) = raw.map(|s| s.trim()).filter(|s| !s.is_empty()) else {
        return HashMap::new();
    };
    let Ok(parsed) = serde_json::from_str::<HashMap<String, f64>>(json) else {
        return HashMap::new();
    };
    parsed
        .into_iter()
        .filter(|(_, v)| v.is_finite() && *v >= 0.0)
        .collect()
}

fn sanitize_remote_opt(raw: Option<&String>, max_chars: usize) -> Option<String> {
    let cleaned = strip_control_and_cap(raw?, max_chars);
    (!cleaned.is_empty()).then_some(cleaned)
}

fn match_local_session<'a>(
    index: &'a LocalAudioIndex,
    hit: &HindsightRawHit,
) -> Option<(&'a str, &'a LocalSessionEntry, &'static str, Option<String>)> {
    if let Some(sid) = hit.metadata.get("session_id").map(|s| s.trim()) {
        if is_safe_segment(sid) {
            if let Some((key, entry)) = index.by_session_id.get_key_value(sid) {
                return Some((key.as_str(), entry, "session_id", None));
            }
        }
    }
    if let Some(doc_id) = hit.document_id.as_deref().map(str::trim) {
        if let Some(sid) = index.by_document_id.get(doc_id) {
            if let Some((key, entry)) = index.by_session_id.get_key_value(sid) {
                return Some((key.as_str(), entry, "document_id", None));
            }
        }
        if let Some(stripped) = doc_id.strip_prefix(HINDSIGHT_DOC_ID_PREFIX) {
            if is_safe_segment(stripped) {
                if let Some((key, entry)) = index.by_session_id.get_key_value(stripped) {
                    return Some((key.as_str(), entry, "document_id", None));
                }
            }
        }
    }
    if let Some(ctx) = hit.context.as_deref().map(str::trim) {
        if let Some(stripped) = ctx.strip_prefix(HINDSIGHT_DOC_ID_PREFIX) {
            if is_safe_segment(stripped) {
                if let Some((key, entry)) = index.by_session_id.get_key_value(stripped) {
                    return Some((key.as_str(), entry, "context", None));
                }
            }
        }
    }
    for tag in &hit.tags {
        if let Some(stripped) = tag.trim().strip_prefix(SESSION_TAG_PREFIX) {
            if is_safe_segment(stripped) {
                if let Some((key, entry)) = index.by_session_id.get_key_value(stripped) {
                    return Some((key.as_str(), entry, "tag", None));
                }
            }
            if let Some(norm) = sanitize_session_tag_value(stripped) {
                if let Some(sid) = index.by_session_tag.get(&norm) {
                    if let Some((key, entry)) = index.by_session_id.get_key_value(sid) {
                        return Some((key.as_str(), entry, "tag", None));
                    }
                }
            }
        }
    }
    if let Some(rid) = hit.id.as_deref().map(str::trim) {
        if let Some(sid) = index.by_remote_id.get(rid) {
            if let Some((key, entry)) = index.by_session_id.get_key_value(sid) {
                return Some((key.as_str(), entry, "remote_id", None));
            }
        }
    }
    if let Some(sha) = hit
        .metadata
        .get("audio_sha256")
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| is_valid_sha256_hex(s))
    {
        if let Some((sid, fname)) = index.by_audio_sha256.get(&sha) {
            if let Some((key, entry)) = index.by_session_id.get_key_value(sid) {
                return Some((key.as_str(), entry, "audio_sha256", Some(fname.clone())));
            }
        }
    }
    if let ParsedHashes::Valid(map) = parse_expected_hashes_map(hit.metadata.get("audio_hashes")) {
        let mut hashes: Vec<&String> = map.values().collect();
        hashes.sort();
        for sha in hashes {
            if let Some((sid, fname)) = index.by_audio_sha256.get(sha) {
                if let Some((key, entry)) = index.by_session_id.get_key_value(sid) {
                    return Some((key.as_str(), entry, "audio_sha256", Some(fname.clone())));
                }
            }
        }
    }
    None
}

fn find_corrupt_metadata_error<'a>(
    index: &'a LocalAudioIndex,
    hit: &HindsightRawHit,
) -> Option<(&'a str, &'a str, &'a str)> {
    let mut candidates: Vec<&str> = Vec::new();
    if let Some(sid) = hit.metadata.get("session_id").map(|s| s.trim()) {
        candidates.push(sid);
    }
    if let Some(stripped) = hit
        .document_id
        .as_deref()
        .and_then(|d| d.trim().strip_prefix(HINDSIGHT_DOC_ID_PREFIX))
    {
        candidates.push(stripped);
    }
    if let Some(stripped) = hit
        .context
        .as_deref()
        .and_then(|c| c.trim().strip_prefix(HINDSIGHT_DOC_ID_PREFIX))
    {
        candidates.push(stripped);
    }
    for sid in candidates {
        if is_safe_segment(sid) {
            if let Some((key, (stage, err))) = index.metadata_errors.get_key_value(sid) {
                return Some((key.as_str(), stage.as_str(), err.as_str()));
            }
        }
    }
    None
}

fn verify_remote_attested_integrity(
    root: &Path,
    session_id: &str,
    filename: &str,
    remote_expected_sha: Option<&str>,
    hashes_malformed: bool,
    sha_cache: &mut HashMap<(String, String), Option<String>>,
) -> (bool, u64, String, Option<String>) {
    let Some((_, disk_path)) = resolve_session_file(root, session_id, filename) else {
        return (
            false,
            0,
            "missing".to_string(),
            remote_expected_sha
                .filter(|s| is_valid_sha256_hex(s))
                .map(str::to_string),
        );
    };
    let size_bytes = fs::metadata(&disk_path).map(|m| m.len()).unwrap_or(0);
    if hashes_malformed {
        return (true, size_bytes, "mismatch".to_string(), None);
    }
    let Some(expected) = remote_expected_sha
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty())
    else {
        return (true, size_bytes, "unverified".to_string(), None);
    };
    if !is_valid_sha256_hex(&expected) {
        return (true, size_bytes, "mismatch".to_string(), Some(expected));
    }
    if size_bytes > MAX_HASH_VERIFY_BYTES {
        return (true, size_bytes, "unverified".to_string(), Some(expected));
    }
    let cache_key = (session_id.to_string(), filename.to_string());
    let actual_opt = if let Some(cached) = sha_cache.get(&cache_key) {
        cached.clone()
    } else {
        let computed = compute_file_sha256_hex(&disk_path).ok();
        sha_cache.insert(cache_key, computed.clone());
        computed
    };
    match actual_opt {
        Some(actual) if actual.eq_ignore_ascii_case(&expected) => {
            (true, size_bytes, "verified".to_string(), Some(expected))
        }
        Some(_) => (true, size_bytes, "mismatch".to_string(), Some(expected)),
        None => (true, size_bytes, "unverified".to_string(), Some(expected)),
    }
}

pub fn resolve_hit_to_original_audio(
    root: &Path,
    index: &LocalAudioIndex,
    hit: HindsightRawHit,
    sha_cache: &mut HashMap<(String, String), Option<String>>,
) -> ResolvedMemoryHit {
    // Never mix a timestamp from hit.text with a part tag from a different chunk_text segment.
    let (session_offset_s, part_hint) = {
        let (t1, p1) = extract_timestamp_and_part_hint(&hit.text);
        if t1.is_some() || p1.is_some() {
            (t1, p1)
        } else {
            hit.chunk_text
                .as_deref()
                .map(extract_timestamp_and_part_hint)
                .unwrap_or((None, None))
        }
    };

    let matched = match_local_session(index, &hit);
    let Some((session_id, entry, matched_by, sha_matched_file)) = matched else {
        if let Some((sid, stage, err)) = find_corrupt_metadata_error(index, &hit) {
            let fallback_file = hit
                .metadata
                .get("primary_audio_file")
                .filter(|f| is_safe_segment(f) && is_allowed_audio_filename(f))
                .cloned();
            let original_audio = fallback_file.map(|fname| {
                let (available, size_bytes, integrity, sha256) = verify_remote_attested_integrity(
                    root,
                    sid,
                    &fname,
                    hit.metadata.get("audio_sha256").map(String::as_str),
                    false,
                    sha_cache,
                );
                ResolvedOriginalAudio {
                    session_id: sid.to_string(),
                    stage: stage.to_string(),
                    filename: fname,
                    size_bytes,
                    sha256,
                    integrity,
                    session_offset_s,
                    part_offset_s: session_offset_s,
                    recorded_at: sanitize_remote_opt(hit.metadata.get("recorded_at"), 64),
                    duration_s: hit
                        .metadata
                        .get("duration_s")
                        .and_then(|s| s.parse::<f64>().ok())
                        .filter(|d| d.is_finite() && *d >= 0.0),
                    network_name: sanitize_remote_opt(hit.metadata.get("network_name"), 128),
                    orientation_mode: sanitize_remote_opt(hit.metadata.get("orientation_mode"), 64),
                    codec: sanitize_remote_opt(hit.metadata.get("codec"), 32),
                    language: sanitize_remote_opt(hit.metadata.get("language"), 32),
                    available,
                }
            });
            return ResolvedMemoryHit {
                id: hit.id,
                text: hit.text,
                fact_type: hit.fact_type,
                score: hit.score,
                context: hit.context,
                document_id: hit.document_id,
                chunk_id: hit.chunk_id,
                chunk_text: hit.chunk_text,
                occurred_start: hit.occurred_start,
                occurred_end: hit.occurred_end,
                mentioned_at: hit.mentioned_at,
                tags: hit.tags,
                metadata: hit.metadata,
                matched_session_id: Some(sid.to_string()),
                matched_stage: Some(stage.to_string()),
                matched_by: Some("session_id".to_string()),
                original_audio,
                session_metadata: None,
                metadata_error: Some(err.to_string()),
            };
        }

        // Honest "missing locally" pointer if Hindsight carried audio metadata.
        let fallback_sid = hit
            .metadata
            .get("session_id")
            .cloned()
            .or_else(|| {
                hit.document_id
                    .as_deref()
                    .and_then(|d| d.strip_prefix(HINDSIGHT_DOC_ID_PREFIX))
                    .map(str::to_string)
            })
            .filter(|s| is_safe_segment(s));
        let fallback_file = hit
            .metadata
            .get("primary_audio_file")
            .filter(|f| is_safe_segment(f) && is_allowed_audio_filename(f))
            .cloned();
        let fallback_sha = hit
            .metadata
            .get("audio_sha256")
            .map(|s| s.trim().to_ascii_lowercase())
            .filter(|s| is_valid_sha256_hex(s));
        let original_audio = match (fallback_sid, fallback_file) {
            (Some(sid), Some(fname)) => Some(ResolvedOriginalAudio {
                session_id: sid,
                stage: "Missing".to_string(),
                filename: fname,
                size_bytes: 0,
                sha256: fallback_sha,
                integrity: "missing".to_string(),
                session_offset_s,
                part_offset_s: session_offset_s,
                recorded_at: sanitize_remote_opt(hit.metadata.get("recorded_at"), 64),
                duration_s: hit
                    .metadata
                    .get("duration_s")
                    .and_then(|s| s.parse::<f64>().ok())
                    .filter(|d| d.is_finite() && *d >= 0.0),
                network_name: sanitize_remote_opt(hit.metadata.get("network_name"), 128),
                orientation_mode: sanitize_remote_opt(hit.metadata.get("orientation_mode"), 64),
                codec: sanitize_remote_opt(hit.metadata.get("codec"), 32),
                language: sanitize_remote_opt(hit.metadata.get("language"), 32),
                available: false,
            }),
            _ => None,
        };
        return ResolvedMemoryHit {
            id: hit.id,
            text: hit.text,
            fact_type: hit.fact_type,
            score: hit.score,
            context: hit.context,
            document_id: hit.document_id,
            chunk_id: hit.chunk_id,
            chunk_text: hit.chunk_text,
            occurred_start: hit.occurred_start,
            occurred_end: hit.occurred_end,
            mentioned_at: hit.mentioned_at,
            tags: hit.tags,
            metadata: hit.metadata,
            matched_session_id: None,
            matched_stage: None,
            matched_by: None,
            original_audio,
            session_metadata: None,
            metadata_error: None,
        };
    };

    let meta = &entry.metadata;
    let remote_offsets = parse_part_offsets_map(hit.metadata.get("part_offsets_s"));
    let local_offset_for = |fname: &str, start_opt: Option<f64>| -> Option<f64> {
        let off = session_offset_s?;
        let start = start_opt.or_else(|| remote_offsets.get(fname).copied());
        Some(match start {
            Some(s) if off >= s => ((off - s) * 1000.0).round() / 1000.0,
            _ => off,
        })
    };

    let resolved_part = part_hint
        .as_deref()
        .filter(|p| is_safe_segment(p) && is_allowed_audio_filename(p))
        .and_then(|p| meta.audio_files.iter().find(|f| f.filename == p))
        .map(|f| (f, local_offset_for(&f.filename, f.start_offset_s)))
        .or_else(|| {
            // For standalone single-part re-imports matched by SHA-256, apply remote part offset.
            if meta.audio_files.len() == 1 {
                let f = &meta.audio_files[0];
                return Some((f, local_offset_for(&f.filename, None)));
            }
            if session_offset_s.is_some() {
                meta.resolve_audio_for_offset(session_offset_s)
            } else {
                sha_matched_file
                    .as_deref()
                    .and_then(|p| meta.audio_files.iter().find(|f| f.filename == p))
                    .map(|f| (f, None))
                    .or_else(|| meta.resolve_audio_for_offset(None))
            }
        });

    let (remote_hashes_map, hashes_malformed) = match parse_expected_hashes_map(hit.metadata.get("audio_hashes")) {
        ParsedHashes::Empty => (HashMap::new(), false),
        ParsedHashes::Valid(m) => (m, false),
        ParsedHashes::Malformed => (HashMap::new(), true),
    };

    let original_audio = if let Some((file_meta, part_offset_s)) = resolved_part {
        let remote_primary_matches = hit
            .metadata
            .get("primary_audio_file")
            .map(String::as_str)
            .is_some_and(|p| p == file_meta.filename)
            || (!hit.metadata.contains_key("primary_audio_file")
                && meta.primary_audio_file.as_deref() == Some(file_meta.filename.as_str()));
        let remote_expected_sha = remote_hashes_map
            .get(&file_meta.filename)
            .map(String::as_str)
            .or_else(|| {
                if remote_primary_matches || sha_matched_file.as_deref() == Some(file_meta.filename.as_str()) {
                    hit.metadata.get("audio_sha256").map(String::as_str)
                } else {
                    None
                }
            });
        let (available, size_bytes, integrity, sha256) = verify_remote_attested_integrity(
            root,
            session_id,
            &file_meta.filename,
            remote_expected_sha,
            hashes_malformed,
            sha_cache,
        );
        Some(ResolvedOriginalAudio {
            session_id: session_id.to_string(),
            stage: entry.stage.clone(),
            filename: file_meta.filename.clone(),
            size_bytes: if available { size_bytes } else { 0 },
            sha256,
            integrity,
            session_offset_s,
            part_offset_s,
            recorded_at: file_meta
                .started_at
                .clone()
                .or_else(|| meta.recorded_at.clone()),
            duration_s: file_meta.duration_s.or(meta.total_duration_s),
            network_name: file_meta
                .network_name
                .clone()
                .or_else(|| meta.network_name.clone()),
            orientation_mode: file_meta
                .orientation_mode
                .clone()
                .or_else(|| meta.orientation_mode.clone()),
            codec: file_meta.codec.clone().or_else(|| meta.codec.clone()),
            language: meta.language.clone(),
            available,
        })
    } else if let Some(remote_fname) = hit
        .metadata
        .get("primary_audio_file")
        .filter(|f| is_safe_segment(f) && is_allowed_audio_filename(f))
    {
        let remote_expected_sha = remote_hashes_map
            .get(remote_fname)
            .map(String::as_str)
            .or_else(|| hit.metadata.get("audio_sha256").map(String::as_str));
        let (available, size_bytes, integrity, sha256) = verify_remote_attested_integrity(
            root,
            session_id,
            remote_fname,
            remote_expected_sha,
            hashes_malformed,
            sha_cache,
        );
        Some(ResolvedOriginalAudio {
            session_id: session_id.to_string(),
            stage: entry.stage.clone(),
            filename: remote_fname.clone(),
            size_bytes: if available { size_bytes } else { 0 },
            sha256,
            integrity,
            session_offset_s,
            part_offset_s: session_offset_s,
            recorded_at: meta.recorded_at.clone(),
            duration_s: meta.total_duration_s,
            network_name: meta.network_name.clone(),
            orientation_mode: meta.orientation_mode.clone(),
            codec: meta.codec.clone(),
            language: meta.language.clone(),
            available,
        })
    } else {
        None
    };

    ResolvedMemoryHit {
        id: hit.id,
        text: hit.text,
        fact_type: hit.fact_type,
        score: hit.score,
        context: hit.context,
        document_id: hit.document_id,
        chunk_id: hit.chunk_id,
        chunk_text: hit.chunk_text,
        occurred_start: hit.occurred_start,
        occurred_end: hit.occurred_end,
        mentioned_at: hit.mentioned_at,
        tags: hit.tags,
        metadata: hit.metadata,
        matched_session_id: Some(session_id.to_string()),
        matched_stage: Some(entry.stage.clone()),
        matched_by: Some(matched_by.to_string()),
        original_audio,
        session_metadata: Some(meta.to_summary()),
        metadata_error: None,
    }
}

fn build_provider_query(req: &HindsightSearchRequest) -> Result<HindsightQueryRequest, HindsightError> {
    let mut tags = Vec::new();
    // Push mandatory scope tags FIRST so they can never be dropped by tag count limits.
    if let Some(raw_net) = req.network_filter.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        let net = sanitize_tag_value(raw_net).ok_or_else(|| {
            HindsightError::InvalidConfig(
                "Location / Wi-Fi filter must contain letters or numbers".to_string(),
            )
        })?;
        tags.push(format!("{NETWORK_TAG_PREFIX}{net}"));
    }
    if let Some(sid) = req.session_id.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        if !is_safe_segment(sid) {
            return Err(HindsightError::InvalidConfig(
                "Invalid session filter ID".to_string(),
            ));
        }
        if let Some(norm) = sanitize_session_tag_value(sid) {
            tags.push(format!("{SESSION_TAG_PREFIX}{norm}"));
        }
    }
    tags.extend(req.tags.iter().cloned());
    validate_query_request(&HindsightQueryRequest {
        query: req.query.clone(),
        budget: req.budget.clone(),
        max_tokens: req.max_tokens,
        tags,
    })
}

/// Runs a Hindsight `recall` or `reflect` query via any `MemoryProvider` seam and resolves every hit
/// back to its local original audio file, timestamp offset, metadata, and SHA-256 integrity status.
pub async fn query_hindsight_with_provider(
    root: &Path,
    bank_id: &str,
    provider: &impl MemoryProvider,
    req: &HindsightSearchRequest,
) -> Result<HindsightSearchResponse, HindsightError> {
    let normalized = build_provider_query(req)?;
    let root_owned = root.to_path_buf();

    match req.mode {
        HindsightSearchMode::Recall => {
            let res = provider.recall(&normalized).await?;
            let results = tokio::task::spawn_blocking(move || {
                let index = LocalAudioIndex::build(&root_owned);
                let mut sha_cache: HashMap<(String, String), Option<String>> = HashMap::new();
                res.results
                    .into_iter()
                    .map(|hit| resolve_hit_to_original_audio(&root_owned, &index, hit, &mut sha_cache))
                    .collect()
            })
            .await
            .map_err(|e| HindsightError::Io(format!("Audio resolution task failed: {e}")))?;
            Ok(HindsightSearchResponse {
                mode: HindsightSearchMode::Recall,
                query: normalized.query,
                bank_id: bank_id.to_string(),
                latency_ms: res.latency_ms,
                answer: None,
                abstained: false,
                results,
            })
        }
        HindsightSearchMode::Reflect => {
            let res = provider.reflect(&normalized).await?;
            let results = tokio::task::spawn_blocking(move || {
                let index = LocalAudioIndex::build(&root_owned);
                let mut sha_cache: HashMap<(String, String), Option<String>> = HashMap::new();
                res.cited_memories
                    .into_iter()
                    .map(|hit| resolve_hit_to_original_audio(&root_owned, &index, hit, &mut sha_cache))
                    .collect()
            })
            .await
            .map_err(|e| HindsightError::Io(format!("Audio resolution task failed: {e}")))?;
            Ok(HindsightSearchResponse {
                mode: HindsightSearchMode::Reflect,
                query: normalized.query,
                bank_id: bank_id.to_string(),
                latency_ms: res.latency_ms,
                answer: (!res.answer.is_empty()).then_some(res.answer),
                abstained: res.abstained,
                results,
            })
        }
    }
}

pub async fn query_hindsight_memories(
    root: &Path,
    config: &HindsightConfig,
    req: &HindsightSearchRequest,
) -> Result<HindsightSearchResponse, HindsightError> {
    if !config.enabled {
        return Err(HindsightError::NotEnabled);
    }
    let client = HindsightClient::new(config)?;
    query_hindsight_with_provider(root, &config.bank_id, &client, req).await
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::hindsight::{
        extract_session_memory, HindsightHealth, HindsightRecallResult, HindsightReflectResult,
        RetainReceipt, SessionMemoryDoc,
    };
    use crate::metadata::{compute_file_sha256_hex, persist_audio_metadata, UploadedFileHint};
    use tempfile::TempDir;

    struct FakeProvider {
        recall_hits: Vec<HindsightRawHit>,
        reflect_answer: String,
        reflect_hits: Vec<HindsightRawHit>,
    }

    impl MemoryProvider for FakeProvider {
        async fn health(&self) -> Result<HindsightHealth, HindsightError> {
            Ok(HindsightHealth {
                ok: true,
                status_code: 200,
                latency_ms: 1,
            })
        }
        async fn retain(&self, _doc: &SessionMemoryDoc) -> Result<RetainReceipt, HindsightError> {
            Ok(RetainReceipt {
                remote_id: Some("r1".to_string()),
                status_code: 200,
            })
        }
        async fn recall(
            &self,
            _query: &HindsightQueryRequest,
        ) -> Result<HindsightRecallResult, HindsightError> {
            Ok(HindsightRecallResult {
                results: self.recall_hits.clone(),
                latency_ms: 12,
            })
        }
        async fn reflect(
            &self,
            _query: &HindsightQueryRequest,
        ) -> Result<HindsightReflectResult, HindsightError> {
            Ok(HindsightReflectResult {
                answer: self.reflect_answer.clone(),
                abstained: false,
                cited_memories: self.reflect_hits.clone(),
                latency_ms: 25,
            })
        }
    }

    #[test]
    fn extract_timestamp_and_part_hint_parses_mm_ss_hh_mm_ss_and_rejects_hostile_tokens() {
        assert_eq!(
            extract_timestamp_and_part_hint("[02:15] [part_002.opus] Discussed Biot number"),
            (Some(135.0), Some("part_002.opus".to_string()))
        );
        assert_eq!(
            extract_timestamp_and_part_hint("[01:02:03] Wrap up"),
            (Some(3723.0), None)
        );
        assert_eq!(
            extract_timestamp_and_part_hint("[unclosed [02:15] text"),
            (Some(135.0), None)
        );
        assert_eq!(
            extract_timestamp_and_part_hint("[../evil.opus] [+1:05] [99:99]"),
            (None, None)
        );
    }

    #[tokio::test]
    async fn query_resolves_multi_part_audio_offsets_integrity_states_and_corrupt_metadata() {
        let dir = TempDir::new().unwrap();
        let sess_dir = dir.path().join("Archive/2026-12-15_lecture_01");
        fs::create_dir_all(&sess_dir).unwrap();
        fs::write(sess_dir.join("part_001.opus"), b"part-one-bytes").unwrap();
        fs::write(sess_dir.join("part_002.opus"), b"part-two-bytes").unwrap();
        let sha1 = compute_file_sha256_hex(&sess_dir.join("part_001.opus")).unwrap();
        let sha2 = compute_file_sha256_hex(&sess_dir.join("part_002.opus")).unwrap();
        fs::write(
            sess_dir.join("part_001.json"),
            r#"{"start":"2026-12-15T10:00:00Z","duration":120,"part":1,"codec":"opus","networkName":"Campus_5G"}"#,
        )
        .unwrap();
        fs::write(
            sess_dir.join("part_002.json"),
            r#"{"start":"2026-12-15T10:02:00Z","duration":90,"part":2,"codec":"opus","networkName":"Campus_5G"}"#,
        )
        .unwrap();
        fs::write(
            sess_dir.join("transcript.json"),
            r#"{"audio_duration_s":210,"language":"en","segments":[{"start":135,"end":140,"part":"part_002.opus","text":"Biot number example"}]}"#,
        )
        .unwrap();

        persist_audio_metadata(
            &sess_dir,
            "2026-12-15_lecture_01",
            "phone_upload",
            &[
                UploadedFileHint {
                    filename: "part_001.opus".to_string(),
                    sha256: sha1,
                    size_bytes: 14,
                    verified: true,
                    timestamp_ms: 1_797_328_800_000,
                },
                UploadedFileHint {
                    filename: "part_002.opus".to_string(),
                    sha256: sha2,
                    size_bytes: 14,
                    verified: true,
                    timestamp_ms: 1_797_328_800_000,
                },
            ],
            None,
            Some(1_797_329_000_000),
        )
        .unwrap();

        // Corrupt metadata session must NOT be reported as missing audio.
        let corrupt_dir = dir.path().join("Archive/2026-12-16_corrupt");
        fs::create_dir_all(&corrupt_dir).unwrap();
        fs::write(corrupt_dir.join("audio_metadata.json"), "{bad").unwrap();
        fs::write(corrupt_dir.join("part_001.opus"), b"still-on-disk").unwrap();

        let cfg = HindsightConfig {
            enabled: true,
            ..Default::default()
        };
        let doc = extract_session_memory(&sess_dir, "2026-12-15_lecture_01", &cfg).unwrap();
        assert_eq!(doc.document_id, "audio-lifelog:2026-12-15_lecture_01");
        assert_eq!(doc.timestamp.as_deref(), Some("2026-12-15T10:00:00Z"));
        assert_eq!(doc.metadata.get("has_transcript").map(String::as_str), Some("true"));
        assert_eq!(doc.metadata.get("network_name").map(String::as_str), Some("Campus_5G"));
        assert!(doc.tags.contains(&"network:campus_5g".to_string()));
        assert!(doc.content.contains("[02:15] [part_002.opus] Biot number example"));

        let mut no_remote_sha = BTreeMap::new();
        no_remote_sha.insert("session_id".to_string(), "2026-12-15_lecture_01".to_string());
        no_remote_sha.insert("primary_audio_file".to_string(), "part_001.opus".to_string());

        let mut bad_meta = BTreeMap::new();
        bad_meta.insert("audio_sha256".to_string(), "f".repeat(64));
        bad_meta.insert("session_id".to_string(), "2026-12-15_lecture_01".to_string());
        bad_meta.insert("primary_audio_file".to_string(), "part_001.opus".to_string());

        let mut remote_only_meta = BTreeMap::new();
        remote_only_meta.insert("session_id".to_string(), "2026-11-01_pruned".to_string());
        remote_only_meta.insert("primary_audio_file".to_string(), "part_001.opus".to_string());

        let mut corrupt_hit_meta = BTreeMap::new();
        corrupt_hit_meta.insert("session_id".to_string(), "2026-12-16_corrupt".to_string());
        corrupt_hit_meta.insert("primary_audio_file".to_string(), "part_001.opus".to_string());

        let provider = FakeProvider {
            recall_hits: vec![
                HindsightRawHit {
                    id: Some("h1".to_string()),
                    text: "[02:15] [part_002.opus] Biot number example".to_string(),
                    fact_type: Some("experience".to_string()),
                    score: Some(0.95),
                    context: Some("audio-lifelog:2026-12-15_lecture_01".to_string()),
                    document_id: Some("audio-lifelog:2026-12-15_lecture_01".to_string()),
                    chunk_id: None,
                    chunk_text: None,
                    occurred_start: Some("2026-12-15T10:00:00Z".to_string()),
                    occurred_end: None,
                    mentioned_at: None,
                    tags: vec![],
                    metadata: doc.metadata.clone(),
                },
                HindsightRawHit {
                    id: Some("h_unv".to_string()),
                    text: "No remote digest".to_string(),
                    fact_type: None,
                    score: None,
                    context: None,
                    document_id: None,
                    chunk_id: None,
                    chunk_text: None,
                    occurred_start: None,
                    occurred_end: None,
                    mentioned_at: None,
                    tags: vec![],
                    metadata: no_remote_sha,
                },
                HindsightRawHit {
                    id: Some("h2".to_string()),
                    text: "Corrupt digest check".to_string(),
                    fact_type: None,
                    score: None,
                    context: None,
                    document_id: None,
                    chunk_id: None,
                    chunk_text: None,
                    occurred_start: None,
                    occurred_end: None,
                    mentioned_at: None,
                    tags: vec![],
                    metadata: bad_meta,
                },
                HindsightRawHit {
                    id: Some("h3".to_string()),
                    text: "Remote pruned note".to_string(),
                    fact_type: None,
                    score: None,
                    context: None,
                    document_id: Some("audio-lifelog:2026-11-01_pruned".to_string()),
                    chunk_id: None,
                    chunk_text: None,
                    occurred_start: None,
                    occurred_end: None,
                    mentioned_at: None,
                    tags: vec![],
                    metadata: remote_only_meta,
                },
                HindsightRawHit {
                    id: Some("h4".to_string()),
                    text: "Hit with corrupt metadata".to_string(),
                    fact_type: None,
                    score: None,
                    context: None,
                    document_id: None,
                    chunk_id: None,
                    chunk_text: None,
                    occurred_start: None,
                    occurred_end: None,
                    mentioned_at: None,
                    tags: vec![],
                    metadata: corrupt_hit_meta,
                },
            ],
            reflect_answer: "You reviewed Biot numbers at 02:15.".to_string(),
            reflect_hits: vec![],
        };

        let resp = query_hindsight_with_provider(
            dir.path(),
            "lifelog",
            &provider,
            &HindsightSearchRequest {
                query: "Biot number".to_string(),
                mode: HindsightSearchMode::Recall,
                budget: "mid".to_string(),
                max_tokens: None,
                network_filter: Some("Campus_5G".to_string()),
                tags: vec![],
                session_id: None,
            },
        )
        .await
        .unwrap();

        assert_eq!(resp.results.len(), 5);
        let a1 = resp.results[0].original_audio.as_ref().unwrap();
        assert_eq!(a1.filename, "part_002.opus");
        assert_eq!(a1.session_offset_s, Some(135.0));
        assert_eq!(a1.part_offset_s, Some(15.0));
        assert_eq!(a1.integrity, "verified");
        assert!(a1.available);

        let a_unv = resp.results[1].original_audio.as_ref().unwrap();
        assert_eq!(a_unv.integrity, "unverified");
        assert!(a_unv.available);

        let a2 = resp.results[2].original_audio.as_ref().unwrap();
        assert_eq!(a2.integrity, "mismatch");
        assert!(a2.available);

        let a3 = resp.results[3].original_audio.as_ref().unwrap();
        assert_eq!(a3.integrity, "missing");
        assert!(!a3.available);
        assert!(resp.results[3].matched_session_id.is_none());

        let a4 = resp.results[4].original_audio.as_ref().unwrap();
        assert!(a4.available);
        assert_eq!(a4.integrity, "unverified");
        assert!(resp.results[4].metadata_error.is_some());

        // Punctuation-only network_filter must fail loudly instead of silently broadening query.
        let bad_filter = query_hindsight_with_provider(
            dir.path(),
            "lifelog",
            &provider,
            &HindsightSearchRequest {
                query: "test".to_string(),
                mode: HindsightSearchMode::Recall,
                budget: "mid".to_string(),
                max_tokens: None,
                network_filter: Some("!!!".to_string()),
                tags: vec![],
                session_id: None,
            },
        )
        .await;
        assert!(matches!(bad_filter, Err(HindsightError::InvalidConfig(_))));
    }
}
