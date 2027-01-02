use crate::storage::{is_allowed_audio_filename, is_safe_segment, write_atomic_bytes};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fs;
use std::io::{BufReader, Read};
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

pub const AUDIO_METADATA_FILENAME: &str = "audio_metadata.json";
pub const AUDIO_METADATA_SCHEMA_VERSION: u32 = 1;
pub const HINDSIGHT_DOC_ID_PREFIX: &str = "audio-lifelog:";
pub const MAX_HASH_VERIFY_BYTES: u64 = 256 * 1024 * 1024;
pub const MAX_METADATA_JSON_BYTES: u64 = 1024 * 1024;
pub const MAX_TEXT_ARTIFACT_BYTES: u64 = 16 * 1024 * 1024;
const HASH_BUFFER_BYTES: usize = 64 * 1024;
const MAX_TAG_VALUE_LEN: usize = 64;
const MAX_SESSION_TAG_LEN: usize = 128;
const MAX_FIELD_LEN: usize = 256;
const MAX_TAGS: usize = 32;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct AudioFileMeta {
    pub filename: String,
    pub size_bytes: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sha256: Option<String>,
    #[serde(default)]
    pub sha256_verified: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub part_number: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub duration_s: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub start_offset_s: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub codec: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub container: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub audio_source: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sample_rate_hz: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub channels: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub bitrate_bps: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub started_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ended_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub pause_count: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub network_name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub orientation_mode: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub battery_impact: Option<String>,
    #[serde(default)]
    pub audio_pruned: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub companion_file: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct AudioMetadataRecord {
    pub schema_version: u32,
    pub session_id: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub display_name: Option<String>,
    pub source: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub device_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub recorded_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub recorded_at_ms: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ended_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub total_duration_s: Option<f64>,
    pub total_audio_bytes: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub primary_audio_file: Option<String>,
    #[serde(default)]
    pub audio_files: Vec<AudioFileMeta>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub network_name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub orientation_mode: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub battery_impact: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub codec: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub container: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sample_rate_hz: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub channels: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub bitrate_bps: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub language: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub transcript_sha256: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub summary_sha256: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub uploaded_at_ms: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub processed_at_ms: Option<u64>,
    #[serde(default)]
    pub has_companion_metadata: bool,
    #[serde(default)]
    pub has_transcript: bool,
    #[serde(default)]
    pub has_summary: bool,
    #[serde(default)]
    pub audio_pruned: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub pause_count: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub audio_source: Option<String>,
    #[serde(default)]
    pub tags: Vec<String>,
    pub hindsight_document_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct AudioMetadataSummary {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub display_name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub source: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub recorded_at: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub recorded_at_ms: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub total_duration_s: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub primary_audio_file: Option<String>,
    pub audio_count: usize,
    #[serde(default)]
    pub audio_filenames: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub primary_audio_sha256: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub network_name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub orientation_mode: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub codec: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub language: Option<String>,
    #[serde(default)]
    pub has_companion_metadata: bool,
    #[serde(default)]
    pub audio_pruned: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub hindsight_document_id: Option<String>,
    #[serde(default)]
    pub tags: Vec<String>,
}

impl AudioMetadataRecord {
    pub fn to_summary(&self) -> AudioMetadataSummary {
        let primary_audio_sha256 = self
            .primary_audio_file
            .as_deref()
            .and_then(|name| self.audio_files.iter().find(|f| f.filename == name))
            .and_then(|f| f.sha256.clone())
            .or_else(|| self.audio_files.iter().find_map(|f| f.sha256.clone()));
        AudioMetadataSummary {
            display_name: self.display_name.clone(),
            source: Some(self.source.clone()),
            recorded_at: self.recorded_at.clone(),
            recorded_at_ms: self.recorded_at_ms,
            total_duration_s: self.total_duration_s,
            primary_audio_file: self.primary_audio_file.clone(),
            audio_count: self.audio_files.len(),
            audio_filenames: self.audio_files.iter().map(|f| f.filename.clone()).collect(),
            primary_audio_sha256,
            network_name: self.network_name.clone(),
            orientation_mode: self.orientation_mode.clone(),
            codec: self.codec.clone(),
            language: self.language.clone(),
            has_companion_metadata: self.has_companion_metadata,
            audio_pruned: self.audio_pruned,
            hindsight_document_id: Some(self.hindsight_document_id.clone()),
            tags: self.tags.clone(),
        }
    }

    /// Resolves a session-relative timestamp (seconds) into `(filename, part_offset_s)`.
    /// Uses the next part's `start_offset_s` as the authoritative boundary so IEEE-754 rounding
    /// or a missing `duration_s` never pins a timestamp to an earlier part.
    pub fn resolve_audio_for_offset(&self, offset_s: Option<f64>) -> Option<(&AudioFileMeta, Option<f64>)> {
        const EPS: f64 = 1e-6;
        if self.audio_files.is_empty() {
            return None;
        }
        let Some(target) = offset_s.filter(|v| v.is_finite() && *v >= 0.0) else {
            return Some((&self.audio_files[0], None));
        };
        if self.audio_files.len() == 1 {
            return Some((&self.audio_files[0], Some(target)));
        }
        let mut chosen: Option<(&AudioFileMeta, f64)> = None;
        for file in &self.audio_files {
            if let Some(start) = file.start_offset_s.filter(|v| v.is_finite() && *v >= 0.0) {
                if start <= target + EPS {
                    let local = (target - start).max(0.0);
                    chosen = Some((file, local));
                }
            }
        }
        match chosen {
            Some((file, local)) => Some((file, Some(round_millis(local)))),
            None => Some((&self.audio_files[0], Some(round_millis(target)))),
        }
    }

    /// Returns a JSON-ready map of `{filename: start_offset_s}` for multi-part offset mapping.
    pub fn part_offsets_map(&self) -> BTreeMap<String, f64> {
        let mut out = BTreeMap::new();
        for f in &self.audio_files {
            if let Some(offset) = f.start_offset_s.filter(|v| v.is_finite() && *v >= 0.0) {
                out.insert(f.filename.clone(), round_millis(offset));
            }
        }
        out
    }
}

#[derive(Debug, Clone)]
pub struct UploadedFileHint {
    pub filename: String,
    pub sha256: String,
    pub size_bytes: u64,
    pub verified: bool,
    pub timestamp_ms: u64,
}

#[derive(Debug, Clone)]
pub struct PhoneManifestHint {
    pub display_name: Option<String>,
    pub recorded_at_ms: Option<u64>,
    pub duration_ms: Option<u64>,
    pub device_id: Option<String>,
    pub sha256: Option<String>,
}

#[derive(Debug, Clone, Default)]
struct CompanionMeta {
    companion_file: String,
    part_number: Option<u32>,
    started_at: Option<String>,
    ended_at: Option<String>,
    duration_s: Option<f64>,
    pause_count: Option<u32>,
    codec: Option<String>,
    container: Option<String>,
    audio_source: Option<String>,
    sample_rate_hz: Option<u32>,
    channels: Option<u32>,
    bitrate_bps: Option<u32>,
    network_name: Option<String>,
    orientation_mode: Option<String>,
    battery_impact: Option<String>,
    audio_pruned: bool,
}

#[derive(Debug, Clone, Default)]
struct TranscriptMeta {
    duration_s: Option<f64>,
    language: Option<String>,
    codec: Option<String>,
    sample_rate_hz: Option<u32>,
    channels: Option<u32>,
    part_durations: HashMap<String, f64>,
    part_offsets: HashMap<String, f64>,
}

pub fn hindsight_document_id_for(session_id: &str) -> String {
    format!("{HINDSIGHT_DOC_ID_PREFIX}{session_id}")
}

pub fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn round_millis(v: f64) -> f64 {
    (v * 1000.0).round() / 1000.0
}

pub fn strip_control_and_cap(raw: &str, max_chars: usize) -> String {
    let cleaned: String = raw
        .chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect();
    let collapsed = cleaned.split_whitespace().collect::<Vec<_>>().join(" ");
    collapsed.chars().take(max_chars).collect()
}

fn clean_opt(raw: Option<&str>) -> Option<String> {
    let s = strip_control_and_cap(raw?, MAX_FIELD_LEN);
    (!s.is_empty()).then_some(s)
}

pub fn read_bounded_string(path: &Path, max_bytes: u64) -> Result<String, String> {
    let meta = fs::symlink_metadata(path)
        .map_err(|e| format!("Failed to inspect {}: {e}", path.display()))?;
    if !meta.file_type().is_file() || meta.file_type().is_symlink() {
        return Err(format!("{} is not a regular file", path.display()));
    }
    if meta.len() > max_bytes {
        return Err(format!(
            "{} exceeds size limit ({} bytes)",
            path.display(),
            max_bytes
        ));
    }
    let file =
        fs::File::open(path).map_err(|e| format!("Failed to open {}: {e}", path.display()))?;
    let mut buf = Vec::with_capacity(meta.len().min(64 * 1024) as usize);
    file.take(max_bytes + 1)
        .read_to_end(&mut buf)
        .map_err(|e| format!("Failed to read {}: {e}", path.display()))?;
    if buf.len() as u64 > max_bytes {
        return Err(format!(
            "{} exceeds size limit ({} bytes)",
            path.display(),
            max_bytes
        ));
    }
    String::from_utf8(buf).map_err(|e| format!("{} is not valid UTF-8: {e}", path.display()))
}

fn sanitize_tag_value_capped(raw: &str, max_len: usize) -> Option<String> {
    let mut out = String::new();
    let mut prev_sep = false;
    for ch in raw.trim().chars() {
        if ch.is_control() {
            continue;
        }
        if ch.is_ascii_alphanumeric() || ch == '-' || ch == '_' || ch == '.' {
            out.push(ch.to_ascii_lowercase());
            prev_sep = false;
        } else if !prev_sep && !out.is_empty() {
            out.push('_');
            prev_sep = true;
        }
        if out.len() >= max_len {
            break;
        }
    }
    let trimmed = out.trim_matches('_').to_string();
    if trimmed.is_empty() {
        None
    } else {
        Some(trimmed)
    }
}

pub fn sanitize_tag_value(raw: &str) -> Option<String> {
    sanitize_tag_value_capped(raw, MAX_TAG_VALUE_LEN)
}

pub fn sanitize_session_tag_value(raw: &str) -> Option<String> {
    sanitize_tag_value_capped(raw, MAX_SESSION_TAG_LEN)
}

pub fn compute_file_sha256_hex(path: &Path) -> std::io::Result<String> {
    let file = fs::File::open(path)?;
    let mut reader = BufReader::with_capacity(HASH_BUFFER_BYTES, file);
    let mut hasher = Sha256::new();
    let mut buf = [0u8; HASH_BUFFER_BYTES];
    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex::encode(hasher.finalize()))
}

fn is_leap_year(year: i64) -> bool {
    (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)
}

fn days_in_month(year: i64, month: u32) -> u32 {
    match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 if is_leap_year(year) => 29,
        2 => 28,
        _ => 0,
    }
}

/// Howard Hinnant's days-from-civil algorithm: days since 1970-01-01.
fn days_from_civil(year: i64, month: u32, day: u32) -> i64 {
    let y = if month <= 2 { year - 1 } else { year };
    let era = y.div_euclid(400);
    let yoe = y - era * 400; // [0, 399]
    let m = month as i64;
    let d = day as i64;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// Howard Hinnant's civil-from-days algorithm: `(year, month, day)` from days since 1970-01-01.
fn civil_from_days(days_since_epoch: i64) -> (i64, u32, u32) {
    let z = days_since_epoch + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = if m <= 2 { y + 1 } else { y };
    (year, m as u32, d as u32)
}

/// Formats epoch milliseconds as RFC3339 UTC (`YYYY-MM-DDTHH:MM:SSZ`).
pub fn format_epoch_ms_rfc3339(epoch_ms: u64) -> String {
    let total_secs = (epoch_ms / 1000) as i64;
    let days = total_secs.div_euclid(86_400);
    let sod = total_secs.rem_euclid(86_400);
    let (year, month, day) = civil_from_days(days);
    let hour = sod / 3600;
    let minute = (sod % 3600) / 60;
    let second = sod % 60;
    format!("{year:04}-{month:02}-{day:02}T{hour:02}:{minute:02}:{second:02}Z")
}

/// Parses ISO-8601 / RFC3339 timestamps (`Z`, `+HH:MM`, `-HH:MM`, optional fractional seconds).
pub fn parse_iso8601_to_epoch_ms(raw: &str) -> Option<u64> {
    let s = raw.trim();
    if s.len() < 19 {
        return None;
    }
    let bytes = s.as_bytes();
    if bytes.get(4) != Some(&b'-')
        || bytes.get(7) != Some(&b'-')
        || !matches!(bytes.get(10), Some(b'T' | b't' | b' '))
        || bytes.get(13) != Some(&b':')
        || bytes.get(16) != Some(&b':')
    {
        return None;
    }
    let year: i64 = s.get(0..4)?.parse().ok()?;
    let month: u32 = s.get(5..7)?.parse().ok()?;
    let day: u32 = s.get(8..10)?.parse().ok()?;
    let hour: u32 = s.get(11..13)?.parse().ok()?;
    let minute: u32 = s.get(14..16)?.parse().ok()?;
    let second: u32 = s.get(17..19)?.parse().ok()?;

    if !(1..=12).contains(&month)
        || day < 1
        || day > days_in_month(year, month)
        || hour > 23
        || minute > 59
        || second > 59
    {
        return None;
    }

    let mut rest = s.get(19..)?;
    let mut millis: i64 = 0;
    if let Some(after_dot) = rest.strip_prefix('.') {
        let digits_len = after_dot
            .bytes()
            .take_while(|b| b.is_ascii_digit())
            .count();
        if digits_len == 0 {
            return None;
        }
        let frac = &after_dot[..digits_len];
        let mut padded = String::with_capacity(3);
        for ch in frac.chars().take(3) {
            padded.push(ch);
        }
        while padded.len() < 3 {
            padded.push('0');
        }
        millis = padded.parse().ok()?;
        rest = &after_dot[digits_len..];
    }

    let offset_secs: i64 = if rest.is_empty() || rest.eq_ignore_ascii_case("Z") {
        0
    } else if let Some(sign_byte) = rest.bytes().next() {
        if sign_byte != b'+' && sign_byte != b'-' {
            return None;
        }
        let sign = if sign_byte == b'+' { 1_i64 } else { -1_i64 };
        let tz = &rest[1..];
        if !tz.is_ascii() {
            return None;
        }
        let (hh_str, mm_str) = if let Some((h, m)) = tz.split_once(':') {
            (h, m)
        } else if tz.len() == 4 {
            (&tz[..2], &tz[2..4])
        } else {
            return None;
        };
        if hh_str.len() != 2
            || mm_str.len() != 2
            || !hh_str.bytes().all(|b| b.is_ascii_digit())
            || !mm_str.bytes().all(|b| b.is_ascii_digit())
        {
            return None;
        }
        let oh: i64 = hh_str.parse().ok()?;
        let om: i64 = mm_str.parse().ok()?;
        if oh > 23 || om > 59 {
            return None;
        }
        sign * (oh * 3600 + om * 60)
    } else {
        0
    };

    let days = days_from_civil(year, month, day);
    let local_secs = days
        .checked_mul(86_400)?
        .checked_add((hour as i64) * 3600 + (minute as i64) * 60 + (second as i64))?;
    let utc_secs = local_secs.checked_sub(offset_secs)?;
    if utc_secs < 0 {
        return None;
    }
    let epoch_ms = utc_secs.checked_mul(1000)?.checked_add(millis)?;
    u64::try_from(epoch_ms).ok()
}

fn value_as_u32(val: Option<&Value>) -> Option<u32> {
    let v = val?;
    v.as_u64()
        .and_then(|n| u32::try_from(n).ok())
        .or_else(|| v.as_str().and_then(|s| s.trim().parse::<u32>().ok()))
}

fn value_as_f64(val: Option<&Value>) -> Option<f64> {
    let v = val?;
    v.as_f64()
        .filter(|n| n.is_finite() && *n >= 0.0)
        .or_else(|| {
            v.as_str()
                .and_then(|s| s.trim().parse::<f64>().ok())
                .filter(|n| n.is_finite() && *n >= 0.0)
        })
}

fn value_as_nonempty_str(val: Option<&Value>) -> Option<String> {
    clean_opt(val.and_then(Value::as_str))
}

fn is_reserved_json_file(filename: &str) -> bool {
    let lower = filename.to_ascii_lowercase();
    matches!(
        lower.as_str(),
        "transcript.json" | "hindsight_status.json" | AUDIO_METADATA_FILENAME
    )
}

fn parse_companion_json(filename: &str, raw: &str) -> Option<CompanionMeta> {
    let val: Value = serde_json::from_str(raw).ok()?;
    let obj = val.as_object()?;
    // Guard against unrelated JSON files: require at least one known companion field.
    let looks_like_companion = [
        "sessionId",
        "start",
        "duration",
        "codec",
        "sampleRateHz",
        "networkName",
        "orientationMode",
        "part",
    ]
    .iter()
    .any(|k| obj.contains_key(*k));
    if !looks_like_companion {
        return None;
    }
    Some(CompanionMeta {
        companion_file: filename.to_string(),
        part_number: value_as_u32(obj.get("part")),
        started_at: value_as_nonempty_str(obj.get("start")),
        ended_at: value_as_nonempty_str(obj.get("end")),
        duration_s: value_as_f64(obj.get("duration")),
        pause_count: value_as_u32(obj.get("pauseCount")),
        codec: value_as_nonempty_str(obj.get("codec")),
        container: value_as_nonempty_str(obj.get("container")),
        audio_source: value_as_nonempty_str(obj.get("audioSource")),
        sample_rate_hz: value_as_u32(obj.get("sampleRateHz")),
        channels: value_as_u32(obj.get("channels")),
        bitrate_bps: value_as_u32(obj.get("bitrateBps")),
        network_name: value_as_nonempty_str(obj.get("networkName")),
        orientation_mode: value_as_nonempty_str(obj.get("orientationMode")),
        battery_impact: value_as_nonempty_str(obj.get("batteryImpact")),
        audio_pruned: obj
            .get("audio_pruned")
            .and_then(Value::as_bool)
            .unwrap_or(false),
    })
}

fn parse_transcript_meta(path: &Path) -> Option<TranscriptMeta> {
    let raw = read_bounded_string(path, MAX_TEXT_ARTIFACT_BYTES).ok()?;
    let val: Value = serde_json::from_str(&raw).ok()?;
    let obj = val.as_object()?;
    let mut part_offsets = HashMap::new();
    let mut part_durations = HashMap::new();
    if let Some(parts) = obj.get("part_offsets").and_then(Value::as_array) {
        for p in parts {
            if let Some(fname) = p.get("filename").and_then(Value::as_str) {
                if let Some(start) = value_as_f64(p.get("start_offset_s")) {
                    part_offsets.insert(fname.to_string(), start);
                }
                if let Some(dur) = value_as_f64(p.get("duration_s")) {
                    part_durations.insert(fname.to_string(), dur);
                }
            }
        }
    }
    Some(TranscriptMeta {
        duration_s: value_as_f64(obj.get("audio_duration_s")),
        language: value_as_nonempty_str(obj.get("language")),
        codec: value_as_nonempty_str(obj.get("codec")),
        sample_rate_hz: value_as_u32(obj.get("sample_rate_hz")),
        channels: value_as_u32(obj.get("channels")),
        part_durations,
        part_offsets,
    })
}

pub fn parse_part_number_from_filename(filename: &str) -> Option<u32> {
    let stem = Path::new(filename).file_stem()?.to_str()?;
    let lower = stem.to_ascii_lowercase();
    if let Some(after) = lower
        .strip_prefix("part_")
        .or_else(|| lower.strip_prefix("part-"))
    {
        if !after.is_empty() && after.bytes().all(|b| b.is_ascii_digit()) {
            return after.parse::<u32>().ok();
        }
    }
    if let Some(idx) = lower.rfind("_part") {
        let after = &lower[idx + 5..];
        if !after.is_empty() && after.bytes().all(|b| b.is_ascii_digit()) {
            return after.parse::<u32>().ok();
        }
    }
    None
}

fn file_stem_key(filename: &str) -> String {
    Path::new(filename)
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or(filename)
        .to_ascii_lowercase()
}

pub fn read_audio_metadata(session_dir: &Path) -> Result<Option<AudioMetadataRecord>, String> {
    let path = session_dir.join(AUDIO_METADATA_FILENAME);
    match fs::symlink_metadata(&path) {
        Ok(meta) => {
            if !meta.file_type().is_file() || meta.file_type().is_symlink() {
                return Err(format!("{AUDIO_METADATA_FILENAME} is not a regular file"));
            }
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(format!("Failed to inspect {AUDIO_METADATA_FILENAME}: {e}")),
    }
    let raw = read_bounded_string(&path, MAX_METADATA_JSON_BYTES)?;
    let record: AudioMetadataRecord = serde_json::from_str(&raw)
        .map_err(|e| format!("Corrupt {AUDIO_METADATA_FILENAME}: {e}"))?;
    if !is_safe_segment(&record.session_id) {
        return Err(format!("Corrupt {AUDIO_METADATA_FILENAME}: invalid session_id"));
    }
    for af in &record.audio_files {
        if !is_safe_segment(&af.filename) || !is_allowed_audio_filename(&af.filename) {
            return Err(format!(
                "Corrupt {AUDIO_METADATA_FILENAME}: invalid audio filename"
            ));
        }
    }
    Ok(Some(record))
}

pub fn write_audio_metadata(
    session_dir: &Path,
    record: &AudioMetadataRecord,
) -> std::io::Result<()> {
    let json = serde_json::to_vec_pretty(record).map_err(|e| {
        std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            format!("Failed to serialize {AUDIO_METADATA_FILENAME}: {e}"),
        )
    })?;
    write_atomic_bytes(&session_dir.join(AUDIO_METADATA_FILENAME), &json, false)
}

fn build_tags(record: &AudioMetadataRecord) -> Vec<String> {
    let mut set = BTreeSet::new();
    set.insert("source:audio-lifelog".to_string());
    if let Some(id) = sanitize_session_tag_value(&record.session_id) {
        set.insert(format!("session:{id}"));
    }
    if let Some(origin) = sanitize_tag_value(&record.source) {
        set.insert(format!("origin:{origin}"));
    }
    if let Some(net) = record.network_name.as_deref().and_then(sanitize_tag_value) {
        set.insert(format!("network:{net}"));
    }
    if let Some(orient) = record
        .orientation_mode
        .as_deref()
        .and_then(sanitize_tag_value)
    {
        set.insert(format!("orientation:{orient}"));
    }
    if let Some(lang) = record.language.as_deref().and_then(sanitize_tag_value) {
        set.insert(format!("lang:{lang}"));
    }
    if let Some(codec) = record.codec.as_deref().and_then(sanitize_tag_value) {
        set.insert(format!("codec:{codec}"));
    }
    set.into_iter().take(MAX_TAGS).collect()
}

struct AssembleMetadataParams<'a> {
    default_source: &'a str,
    uploaded_hints: &'a [UploadedFileHint],
    phone_hint: Option<&'a PhoneManifestHint>,
    processed_at_ms: Option<u64>,
    existing: Option<&'a AudioMetadataRecord>,
    compute_missing_hashes: bool,
}

fn assemble_audio_metadata(
    session_dir: &Path,
    session_id: &str,
    params: AssembleMetadataParams<'_>,
) -> Result<AudioMetadataRecord, String> {
    let AssembleMetadataParams {
        default_source,
        uploaded_hints,
        phone_hint,
        processed_at_ms,
        existing,
        compute_missing_hashes,
    } = params;
    if !is_safe_segment(session_id) {
        return Err(format!("Invalid session ID '{session_id}'"));
    }

    let mut audio_entries: Vec<(String, u64)> = Vec::new();
    let mut companions_by_stem: HashMap<String, CompanionMeta> = HashMap::new();
    let mut companions_by_part: HashMap<u32, CompanionMeta> = HashMap::new();
    let mut has_transcript = false;
    let mut has_summary = false;

    let read_dir = fs::read_dir(session_dir)
        .map_err(|e| format!("Failed to read session directory: {e}"))?;
    for entry in read_dir.flatten() {
        let Ok(ft) = entry.file_type() else {
            continue;
        };
        if !ft.is_file() || ft.is_symlink() {
            continue;
        }
        let Some(filename) = entry.file_name().to_str().map(str::to_string) else {
            continue;
        };
        if filename.starts_with('.') {
            continue;
        }
        if filename == "transcript.json" {
            has_transcript = true;
            continue;
        }
        if filename == "summary.txt" {
            has_summary = true;
            continue;
        }
        if is_allowed_audio_filename(&filename) {
            let size_bytes = entry.metadata().map(|m| m.len()).unwrap_or(0);
            audio_entries.push((filename, size_bytes));
            continue;
        }
        if filename.to_ascii_lowercase().ends_with(".json") && !is_reserved_json_file(&filename) {
            if let Ok(raw) = read_bounded_string(&entry.path(), MAX_METADATA_JSON_BYTES) {
                if let Some(comp) = parse_companion_json(&filename, &raw) {
                    if let Some(part_no) = comp.part_number {
                        companions_by_part.insert(part_no, comp.clone());
                    }
                    companions_by_stem.insert(file_stem_key(&filename), comp);
                }
            }
        }
    }

    let transcript_meta = if has_transcript {
        parse_transcript_meta(&session_dir.join("transcript.json"))
    } else {
        None
    };

    let hints_by_name: HashMap<&str, &UploadedFileHint> = uploaded_hints
        .iter()
        .map(|h| (h.filename.as_str(), h))
        .collect();
    let existing_by_name: HashMap<&str, &AudioFileMeta> = existing
        .map(|e| {
            e.audio_files
                .iter()
                .map(|f| (f.filename.as_str(), f))
                .collect()
        })
        .unwrap_or_default();

    let mut has_companion_metadata = !companions_by_stem.is_empty();
    let mut audio_files: Vec<AudioFileMeta> = Vec::with_capacity(audio_entries.len());

    for (filename, size_bytes) in audio_entries {
        let stem = file_stem_key(&filename);
        let inferred_part = parse_part_number_from_filename(&filename);
        let companion = companions_by_stem
            .get(&stem)
            .or_else(|| inferred_part.and_then(|n| companions_by_part.get(&n)));
        if companion.is_some() {
            has_companion_metadata = true;
        }
        let hint = hints_by_name.get(filename.as_str()).copied();
        let prev = existing_by_name.get(filename.as_str()).copied();

        let (sha256, sha256_verified) = if let Some(h) = hint {
            (Some(h.sha256.to_ascii_lowercase()), h.verified)
        } else if let Some(p) = prev.filter(|p| p.sha256.is_some() && p.size_bytes == size_bytes) {
            (p.sha256.clone(), p.sha256_verified)
        } else if compute_missing_hashes && size_bytes <= MAX_HASH_VERIFY_BYTES {
            let computed = compute_file_sha256_hex(&session_dir.join(&filename)).ok();
            let verified = computed.is_some()
                && phone_hint
                    .and_then(|ph| ph.sha256.as_deref())
                    .map(|expected| computed.as_deref().is_some_and(|c| c.eq_ignore_ascii_case(expected)))
                    .unwrap_or(false);
            (computed, verified)
        } else {
            (None, false)
        };

        let part_number = companion
            .and_then(|c| c.part_number)
            .or(inferred_part)
            .or_else(|| prev.and_then(|p| p.part_number));

        let duration_s = transcript_meta
            .as_ref()
            .and_then(|tm| tm.part_durations.get(&filename).copied())
            .or_else(|| companion.and_then(|c| c.duration_s))
            .or_else(|| prev.and_then(|p| p.duration_s));

        let codec = companion
            .and_then(|c| c.codec.clone())
            .or_else(|| transcript_meta.as_ref().and_then(|tm| tm.codec.clone()))
            .or_else(|| prev.and_then(|p| p.codec.clone()));
        let container = companion
            .and_then(|c| c.container.clone())
            .or_else(|| prev.and_then(|p| p.container.clone()));
        let audio_source = companion
            .and_then(|c| c.audio_source.clone())
            .or_else(|| prev.and_then(|p| p.audio_source.clone()));
        let sample_rate_hz = companion
            .and_then(|c| c.sample_rate_hz)
            .or_else(|| transcript_meta.as_ref().and_then(|tm| tm.sample_rate_hz))
            .or_else(|| prev.and_then(|p| p.sample_rate_hz));
        let channels = companion
            .and_then(|c| c.channels)
            .or_else(|| transcript_meta.as_ref().and_then(|tm| tm.channels))
            .or_else(|| prev.and_then(|p| p.channels));
        let bitrate_bps = companion
            .and_then(|c| c.bitrate_bps)
            .or_else(|| prev.and_then(|p| p.bitrate_bps));
        let started_at = companion
            .and_then(|c| c.started_at.clone())
            .or_else(|| prev.and_then(|p| p.started_at.clone()));
        let ended_at = companion
            .and_then(|c| c.ended_at.clone())
            .or_else(|| prev.and_then(|p| p.ended_at.clone()));
        let pause_count = companion
            .and_then(|c| c.pause_count)
            .or_else(|| prev.and_then(|p| p.pause_count));
        let network_name = companion
            .and_then(|c| c.network_name.clone())
            .or_else(|| prev.and_then(|p| p.network_name.clone()));
        let orientation_mode = companion
            .and_then(|c| c.orientation_mode.clone())
            .or_else(|| prev.and_then(|p| p.orientation_mode.clone()));
        let battery_impact = companion
            .and_then(|c| c.battery_impact.clone())
            .or_else(|| prev.and_then(|p| p.battery_impact.clone()));
        let audio_pruned = companion.map(|c| c.audio_pruned).unwrap_or(false)
            || prev.map(|p| p.audio_pruned).unwrap_or(false);
        let companion_file = companion
            .map(|c| c.companion_file.clone())
            .or_else(|| prev.and_then(|p| p.companion_file.clone()));

        audio_files.push(AudioFileMeta {
            filename,
            size_bytes,
            sha256,
            sha256_verified,
            part_number,
            duration_s,
            start_offset_s: None,
            codec,
            container,
            audio_source,
            sample_rate_hz,
            channels,
            bitrate_bps,
            started_at,
            ended_at,
            pause_count,
            network_name,
            orientation_mode,
            battery_impact,
            audio_pruned,
            companion_file,
        });
    }

    audio_files.sort_by(|a, b| {
        a.part_number
            .unwrap_or(u32::MAX)
            .cmp(&b.part_number.unwrap_or(u32::MAX))
            .then_with(|| a.filename.cmp(&b.filename))
    });

    // Assign cumulative start offsets across sorted audio parts.
    let single_transcript_duration = if audio_files.len() == 1 {
        transcript_meta.as_ref().and_then(|tm| tm.duration_s)
    } else {
        None
    };
    if audio_files.len() == 1 {
        if audio_files[0].duration_s.is_none() {
            audio_files[0].duration_s = single_transcript_duration;
        }
        audio_files[0].start_offset_s = Some(0.0);
    } else {
        let mut cursor = 0.0_f64;
        let mut can_accumulate = true;
        for f in &mut audio_files {
            if let Some(explicit_offset) = transcript_meta
                .as_ref()
                .and_then(|tm| tm.part_offsets.get(&f.filename).copied())
            {
                f.start_offset_s = Some(round_millis(explicit_offset));
                if let Some(dur) = f.duration_s.filter(|d| d.is_finite() && *d > 0.0) {
                    cursor = explicit_offset + dur;
                    can_accumulate = true;
                } else {
                    can_accumulate = false;
                }
            } else if can_accumulate {
                f.start_offset_s = Some(round_millis(cursor));
                if let Some(dur) = f.duration_s.filter(|d| d.is_finite() && *d > 0.0) {
                    cursor += dur;
                } else {
                    can_accumulate = false;
                }
            }
        }
    }

    let total_audio_bytes = audio_files.iter().map(|f| f.size_bytes).sum();
    let primary_audio_file = audio_files.first().map(|f| f.filename.clone());

    let sum_part_durations: f64 = audio_files.iter().filter_map(|f| f.duration_s).sum();
    let all_have_durations =
        !audio_files.is_empty() && audio_files.iter().all(|f| f.duration_s.is_some());
    let total_duration_s = transcript_meta
        .as_ref()
        .and_then(|tm| tm.duration_s)
        .filter(|d| *d > 0.0)
        .or_else(|| (all_have_durations && sum_part_durations > 0.0).then_some(sum_part_durations))
        .or_else(|| {
            phone_hint
                .and_then(|p| p.duration_ms)
                .filter(|ms| *ms > 0)
                .map(|ms| ms as f64 / 1000.0)
        })
        .or_else(|| (sum_part_durations > 0.0).then_some(sum_part_durations))
        .or_else(|| existing.and_then(|e| e.total_duration_s));

    // Collect companion metadata rollups even when audio files were pruned (orphan companion JSON).
    let mut all_companions: Vec<&CompanionMeta> = companions_by_stem.values().collect();
    all_companions.sort_by(|a, b| {
        a.part_number
            .unwrap_or(u32::MAX)
            .cmp(&b.part_number.unwrap_or(u32::MAX))
            .then_with(|| a.companion_file.cmp(&b.companion_file))
    });

    let earliest_started_at = audio_files
        .iter()
        .filter_map(|f| f.started_at.as_deref())
        .chain(all_companions.iter().filter_map(|c| c.started_at.as_deref()))
        .filter_map(|s| parse_iso8601_to_epoch_ms(s).map(|ms| (ms, s.to_string())))
        .min_by_key(|(ms, s)| (*ms, s.clone()));

    let (recorded_at, recorded_at_ms) = if let Some((ms, iso)) = earliest_started_at {
        (Some(iso), Some(ms))
    } else if let Some(prev_rec) = existing
        .and_then(|e| e.recorded_at.as_deref())
        .filter(|s| parse_iso8601_to_epoch_ms(s).is_some())
    {
        let ms = parse_iso8601_to_epoch_ms(prev_rec);
        (Some(prev_rec.to_string()), ms)
    } else if let Some(ms) = phone_hint.and_then(|p| p.recorded_at_ms).filter(|m| *m > 0) {
        (Some(format_epoch_ms_rfc3339(ms)), Some(ms))
    } else {
        (None, None)
    };

    let ended_at = audio_files
        .iter()
        .filter_map(|f| f.ended_at.as_deref())
        .chain(all_companions.iter().filter_map(|c| c.ended_at.as_deref()))
        .filter_map(|s| parse_iso8601_to_epoch_ms(s).map(|ms| (ms, s.to_string())))
        .max_by_key(|(ms, s)| (*ms, s.clone()))
        .map(|(_, s)| s)
        .or_else(|| {
            existing
                .and_then(|e| e.ended_at.as_deref())
                .filter(|s| parse_iso8601_to_epoch_ms(s).is_some())
                .map(str::to_string)
        });

    let first_nonempty = |getter: fn(&AudioFileMeta) -> Option<&str>| -> Option<String> {
        audio_files
            .iter()
            .find_map(|f| getter(f).and_then(|s| clean_opt(Some(s))))
    };

    let network_name = first_nonempty(|f| f.network_name.as_deref())
        .or_else(|| all_companions.iter().find_map(|c| clean_opt(c.network_name.as_deref())))
        .or_else(|| existing.and_then(|e| e.network_name.clone()));
    let orientation_mode = first_nonempty(|f| f.orientation_mode.as_deref())
        .or_else(|| all_companions.iter().find_map(|c| clean_opt(c.orientation_mode.as_deref())))
        .or_else(|| existing.and_then(|e| e.orientation_mode.clone()));
    let battery_impact = first_nonempty(|f| f.battery_impact.as_deref())
        .or_else(|| all_companions.iter().find_map(|c| clean_opt(c.battery_impact.as_deref())))
        .or_else(|| existing.and_then(|e| e.battery_impact.clone()));
    let audio_source = first_nonempty(|f| f.audio_source.as_deref())
        .or_else(|| all_companions.iter().find_map(|c| clean_opt(c.audio_source.as_deref())))
        .or_else(|| existing.and_then(|e| e.audio_source.clone()));
    let pause_count_sum: u32 = if !audio_files.is_empty() {
        audio_files.iter().filter_map(|f| f.pause_count).sum()
    } else {
        all_companions.iter().filter_map(|c| c.pause_count).sum()
    };
    let has_pause_count = audio_files.iter().any(|f| f.pause_count.is_some())
        || all_companions.iter().any(|c| c.pause_count.is_some());
    let pause_count = has_pause_count
        .then_some(pause_count_sum)
        .or_else(|| existing.and_then(|e| e.pause_count));
    let audio_pruned = audio_files.iter().any(|f| f.audio_pruned)
        || all_companions.iter().any(|c| c.audio_pruned)
        || existing.map(|e| e.audio_pruned).unwrap_or(false);
    let codec = first_nonempty(|f| f.codec.as_deref())
        .or_else(|| all_companions.iter().find_map(|c| clean_opt(c.codec.as_deref())))
        .or_else(|| transcript_meta.as_ref().and_then(|tm| tm.codec.clone()))
        .or_else(|| existing.and_then(|e| e.codec.clone()));
    let container = first_nonempty(|f| f.container.as_deref())
        .or_else(|| all_companions.iter().find_map(|c| clean_opt(c.container.as_deref())))
        .or_else(|| existing.and_then(|e| e.container.clone()));
    let sample_rate_hz = audio_files
        .iter()
        .find_map(|f| f.sample_rate_hz)
        .or_else(|| all_companions.iter().find_map(|c| c.sample_rate_hz))
        .or_else(|| transcript_meta.as_ref().and_then(|tm| tm.sample_rate_hz))
        .or_else(|| existing.and_then(|e| e.sample_rate_hz));
    let channels = audio_files
        .iter()
        .find_map(|f| f.channels)
        .or_else(|| all_companions.iter().find_map(|c| c.channels))
        .or_else(|| transcript_meta.as_ref().and_then(|tm| tm.channels))
        .or_else(|| existing.and_then(|e| e.channels));
    let bitrate_bps = audio_files
        .iter()
        .find_map(|f| f.bitrate_bps)
        .or_else(|| all_companions.iter().find_map(|c| c.bitrate_bps))
        .or_else(|| existing.and_then(|e| e.bitrate_bps));
    let language = transcript_meta
        .as_ref()
        .and_then(|tm| tm.language.clone())
        .or_else(|| existing.and_then(|e| e.language.clone()));

    let hash_if_bounded = |p: &Path| -> Option<String> {
        let m = fs::symlink_metadata(p).ok()?;
        if !m.file_type().is_file() || m.file_type().is_symlink() || m.len() > MAX_HASH_VERIFY_BYTES {
            return None;
        }
        compute_file_sha256_hex(p).ok()
    };

    let transcript_sha256 = if has_transcript {
        if compute_missing_hashes {
            hash_if_bounded(&session_dir.join("transcript.json"))
        } else {
            existing.and_then(|e| e.transcript_sha256.clone())
        }
    } else {
        None
    };

    let summary_sha256 = if has_summary {
        if compute_missing_hashes {
            hash_if_bounded(&session_dir.join("summary.txt"))
        } else {
            existing.and_then(|e| e.summary_sha256.clone())
        }
    } else {
        None
    };

    let uploaded_at_ms = existing
        .and_then(|e| e.uploaded_at_ms)
        .or_else(|| uploaded_hints.iter().map(|h| h.timestamp_ms).find(|t| *t > 0));
    let source = existing
        .map(|e| e.source.clone())
        .filter(|s| !s.is_empty() && s != "legacy_scan")
        .unwrap_or_else(|| default_source.to_string());
    let display_name = phone_hint
        .and_then(|p| clean_opt(p.display_name.as_deref()))
        .or_else(|| existing.and_then(|e| e.display_name.clone()));
    let device_id = phone_hint
        .and_then(|p| clean_opt(p.device_id.as_deref()))
        .or_else(|| existing.and_then(|e| e.device_id.clone()));

    let mut record = AudioMetadataRecord {
        schema_version: AUDIO_METADATA_SCHEMA_VERSION,
        session_id: session_id.to_string(),
        display_name,
        source,
        device_id,
        recorded_at,
        recorded_at_ms,
        ended_at,
        total_duration_s: total_duration_s.map(round_millis),
        total_audio_bytes,
        primary_audio_file,
        audio_files,
        network_name,
        orientation_mode,
        battery_impact,
        codec,
        container,
        sample_rate_hz,
        channels,
        bitrate_bps,
        language,
        transcript_sha256,
        summary_sha256,
        uploaded_at_ms,
        processed_at_ms: processed_at_ms.or_else(|| existing.and_then(|e| e.processed_at_ms)),
        has_companion_metadata: has_companion_metadata
            || existing.map(|e| e.has_companion_metadata).unwrap_or(false),
        has_transcript,
        has_summary,
        audio_pruned,
        pause_count,
        audio_source,
        tags: Vec::new(),
        hindsight_document_id: hindsight_document_id_for(session_id),
    };
    record.tags = build_tags(&record);
    Ok(record)
}

/// Builds and atomically writes `audio_metadata.json` for a session directory.
pub fn persist_audio_metadata(
    session_dir: &Path,
    session_id: &str,
    default_source: &str,
    uploaded_hints: &[UploadedFileHint],
    phone_hint: Option<&PhoneManifestHint>,
    processed_at_ms: Option<u64>,
) -> Result<AudioMetadataRecord, String> {
    let existing = read_audio_metadata(session_dir)?;
    let record = assemble_audio_metadata(
        session_dir,
        session_id,
        AssembleMetadataParams {
            default_source,
            uploaded_hints,
            phone_hint,
            processed_at_ms,
            existing: existing.as_ref(),
            compute_missing_hashes: true,
        },
    )?;
    write_audio_metadata(session_dir, &record)
        .map_err(|e| format!("Failed to write {AUDIO_METADATA_FILENAME}: {e}"))?;
    Ok(record)
}

/// Loads `audio_metadata.json` when present, or synthesizes a read-only record without hashing audio bytes.
pub fn load_or_synthesize_audio_metadata(
    session_dir: &Path,
    session_id: &str,
    phone_hint: Option<&PhoneManifestHint>,
) -> Result<AudioMetadataRecord, String> {
    if let Some(mut saved) = read_audio_metadata(session_dir)? {
        if saved.session_id != session_id {
            return Err(format!(
                "Corrupt {AUDIO_METADATA_FILENAME}: session_id mismatch"
            ));
        }
        // Keep boolean artifact flags live if summary.txt or transcript.json arrived later.
        let is_regular = |p: &Path| {
            fs::symlink_metadata(p)
                .map(|m| m.file_type().is_file() && !m.file_type().is_symlink())
                .unwrap_or(false)
        };
        let live_transcript = is_regular(&session_dir.join("transcript.json"));
        let live_summary = is_regular(&session_dir.join("summary.txt"));
        saved.has_transcript = saved.has_transcript || live_transcript;
        saved.has_summary = saved.has_summary || live_summary;
        if let Some(ph) = phone_hint {
            if saved.display_name.is_none() {
                saved.display_name = clean_opt(ph.display_name.as_deref());
            }
            if saved.device_id.is_none() {
                saved.device_id = clean_opt(ph.device_id.as_deref());
            }
            if saved.recorded_at.is_none() {
                if let Some(ms) = ph.recorded_at_ms.filter(|m| *m > 0) {
                    saved.recorded_at = Some(format_epoch_ms_rfc3339(ms));
                    saved.recorded_at_ms = Some(ms);
                }
            }
        }
        if saved.hindsight_document_id.is_empty() {
            saved.hindsight_document_id = hindsight_document_id_for(session_id);
        }
        saved.tags = build_tags(&saved);
        return Ok(saved);
    }
    assemble_audio_metadata(
        session_dir,
        session_id,
        AssembleMetadataParams {
            default_source: "legacy_scan",
            uploaded_hints: &[],
            phone_hint,
            processed_at_ms: None,
            existing: None,
            compute_missing_hashes: false,
        },
    )
}

/// Fast, non-hashing summary read for `list_sessions`. Returns `(summary, error_msg)`.
pub fn read_session_metadata_summary(
    session_dir: &Path,
    session_id: &str,
) -> (Option<AudioMetadataSummary>, Option<String>) {
    match load_or_synthesize_audio_metadata(session_dir, session_id, None) {
        Ok(record) => {
            if record.audio_files.is_empty() && !record.has_companion_metadata {
                (None, None)
            } else {
                (Some(record.to_summary()), None)
            }
        }
        Err(err) => (None, Some(err)),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn iso8601_roundtrips_utc_and_offsets_and_rejects_invalid_dates() {
        let utc_ms = parse_iso8601_to_epoch_ms("2026-12-15T10:30:00Z").unwrap();
        assert_eq!(format_epoch_ms_rfc3339(utc_ms), "2026-12-15T10:30:00Z");

        let offset_ms = parse_iso8601_to_epoch_ms("2026-12-15T18:30:00.250+08:00").unwrap();
        assert_eq!(offset_ms, utc_ms + 250);

        let neg_ms = parse_iso8601_to_epoch_ms("2026-12-15T05:30:00-05:00").unwrap();
        assert_eq!(neg_ms, utc_ms);

        for bad in [
            "",
            "2026-13-01T00:00:00Z",
            "2026-02-29T00:00:00Z",
            "2026-12-15T25:00:00Z",
            "not-a-date",
        ] {
            assert!(parse_iso8601_to_epoch_ms(bad).is_none(), "expected None for {bad}");
        }
    }

    #[test]
    fn persist_audio_metadata_maps_companion_parts_offsets_and_preserves_provenance() {
        let dir = TempDir::new().unwrap();
        let sdir = dir.path();
        fs::write(sdir.join("part_001.opus"), b"audio-part-1").unwrap();
        fs::write(sdir.join("part_002.opus"), b"audio-part-2").unwrap();
        fs::write(
            sdir.join("part_001.json"),
            r#"{
              "start": "2026-12-15T10:00:00+00:00",
              "end": "2026-12-15T10:02:00+00:00",
              "duration": 120,
              "pauseCount": 1,
              "fileSize": 12,
              "sessionId": "2026-12-15_lecture_01",
              "part": 1,
              "codec": "opus",
              "container": "ogg",
              "audioSource": "UNPROCESSED",
              "sampleRateHz": 16000,
              "channels": 1,
              "bitrateBps": 24000,
              "networkName": "Campus_5G",
              "orientationMode": "FACE_DOWN",
              "batteryImpact": "0.4%"
            }"#,
        )
        .unwrap();
        fs::write(
            sdir.join("part_002.json"),
            r#"{
              "start": "2026-12-15T10:02:00+00:00",
              "end": "2026-12-15T10:03:30+00:00",
              "duration": 90,
              "pauseCount": 0,
              "fileSize": 12,
              "sessionId": "2026-12-15_lecture_01",
              "part": 2,
              "codec": "opus",
              "container": "ogg",
              "sampleRateHz": 16000,
              "channels": 1,
              "bitrateBps": 24000,
              "networkName": "Campus_5G",
              "orientationMode": "FACE_DOWN"
            }"#,
        )
        .unwrap();

        let h1 = UploadedFileHint {
            filename: "part_001.opus".to_string(),
            sha256: compute_file_sha256_hex(&sdir.join("part_001.opus")).unwrap(),
            size_bytes: 12,
            verified: true,
            timestamp_ms: 1_797_330_000_000,
        };
        let saved = persist_audio_metadata(
            sdir,
            "2026-12-15_lecture_01",
            "phone_upload",
            &[h1],
            None,
            None,
        )
        .unwrap();
        assert_eq!(saved.source, "phone_upload");
        assert_eq!(saved.total_duration_s, Some(210.0));
        assert_eq!(saved.primary_audio_file.as_deref(), Some("part_001.opus"));
        assert_eq!(saved.network_name.as_deref(), Some("Campus_5G"));
        assert_eq!(saved.orientation_mode.as_deref(), Some("FACE_DOWN"));
        assert_eq!(saved.audio_files[0].start_offset_s, Some(0.0));
        assert_eq!(saved.audio_files[1].start_offset_s, Some(120.0));
        assert!(saved.audio_files[0].sha256_verified);
        assert!(saved.tags.contains(&"network:campus_5g".to_string()));
        assert_eq!(
            saved.hindsight_document_id,
            "audio-lifelog:2026-12-15_lecture_01"
        );

        let (p2, local) = saved.resolve_audio_for_offset(Some(135.0)).unwrap();
        assert_eq!(p2.filename, "part_002.opus");
        assert_eq!(local, Some(15.0));

        // Re-running after transcription preserves phone_upload source and recorded_at.
        fs::write(
            sdir.join("transcript.json"),
            r#"{"audio_duration_s":210.0,"language":"en","segments":[]}"#,
        )
        .unwrap();
        let after = persist_audio_metadata(
            sdir,
            "2026-12-15_lecture_01",
            "processing",
            &[],
            None,
            Some(1_797_331_000_000),
        )
        .unwrap();
        assert_eq!(after.source, "phone_upload");
        assert_eq!(after.recorded_at.as_deref(), Some("2026-12-15T10:00:00+00:00"));
        assert_eq!(after.language.as_deref(), Some("en"));
        assert!(after.transcript_sha256.is_some());
        assert_eq!(after.processed_at_ms, Some(1_797_331_000_000));
    }

    #[test]
    fn corrupt_audio_metadata_fails_loudly() {
        let dir = TempDir::new().unwrap();
        fs::write(dir.path().join(AUDIO_METADATA_FILENAME), "{bad json").unwrap();
        let (summary, err) = read_session_metadata_summary(dir.path(), "s_bad");
        assert!(summary.is_none());
        assert!(err.unwrap_or_default().contains("Corrupt audio_metadata.json"));
    }
}
