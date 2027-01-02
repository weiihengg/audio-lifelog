use crate::storage::{is_safe_segment, write_atomic_bytes};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

pub const DEFAULT_MODEL_ID: &str = "whisper-large-v3-q5_0";
pub const DEFAULT_HF_BASE_URL: &str = "https://huggingface.co";
pub const MODELS_DIR_ENV_VAR: &str = "LIFELOG_MODELS_DIR";
pub const SELECTION_FILE_NAME: &str = "transcription_model.json";
/// Safety margin added to total download bytes when checking free disk space (64 MiB).
pub const DISK_SAFETY_MARGIN_BYTES: u64 = 64 * 1024 * 1024;
const PROGRESS_THROTTLE: Duration = Duration::from_millis(120);
const DOWNLOAD_CONNECT_TIMEOUT: Duration = Duration::from_secs(15);
const DOWNLOAD_READ_TIMEOUT: Duration = Duration::from_secs(60);
const DOWNLOAD_TOTAL_TIMEOUT: Duration = Duration::from_secs(30 * 60);
const TEMP_ROOT_DIR: &str = ".tmp";
const BACKUP_ROOT_DIR: &str = ".backups";
const ALLOWED_HF_HOST: &str = "huggingface.co";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ModelFamily {
    Whisper,
    Parakeet,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ModelDownloadState {
    NotDownloaded,
    Downloading,
    Verifying,
    Downloaded,
    Failed,
    Deleting,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ModelFileSpec {
    pub repo_id: String,
    pub revision: String,
    pub filename: String,
    pub size_bytes: u64,
    /// Pinned lowercase 64-hex SHA-256 digest. `None` indicates the hash has not
    /// been live-verified yet; downloads fail closed until a verified digest is pinned.
    pub sha256: Option<String>,
}

impl ModelFileSpec {
    pub fn resolve_url(&self, base_url: &str) -> String {
        let base = base_url.trim_end_matches('/');
        format!(
            "{base}/{}/resolve/{}/{}",
            self.repo_id, self.revision, self.filename
        )
    }
}

/// Validates that a model download base URL uses HTTPS on the allowed Hugging Face host.
/// In unit tests (`cfg(test)`), plain HTTP loopback URLs are allowed for local mock servers.
pub fn validate_base_url(base_url: &str) -> Result<String, String> {
    let trimmed = base_url.trim().trim_end_matches('/');
    let parsed = reqwest::Url::parse(trimmed)
        .map_err(|e| format!("Invalid model download base URL '{trimmed}': {e}"))?;
    let host = parsed
        .host_str()
        .ok_or_else(|| format!("Model download base URL '{trimmed}' is missing a host"))?;
    let scheme = parsed.scheme();

    #[cfg(test)]
    if scheme == "http" && (host == "127.0.0.1" || host == "localhost") {
        return Ok(trimmed.to_string());
    }

    if scheme != "https" {
        return Err(format!(
            "Model download base URL must use HTTPS (got '{scheme}://')"
        ));
    }
    if !host.eq_ignore_ascii_case(ALLOWED_HF_HOST) {
        return Err(format!(
            "Model download host '{host}' is not allowed (expected '{ALLOWED_HF_HOST}')"
        ));
    }
    Ok(trimmed.to_string())
}

/// Guards the active transcription command (`verify_audio.py`) against receiving an
/// incompatible GGML Hugging Face catalog ID until `transcribe-rs` is wired.
pub fn validate_legacy_whisper_model(
    requested: Option<&str>,
    catalog: &[ModelCatalogEntry],
) -> Result<Option<String>, String> {
    let Some(raw) = requested.map(str::trim).filter(|s| !s.is_empty()) else {
        return Ok(None);
    };
    if catalog.iter().any(|m| m.id == raw) {
        return Err(format!(
            "Model '{raw}' is a GGML catalog download for the upcoming native engine and cannot be passed to faster-whisper (verify_audio.py). Select a legacy profile (tiny, base, small, medium) in Settings → Transcription."
        ));
    }
    Ok(Some(raw.to_string()))
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ModelCatalogEntry {
    pub id: String,
    pub display_name: String,
    pub family: ModelFamily,
    pub family_label: String,
    pub language_count: u32,
    pub language_summary: String,
    pub benchmark_name: String,
    pub benchmark_source: String,
    pub wer_percent: f64,
    pub accuracy_percent: f64,
    pub quantized: bool,
    pub quantized_caveat: Option<String>,
    pub working_memory_label: String,
    pub min_ram_gb: u64,
    pub license: String,
    pub attribution: String,
    pub is_default: bool,
    pub highlight_tag: Option<String>,
    pub total_bytes: u64,
    pub hashes_verified: bool,
    pub files: Vec<ModelFileSpec>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HardwareFacts {
    pub os: String,
    pub arch: String,
    pub total_ram_bytes: u64,
    pub cpu_cores: usize,
    pub gpu_available: bool,
    pub gpu_label: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HardwareRecommendation {
    pub model_id: String,
    pub reason: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ModelProgressEvent {
    pub model_id: String,
    pub state: ModelDownloadState,
    pub percent: u8,
    pub downloaded_bytes: u64,
    pub total_bytes: u64,
    pub speed_bytes_per_sec: u64,
    pub eta_seconds: Option<u64>,
    pub error_code: Option<String>,
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ModelSelectionState {
    pub selected_model_id: Option<String>,
    pub needs_reselect: bool,
    pub migration_note: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct EngineStatus {
    pub native_inference_available: bool,
    pub engine_family: String,
    pub engine_version: String,
    pub update_strategy: String,
    pub note: String,
}

impl EngineStatus {
    pub fn current() -> Self {
        Self {
            native_inference_available: false,
            engine_family: "transcribe-rs (whisper.cpp / ONNX Runtime)".to_string(),
            engine_version: "0.3.12 (planned; not linked in offline build)".to_string(),
            update_strategy:
                "Pinned crate/runtime versions updated through normal app releases; model weights are managed independently in-app with SHA-256 verification."
                    .to_string(),
            note: "Local GGML model download and verification are active for the upcoming native engine. Active transcription still uses backend/verify_audio.py (faster-whisper) with legacy profiles (tiny, base, small, medium) until transcribe-rs is linked."
                .to_string(),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ModelStatusEntry {
    pub spec: ModelCatalogEntry,
    pub state: ModelDownloadState,
    pub percent: u8,
    pub downloaded_bytes: u64,
    pub speed_bytes_per_sec: u64,
    pub eta_seconds: Option<u64>,
    pub is_selected: bool,
    pub is_recommended: bool,
    pub recommendation_reason: Option<String>,
    pub needs_redownload: bool,
    pub error_code: Option<String>,
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ModelCatalogSnapshot {
    pub models: Vec<ModelStatusEntry>,
    pub selection: ModelSelectionState,
    pub hardware: HardwareFacts,
    pub recommendation: HardwareRecommendation,
    pub active_download_model_id: Option<String>,
    pub models_dir: String,
    pub engine_status: EngineStatus,
}

pub trait HardwareProbe: Send + Sync {
    fn probe(&self) -> HardwareFacts;
}

pub trait FreeSpaceProbe: Send + Sync {
    fn available_bytes(&self, path: &Path) -> Option<u64>;
}

pub trait ModelProgressSink: Send + Sync {
    fn emit(&self, event: ModelProgressEvent);
}

#[derive(Default)]
pub struct NoopProgressSink;

impl ModelProgressSink for NoopProgressSink {
    fn emit(&self, _event: ModelProgressEvent) {}
}

/// Curated static Hugging Face catalog (Whisper GGML weights are content-hash-pinned
/// at revision `main`; Parakeet weights remain honestly unverified/fail-closed).
pub fn curated_catalog() -> Vec<ModelCatalogEntry> {
    let whisper_repo = "ggerganov/whisper.cpp";
    let whisper_rev = "main";
    let whisper_attr = "OpenAI Whisper weights converted to GGML by ggerganov/whisper.cpp (MIT).";
    let benchmark_name = "LibriSpeech test-clean (100% − WER)";

    vec![
        ModelCatalogEntry {
            id: "whisper-tiny".to_string(),
            display_name: "Whisper Tiny".to_string(),
            family: ModelFamily::Whisper,
            family_label: "Whisper (99 languages)".to_string(),
            language_count: 99,
            language_summary: "99 languages (auto-detect)".to_string(),
            benchmark_name: benchmark_name.to_string(),
            benchmark_source: "whisper.cpp LibriSpeech benchmark".to_string(),
            wer_percent: 6.90,
            accuracy_percent: 93.10,
            quantized: false,
            quantized_caveat: None,
            working_memory_label: "~0.4 GB".to_string(),
            min_ram_gb: 2,
            license: "MIT".to_string(),
            attribution: whisper_attr.to_string(),
            is_default: false,
            highlight_tag: None,
            total_bytes: 77_691_713,
            hashes_verified: true,
            files: vec![ModelFileSpec {
                repo_id: whisper_repo.to_string(),
                revision: whisper_rev.to_string(),
                filename: "ggml-tiny.bin".to_string(),
                size_bytes: 77_691_713,
                sha256: Some(
                    "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21".to_string(),
                ),
            }],
        },
        ModelCatalogEntry {
            id: "whisper-base".to_string(),
            display_name: "Whisper Base".to_string(),
            family: ModelFamily::Whisper,
            family_label: "Whisper (99 languages)".to_string(),
            language_count: 99,
            language_summary: "99 languages (auto-detect)".to_string(),
            benchmark_name: benchmark_name.to_string(),
            benchmark_source: "whisper.cpp LibriSpeech benchmark".to_string(),
            wer_percent: 4.81,
            accuracy_percent: 95.19,
            quantized: false,
            quantized_caveat: None,
            working_memory_label: "~0.5 GB".to_string(),
            min_ram_gb: 4,
            license: "MIT".to_string(),
            attribution: whisper_attr.to_string(),
            is_default: false,
            highlight_tag: None,
            total_bytes: 147_951_465,
            hashes_verified: true,
            files: vec![ModelFileSpec {
                repo_id: whisper_repo.to_string(),
                revision: whisper_rev.to_string(),
                filename: "ggml-base.bin".to_string(),
                size_bytes: 147_951_465,
                sha256: Some(
                    "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe".to_string(),
                ),
            }],
        },
        ModelCatalogEntry {
            id: "whisper-small".to_string(),
            display_name: "Whisper Small".to_string(),
            family: ModelFamily::Whisper,
            family_label: "Whisper (99 languages)".to_string(),
            language_count: 99,
            language_summary: "99 languages (auto-detect)".to_string(),
            benchmark_name: benchmark_name.to_string(),
            benchmark_source: "whisper.cpp LibriSpeech benchmark".to_string(),
            wer_percent: 3.37,
            accuracy_percent: 96.63,
            quantized: false,
            quantized_caveat: None,
            working_memory_label: "~1.0 GB".to_string(),
            min_ram_gb: 6,
            license: "MIT".to_string(),
            attribution: whisper_attr.to_string(),
            is_default: false,
            highlight_tag: None,
            total_bytes: 487_601_967,
            hashes_verified: true,
            files: vec![ModelFileSpec {
                repo_id: whisper_repo.to_string(),
                revision: whisper_rev.to_string(),
                filename: "ggml-small.bin".to_string(),
                size_bytes: 487_601_967,
                sha256: Some(
                    "1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b".to_string(),
                ),
            }],
        },
        ModelCatalogEntry {
            id: "whisper-large-v3-turbo-q5_0".to_string(),
            display_name: "Whisper Large v3 Turbo (q5_0)".to_string(),
            family: ModelFamily::Whisper,
            family_label: "Whisper (99 languages)".to_string(),
            language_count: 99,
            language_summary: "99 languages (auto-detect)".to_string(),
            benchmark_name: benchmark_name.to_string(),
            benchmark_source: "whisper.cpp LibriSpeech benchmark".to_string(),
            wer_percent: 1.92,
            accuracy_percent: 98.08,
            quantized: true,
            quantized_caveat: Some(
                "q5_0 quantized; published WER is for reference weights.".to_string(),
            ),
            working_memory_label: "~2.1 GB".to_string(),
            min_ram_gb: 8,
            license: "MIT".to_string(),
            attribution: whisper_attr.to_string(),
            is_default: false,
            highlight_tag: None,
            total_bytes: 574_041_195,
            hashes_verified: true,
            files: vec![ModelFileSpec {
                repo_id: whisper_repo.to_string(),
                revision: whisper_rev.to_string(),
                filename: "ggml-large-v3-turbo-q5_0.bin".to_string(),
                size_bytes: 574_041_195,
                sha256: Some(
                    "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2".to_string(),
                ),
            }],
        },
        ModelCatalogEntry {
            id: DEFAULT_MODEL_ID.to_string(),
            display_name: "Whisper Large v3 (q5_0)".to_string(),
            family: ModelFamily::Whisper,
            family_label: "Whisper (99 languages)".to_string(),
            language_count: 99,
            language_summary: "99 languages (auto-detect)".to_string(),
            benchmark_name: benchmark_name.to_string(),
            benchmark_source: "whisper.cpp LibriSpeech benchmark".to_string(),
            wer_percent: 1.85,
            accuracy_percent: 98.15,
            quantized: true,
            quantized_caveat: Some(
                "q5_0 quantized; published WER is for reference weights.".to_string(),
            ),
            working_memory_label: "~3–4 GB".to_string(),
            min_ram_gb: 8,
            license: "MIT".to_string(),
            attribution: whisper_attr.to_string(),
            is_default: true,
            highlight_tag: Some("Default multilingual".to_string()),
            total_bytes: 1_081_140_203,
            hashes_verified: true,
            files: vec![ModelFileSpec {
                repo_id: whisper_repo.to_string(),
                revision: whisper_rev.to_string(),
                filename: "ggml-large-v3-q5_0.bin".to_string(),
                size_bytes: 1_081_140_203,
                sha256: Some(
                    "d75795ecff3f83b5faa89d1900604ad8c780abd5739fae406de19f23ecd98ad1".to_string(),
                ),
            }],
        },
        ModelCatalogEntry {
            id: "parakeet-tdt-0.6b-v3-int8".to_string(),
            display_name: "Parakeet TDT 0.6B v3 (int8)".to_string(),
            family: ModelFamily::Parakeet,
            family_label: "Parakeet (25 European languages)".to_string(),
            language_count: 25,
            language_summary: "25 European languages".to_string(),
            benchmark_name: benchmark_name.to_string(),
            benchmark_source: "NVIDIA parakeet-tdt-0.6b-v3 model card".to_string(),
            wer_percent: 1.93,
            accuracy_percent: 98.07,
            quantized: true,
            quantized_caveat: Some(
                "int8 ONNX export; published WER is for reference weights.".to_string(),
            ),
            working_memory_label: "~2 GB".to_string(),
            min_ram_gb: 8,
            license: "CC-BY-4.0".to_string(),
            attribution: "NVIDIA parakeet-tdt-0.6b-v3 (CC-BY-4.0); ONNX export by istupakov/parakeet-tdt-0.6b-v3-onnx."
                .to_string(),
            is_default: false,
            highlight_tag: Some("Fastest for English & 25 European languages".to_string()),
            total_bytes: 660_162_990,
            // SHA-256 digests are intentionally left unset until live-verified against Hugging Face.
            hashes_verified: false,
            files: vec![
                ModelFileSpec {
                    repo_id: "istupakov/parakeet-tdt-0.6b-v3-onnx".to_string(),
                    revision: "main".to_string(),
                    filename: "encoder-model.int8.onnx".to_string(),
                    size_bytes: 636_386_400,
                    sha256: None,
                },
                ModelFileSpec {
                    repo_id: "istupakov/parakeet-tdt-0.6b-v3-onnx".to_string(),
                    revision: "main".to_string(),
                    filename: "decoder_joint-model.int8.onnx".to_string(),
                    size_bytes: 23_543_873,
                    sha256: None,
                },
                ModelFileSpec {
                    repo_id: "istupakov/parakeet-tdt-0.6b-v3-onnx".to_string(),
                    revision: "main".to_string(),
                    filename: "nemo128.onnx".to_string(),
                    size_bytes: 138_778,
                    sha256: None,
                },
                ModelFileSpec {
                    repo_id: "istupakov/parakeet-tdt-0.6b-v3-onnx".to_string(),
                    revision: "main".to_string(),
                    filename: "vocab.txt".to_string(),
                    size_bytes: 93_939,
                    sha256: None,
                },
            ],
        },
    ]
}

pub fn is_valid_sha256_hex(value: &str) -> bool {
    value.len() == 64 && value.bytes().all(|b| b.is_ascii_hexdigit())
}

/// Validates manifest invariants: unique IDs, non-empty file lists, safe filenames,
/// positive sizes, exact total size, valid 64-hex SHA-256 whenever present, and
/// resolvable default target.
pub fn validate_catalog(entries: &[ModelCatalogEntry]) -> Result<(), String> {
    if entries.is_empty() {
        return Err("Model catalog must not be empty".to_string());
    }
    let mut seen = HashSet::new();
    let mut default_count = 0usize;

    for entry in entries {
        if !is_safe_segment(&entry.id) {
            return Err(format!("Unsafe model id '{}'", entry.id));
        }
        if !seen.insert(entry.id.as_str()) {
            return Err(format!("Duplicate model id '{}'", entry.id));
        }
        if entry.is_default {
            default_count += 1;
        }
        if entry.files.is_empty() {
            return Err(format!("Model '{}' has no files", entry.id));
        }
        let mut sum = 0u64;
        for file in &entry.files {
            if !is_safe_segment(&file.filename) {
                return Err(format!(
                    "Unsafe filename '{}' in model '{}'",
                    file.filename, entry.id
                ));
            }
            if file.size_bytes == 0 {
                return Err(format!(
                    "Zero byte size for '{}' in model '{}'",
                    file.filename, entry.id
                ));
            }
            if let Some(hash) = &file.sha256 {
                if !is_valid_sha256_hex(hash) {
                    return Err(format!(
                        "Invalid SHA-256 digest '{}' for '{}' in model '{}'",
                        hash, file.filename, entry.id
                    ));
                }
            }
            sum = sum
                .checked_add(file.size_bytes)
                .ok_or_else(|| format!("Total size overflow in model '{}'", entry.id))?;
        }
        if sum != entry.total_bytes {
            return Err(format!(
                "Model '{}' total_bytes ({}) does not match file sum ({sum})",
                entry.id, entry.total_bytes
            ));
        }
        let all_verified = entry.files.iter().all(|f| f.sha256.is_some());
        if entry.hashes_verified && !all_verified {
            return Err(format!(
                "Model '{}' is marked hashes_verified=true but has unverified files",
                entry.id
            ));
        }
    }

    if default_count > 1 {
        return Err("Model catalog must declare at most one default model".to_string());
    }
    Ok(())
}

/// Maps legacy settings values (`tiny`, `base`, `small`, `medium`, `large-v3-turbo`)
/// to canonical catalog IDs. Unknown IDs clear selection with a replacement prompt.
pub fn migrate_legacy_selection(
    raw: Option<&str>,
    catalog: &[ModelCatalogEntry],
) -> ModelSelectionState {
    let trimmed = raw.map(str::trim).filter(|s| !s.is_empty());
    let Some(value) = trimmed else {
        let default_id = catalog
            .iter()
            .find(|m| m.is_default)
            .or_else(|| catalog.iter().find(|m| m.id == DEFAULT_MODEL_ID))
            .map(|m| m.id.clone());
        return ModelSelectionState {
            selected_model_id: default_id,
            needs_reselect: false,
            migration_note: None,
        };
    };

    if catalog.iter().any(|m| m.id == value) {
        return ModelSelectionState {
            selected_model_id: Some(value.to_string()),
            needs_reselect: false,
            migration_note: None,
        };
    }

    let (mapped, note) = match value {
        "tiny" => (
            Some("whisper-tiny"),
            Some("Migrated legacy 'tiny' setting to Whisper Tiny."),
        ),
        "base" => (
            Some("whisper-base"),
            Some("Migrated legacy 'base' setting to Whisper Base."),
        ),
        "small" => (
            Some("whisper-small"),
            Some("Migrated legacy 'small' setting to Whisper Small."),
        ),
        "large-v3-turbo" => (
            Some("whisper-large-v3-turbo-q5_0"),
            Some("Migrated legacy 'large-v3-turbo' setting to Whisper Large v3 Turbo (q5_0)."),
        ),
        "medium" => (
            Some(DEFAULT_MODEL_ID),
            Some("Migrated legacy 'medium' setting to Whisper Large v3 (q5_0)."),
        ),
        _ => (
            None,
            Some("Previous transcription model is no longer available. Please choose a model."),
        ),
    };

    if let Some(target_id) = mapped {
        if catalog.iter().any(|m| m.id == target_id) {
            return ModelSelectionState {
                selected_model_id: Some(target_id.to_string()),
                needs_reselect: false,
                migration_note: note.map(str::to_string),
            };
        }
    }

    ModelSelectionState {
        selected_model_id: None,
        needs_reselect: true,
        migration_note: Some(
            "Previous transcription model is no longer available. Please choose a model."
                .to_string(),
        ),
    }
}

/// Pure hardware recommendation rule evaluator (first match wins, per spec).
pub fn recommend_model(
    facts: &HardwareFacts,
    catalog: &[ModelCatalogEntry],
) -> HardwareRecommendation {
    const GIB: u64 = 1024 * 1024 * 1024;
    let ram_gb = facts.total_ram_bytes / GIB;
    let has_model = |id: &str| catalog.iter().any(|m| m.id == id);

    let candidates: &[(&str, bool, &str)] = &[
        (
            "whisper-large-v3-q5_0",
            ram_gb >= 32,
            "Best multilingual accuracy on this laptop",
        ),
        (
            "whisper-large-v3-q5_0",
            ram_gb >= 16 && facts.gpu_available,
            "Best multilingual accuracy with GPU transcription",
        ),
        (
            "whisper-small",
            ram_gb > 8 && facts.gpu_available,
            "More accuracy with GPU acceleration",
        ),
        (
            "whisper-base",
            ram_gb > 4,
            "Balanced accuracy for this laptop",
        ),
        ("whisper-tiny", true, "Best fit for limited memory"),
    ];

    for (id, matches, reason) in candidates {
        if *matches && has_model(id) {
            return HardwareRecommendation {
                model_id: (*id).to_string(),
                reason: (*reason).to_string(),
            };
        }
    }

    let fallback = catalog
        .iter()
        .find(|m| m.is_default)
        .or_else(|| catalog.first())
        .map(|m| m.id.clone())
        .unwrap_or_else(|| DEFAULT_MODEL_ID.to_string());
    HardwareRecommendation {
        model_id: fallback,
        reason: "Default starting model".to_string(),
    }
}

pub struct SystemHardwareProbe;

impl HardwareProbe for SystemHardwareProbe {
    fn probe(&self) -> HardwareFacts {
        let total_ram_bytes = detect_system_ram_bytes();
        let cpu_cores = std::thread::available_parallelism()
            .map(|n| n.get())
            .unwrap_or(1);
        let os = std::env::consts::OS.to_string();
        let arch = std::env::consts::ARCH.to_string();
        // GPU acceleration is only treated as available when a native provider is actually built.
        HardwareFacts {
            os,
            arch,
            total_ram_bytes,
            cpu_cores,
            gpu_available: false,
            gpu_label: None,
        }
    }
}

fn detect_system_ram_bytes() -> u64 {
    #[cfg(target_os = "linux")]
    {
        if let Ok(meminfo) = fs::read_to_string("/proc/meminfo") {
            for line in meminfo.lines() {
                if let Some(rest) = line.strip_prefix("MemTotal:") {
                    if let Some(kb_str) = rest.split_whitespace().next() {
                        if let Ok(kb) = kb_str.parse::<u64>() {
                            return kb.saturating_mul(1024);
                        }
                    }
                }
            }
        }
    }
    #[cfg(target_os = "macos")]
    {
        if let Ok(out) = std::process::Command::new("sysctl")
            .args(["-n", "hw.memsize"])
            .output()
        {
            if let Ok(raw) = String::from_utf8(out.stdout) {
                if let Ok(bytes) = raw.trim().parse::<u64>() {
                    return bytes;
                }
            }
        }
    }
    8 * 1024 * 1024 * 1024
}

pub struct SystemFreeSpaceProbe;

impl FreeSpaceProbe for SystemFreeSpaceProbe {
    fn available_bytes(&self, path: &Path) -> Option<u64> {
        #[cfg(unix)]
        {
            let mut probe = path;
            while !probe.exists() {
                probe = probe.parent()?;
            }
            let out = std::process::Command::new("df")
                .args(["-Pk"])
                .arg(probe)
                .output()
                .ok()?;
            if !out.status.success() {
                return None;
            }
            let stdout = String::from_utf8(out.stdout).ok()?;
            let line = stdout.lines().nth(1)?;
            let avail_kb = line.split_whitespace().nth(3)?.parse::<u64>().ok()?;
            Some(avail_kb.saturating_mul(1024))
        }
        #[cfg(not(unix))]
        {
            let _ = path;
            None
        }
    }
}

pub fn default_models_dir(app_data_dir: &Path) -> PathBuf {
    if let Some(custom) = std::env::var_os(MODELS_DIR_ENV_VAR) {
        if !custom.is_empty() {
            return PathBuf::from(custom);
        }
    }
    app_data_dir.join("models")
}

#[derive(Debug)]
struct ActiveDownload {
    id: u64,
    model_id: String,
    cancel: Arc<AtomicBool>,
    cancel_notify: Arc<tokio::sync::Notify>,
    progress: ModelProgressEvent,
}

#[derive(Debug, Default)]
struct RuntimeState {
    next_download_id: u64,
    active_download: Option<ActiveDownload>,
    failed: HashMap<String, (String, String)>,
    transcribing_models: HashMap<String, usize>,
}

/// RAII guard preventing deletion of a model while a transcription job is using it.
pub struct TranscribingGuard {
    manager: Arc<ModelManager>,
    model_id: String,
}

impl Drop for TranscribingGuard {
    fn drop(&mut self) {
        self.manager.release_transcribing_model(&self.model_id);
    }
}

struct TempDirGuard {
    path: PathBuf,
    armed: bool,
}

impl TempDirGuard {
    fn new(path: PathBuf) -> Self {
        Self { path, armed: true }
    }

    fn disarm(&mut self) {
        self.armed = false;
    }
}

impl Drop for TempDirGuard {
    fn drop(&mut self) {
        if self.armed && self.path.exists() {
            let _ = fs::remove_dir_all(&self.path);
        }
    }
}

fn dir_size_bytes(path: &Path) -> u64 {
    let Ok(entries) = fs::read_dir(path) else {
        return 0;
    };
    let mut total: u64 = 0;
    for entry in entries.flatten() {
        let p = entry.path();
        if p.is_dir() {
            total = total.saturating_add(dir_size_bytes(&p));
        } else if let Ok(meta) = entry.metadata() {
            total = total.saturating_add(meta.len());
        }
    }
    total
}

pub struct ModelManager {
    models_dir: PathBuf,
    config_dir: PathBuf,
    base_url: String,
    catalog: Vec<ModelCatalogEntry>,
    free_space: Arc<dyn FreeSpaceProbe>,
    hardware_probe: Arc<dyn HardwareProbe>,
    runtime: Mutex<RuntimeState>,
    http_client: reqwest::Client,
    download_timeout: Duration,
}

impl ModelManager {
    pub fn new(models_dir: PathBuf, config_dir: PathBuf) -> Result<Self, String> {
        Self::with_dependencies(
            models_dir,
            config_dir,
            DEFAULT_HF_BASE_URL.to_string(),
            curated_catalog(),
            Arc::new(SystemFreeSpaceProbe),
            Arc::new(SystemHardwareProbe),
        )
    }

    pub fn with_dependencies(
        models_dir: PathBuf,
        config_dir: PathBuf,
        base_url: String,
        catalog: Vec<ModelCatalogEntry>,
        free_space: Arc<dyn FreeSpaceProbe>,
        hardware_probe: Arc<dyn HardwareProbe>,
    ) -> Result<Self, String> {
        validate_catalog(&catalog)?;
        let validated_base_url = validate_base_url(&base_url)?;
        let http_client = reqwest::Client::builder()
            .connect_timeout(DOWNLOAD_CONNECT_TIMEOUT)
            .read_timeout(DOWNLOAD_READ_TIMEOUT)
            .build()
            .map_err(|e| format!("Failed to initialize model download client: {e}"))?;
        Ok(Self {
            models_dir,
            config_dir,
            base_url: validated_base_url,
            catalog,
            free_space,
            hardware_probe,
            runtime: Mutex::new(RuntimeState::default()),
            http_client,
            download_timeout: DOWNLOAD_TOTAL_TIMEOUT,
        })
    }

    #[cfg(test)]
    pub fn set_download_timeout(&mut self, timeout: Duration) {
        self.download_timeout = timeout;
    }

    pub fn catalog(&self) -> &[ModelCatalogEntry] {
        &self.catalog
    }

    pub fn models_dir(&self) -> &Path {
        &self.models_dir
    }

    pub fn model_dir(&self, model_id: &str) -> Result<PathBuf, String> {
        if !is_safe_segment(model_id) {
            return Err(format!("Invalid model id '{model_id}'"));
        }
        Ok(self.models_dir.join(model_id))
    }

    fn temp_root(&self) -> PathBuf {
        self.models_dir.join(TEMP_ROOT_DIR)
    }

    fn backup_root(&self) -> PathBuf {
        self.models_dir.join(BACKUP_ROOT_DIR)
    }

    /// Restores any interrupted replace-existing swap backups stored outside `.tmp`.
    pub fn recover_interrupted_swaps(&self) {
        let backup_root = self.backup_root();
        if !backup_root.exists() {
            return;
        }
        if let Ok(entries) = fs::read_dir(&backup_root) {
            for entry in entries.flatten() {
                let bak_path = entry.path();
                let Some(name) = bak_path.file_name().and_then(|n| n.to_str()) else {
                    continue;
                };
                let Some((model_id, _nonce)) = name.split_once(".bak-") else {
                    continue;
                };
                if !is_safe_segment(model_id) {
                    continue;
                }
                let final_dir = self.models_dir.join(model_id);
                if !final_dir.exists() {
                    let _ = fs::rename(&bak_path, &final_dir);
                } else {
                    let _ = if bak_path.is_dir() {
                        fs::remove_dir_all(&bak_path)
                    } else {
                        fs::remove_file(&bak_path)
                    };
                }
            }
        }
        let _ = fs::remove_dir(&backup_root);
    }

    /// Best-effort cleanup of stale temp directories left by interrupted runs,
    /// plus recovery of any interrupted swap backups kept outside `.tmp`.
    pub fn cleanup_stale_temp_dirs(&self) {
        self.recover_interrupted_swaps();
        let tmp_root = self.temp_root();
        if !tmp_root.exists() {
            return;
        }
        if let Ok(entries) = fs::read_dir(&tmp_root) {
            for entry in entries.flatten() {
                let path = entry.path();
                let _ = if path.is_dir() {
                    fs::remove_dir_all(&path)
                } else {
                    fs::remove_file(&path)
                };
            }
        }
    }

    pub fn acquire_transcribing_guard(self: &Arc<Self>, model_id: &str) -> TranscribingGuard {
        let mut rt = self.runtime.lock().unwrap_or_else(|e| e.into_inner());
        *rt.transcribing_models
            .entry(model_id.to_string())
            .or_insert(0) += 1;
        drop(rt);
        TranscribingGuard {
            manager: Arc::clone(self),
            model_id: model_id.to_string(),
        }
    }

    fn release_transcribing_model(&self, model_id: &str) {
        let mut rt = self.runtime.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(count) = rt.transcribing_models.get_mut(model_id) {
            if *count <= 1 {
                rt.transcribing_models.remove(model_id);
            } else {
                *count -= 1;
            }
        }
    }

    pub fn is_transcribing(&self, model_id: &str) -> bool {
        // Fail closed on lock poison so active models are never deleted silently.
        self.runtime
            .lock()
            .map(|rt| rt.transcribing_models.get(model_id).copied().unwrap_or(0) > 0)
            .unwrap_or(true)
    }

    /// Re-hashes all installed files of a model against its pinned SHA-256 digests.
    pub fn verify_installed_model(&self, model_id: &str) -> Result<bool, String> {
        let entry = self
            .catalog
            .iter()
            .find(|m| m.id == model_id)
            .ok_or_else(|| format!("Unknown transcription model '{model_id}'"))?;
        if !entry.hashes_verified || entry.files.iter().any(|f| f.sha256.is_none()) {
            return Err(format!(
                "{} cannot be verified because its SHA-256 checksums are pending live verification.",
                entry.display_name
            ));
        }
        let dir = self.model_dir(model_id)?;
        if !dir.is_dir() {
            return Ok(false);
        }
        for file in &entry.files {
            let expected = file.sha256.as_deref().unwrap_or_default();
            let path = dir.join(&file.filename);
            let mut f = match File::open(&path) {
                Ok(f) => f,
                Err(_) => return Ok(false),
            };
            let mut hasher = Sha256::new();
            let mut buf = [0u8; 64 * 1024];
            let mut total: u64 = 0;
            loop {
                match std::io::Read::read(&mut f, &mut buf) {
                    Ok(0) => break,
                    Ok(n) => {
                        total = total.saturating_add(n as u64);
                        hasher.update(&buf[..n]);
                    }
                    Err(e) => {
                        return Err(format!("Failed to read '{}': {e}", file.filename));
                    }
                }
            }
            if total != file.size_bytes {
                return Ok(false);
            }
            let actual = hex::encode(hasher.finalize());
            if !actual.eq_ignore_ascii_case(expected) {
                return Ok(false);
            }
        }
        Ok(true)
    }

    fn selection_path(&self) -> PathBuf {
        self.config_dir.join(SELECTION_FILE_NAME)
    }

    pub fn load_selection(&self) -> ModelSelectionState {
        let path = self.selection_path();
        let Ok(text) = fs::read_to_string(&path) else {
            return migrate_legacy_selection(None, &self.catalog);
        };
        let Ok(value) = serde_json::from_str::<serde_json::Value>(&text) else {
            return migrate_legacy_selection(None, &self.catalog);
        };
        match value.get("selected_model_id") {
            Some(serde_json::Value::Null) => ModelSelectionState {
                selected_model_id: None,
                needs_reselect: true,
                migration_note: Some(
                    "Your previously selected model was deleted. Choose a model to transcribe."
                        .to_string(),
                ),
            },
            Some(serde_json::Value::String(s)) => {
                migrate_legacy_selection(Some(s.as_str()), &self.catalog)
            }
            _ => migrate_legacy_selection(None, &self.catalog),
        }
    }

    fn save_selection_value(&self, selected_model_id: Option<&str>) -> Result<(), String> {
        let payload = serde_json::json!({
            "selected_model_id": selected_model_id,
        });
        let bytes = serde_json::to_vec_pretty(&payload)
            .map_err(|e| format!("Failed to serialize model selection: {e}"))?;
        write_atomic_bytes(&self.selection_path(), &bytes, false)
            .map_err(|e| format!("Failed to persist model selection: {e}"))
    }

    pub fn select_model(&self, model_id: &str) -> Result<ModelSelectionState, String> {
        let trimmed = model_id.trim();
        let entry = self
            .catalog
            .iter()
            .find(|m| m.id == trimmed)
            .ok_or_else(|| format!("Unknown transcription model '{trimmed}'"))?;
        self.save_selection_value(Some(&entry.id))?;
        Ok(ModelSelectionState {
            selected_model_id: Some(entry.id.clone()),
            needs_reselect: false,
            migration_note: None,
        })
    }

    fn check_installed_files(&self, entry: &ModelCatalogEntry) -> (bool, bool) {
        let dir = self.models_dir.join(&entry.id);
        if !dir.is_dir() {
            return (false, false);
        }
        let mut any_present = false;
        for file in &entry.files {
            let path = dir.join(&file.filename);
            match fs::metadata(&path) {
                Ok(meta) if meta.is_file() => {
                    any_present = true;
                    if meta.len() != file.size_bytes {
                        return (false, true);
                    }
                }
                _ => {
                    return (false, any_present);
                }
            }
        }
        (true, false)
    }

    pub fn list_models(&self) -> Result<ModelCatalogSnapshot, String> {
        let selection = self.load_selection();
        let hardware = self.hardware_probe.probe();
        let recommendation = recommend_model(&hardware, &self.catalog);
        let rt = self
            .runtime
            .lock()
            .map_err(|_| "Model manager state lock poisoned".to_string())?;
        let active_download_model_id = rt.active_download.as_ref().map(|d| d.model_id.clone());

        let mut models = Vec::with_capacity(self.catalog.len());
        for entry in &self.catalog {
            let (installed, needs_redownload) = self.check_installed_files(entry);
            let mut state = if installed {
                ModelDownloadState::Downloaded
            } else {
                ModelDownloadState::NotDownloaded
            };
            let mut percent = if installed { 100 } else { 0 };
            let mut downloaded_bytes = if installed { entry.total_bytes } else { 0 };
            let mut speed_bytes_per_sec = 0;
            let mut eta_seconds = None;
            let mut error_code = None;
            let mut error_message = None;

            if let Some(active) = &rt.active_download {
                if active.model_id == entry.id {
                    state = active.progress.state;
                    percent = active.progress.percent;
                    downloaded_bytes = active.progress.downloaded_bytes;
                    speed_bytes_per_sec = active.progress.speed_bytes_per_sec;
                    eta_seconds = active.progress.eta_seconds;
                }
            } else if let Some((code, msg)) = rt.failed.get(&entry.id) {
                state = ModelDownloadState::Failed;
                error_code = Some(code.clone());
                error_message = Some(msg.clone());
            } else if needs_redownload {
                state = ModelDownloadState::Failed;
                error_code = Some("files_incomplete".to_string());
                error_message = Some(
                    "Installed model files are missing or truncated. Re-download to repair."
                        .to_string(),
                );
            }

            let is_recommended = recommendation.model_id == entry.id;
            let recommendation_reason = if is_recommended {
                Some(recommendation.reason.clone())
            } else {
                None
            };
            let is_selected = selection.selected_model_id.as_deref() == Some(entry.id.as_str());

            models.push(ModelStatusEntry {
                spec: entry.clone(),
                state,
                percent,
                downloaded_bytes,
                speed_bytes_per_sec,
                eta_seconds,
                is_selected,
                is_recommended,
                recommendation_reason,
                needs_redownload,
                error_code,
                error_message,
            });
        }

        Ok(ModelCatalogSnapshot {
            models,
            selection,
            hardware,
            recommendation,
            active_download_model_id,
            models_dir: self.models_dir.display().to_string(),
            engine_status: EngineStatus::current(),
        })
    }

    pub fn cancel_download(&self, model_id: &str) -> Result<(), String> {
        let mut rt = self
            .runtime
            .lock()
            .map_err(|_| "Model manager state lock poisoned".to_string())?;
        if let Some(active) = &rt.active_download {
            if active.model_id == model_id {
                active.cancel.store(true, Ordering::SeqCst);
                active.cancel_notify.notify_waiters();
                // Release the active slot immediately so a follow-up retry does not race
                // the cooperative stream loop and see "already in progress".
                rt.active_download = None;
                return Ok(());
            }
        }
        Err(format!("No active download for model '{model_id}'"))
    }

    pub fn delete_model(&self, model_id: &str) -> Result<ModelCatalogSnapshot, String> {
        let entry = self
            .catalog
            .iter()
            .find(|m| m.id == model_id)
            .ok_or_else(|| format!("Unknown transcription model '{model_id}'"))?;

        {
            let rt = self
                .runtime
                .lock()
                .map_err(|_| "Model manager state lock poisoned".to_string())?;
            if let Some(active) = &rt.active_download {
                if active.model_id == model_id {
                    return Err(format!(
                        "Cannot delete '{}' while it is downloading. Cancel the download first.",
                        entry.display_name
                    ));
                }
            }
            if rt.transcribing_models.get(model_id).copied().unwrap_or(0) > 0 {
                return Err(format!(
                    "Cannot delete '{}' while it is actively transcribing.",
                    entry.display_name
                ));
            }
        }

        let dir = self.model_dir(model_id)?;
        if dir.exists() {
            fs::remove_dir_all(&dir)
                .map_err(|e| format!("Failed to delete model files for '{}': {e}", entry.id))?;
        }
        if let Ok(mut rt) = self.runtime.lock() {
            rt.failed.remove(model_id);
        }

        let selection = self.load_selection();
        if selection.selected_model_id.as_deref() == Some(model_id) {
            self.save_selection_value(None)?;
        }
        self.list_models()
    }

    pub async fn download_model(
        &self,
        model_id: &str,
        sink: Arc<dyn ModelProgressSink>,
    ) -> Result<ModelProgressEvent, String> {
        let entry = self
            .catalog
            .iter()
            .find(|m| m.id == model_id)
            .cloned()
            .ok_or_else(|| format!("Unknown transcription model '{model_id}'"))?;

        if !entry.hashes_verified || entry.files.iter().any(|f| f.sha256.is_none()) {
            let msg = format!(
                "{} cannot be downloaded yet because its SHA-256 checksums are pending live verification.",
                entry.display_name
            );
            self.record_failure(&entry.id, "unverified_manifest", &msg, &sink, entry.total_bytes);
            return Err(msg);
        }

        let cancel_flag = Arc::new(AtomicBool::new(false));
        let cancel_notify = Arc::new(tokio::sync::Notify::new());
        let initial_event = ModelProgressEvent {
            model_id: entry.id.clone(),
            state: ModelDownloadState::Downloading,
            percent: 0,
            downloaded_bytes: 0,
            total_bytes: entry.total_bytes,
            speed_bytes_per_sec: 0,
            eta_seconds: None,
            error_code: None,
            error_message: None,
        };

        let my_download_id = {
            let mut rt = self
                .runtime
                .lock()
                .map_err(|_| "Model manager state lock poisoned".to_string())?;
            if let Some(active) = &rt.active_download {
                return Err(format!(
                    "Another model download is already in progress ('{}').",
                    active.model_id
                ));
            }
            rt.next_download_id = rt.next_download_id.wrapping_add(1);
            let id = rt.next_download_id;
            rt.failed.remove(&entry.id);
            rt.active_download = Some(ActiveDownload {
                id,
                model_id: entry.id.clone(),
                cancel: cancel_flag.clone(),
                cancel_notify: cancel_notify.clone(),
                progress: initial_event.clone(),
            });
            id
        };

        // Emit immediate start feedback.
        sink.emit(initial_event);

        // Register the cancel waiter before re-checking cancel_flag to avoid lost wakeups.
        let cancelled = cancel_notify.notified();
        tokio::pin!(cancelled);
        cancelled.as_mut().enable();

        let result = if cancel_flag.load(Ordering::SeqCst) {
            Err(("cancelled".to_string(), "Download cancelled.".to_string()))
        } else {
            let timeout_dur = self.download_timeout;
            tokio::select! {
                biased;
                _ = &mut cancelled => {
                    Err(("cancelled".to_string(), "Download cancelled.".to_string()))
                }
                timed = tokio::time::timeout(timeout_dur, self.run_download_inner(&entry, &cancel_flag, sink.as_ref())) => {
                    match timed {
                        Ok(res) => res,
                        Err(_) => Err((
                            "timeout".to_string(),
                            "Download timed out before completing.".to_string(),
                        )),
                    }
                }
            }
        };

        {
            if let Ok(mut rt) = self.runtime.lock() {
                if rt.active_download.as_ref().map(|d| d.id) == Some(my_download_id) {
                    rt.active_download = None;
                }
                match &result {
                    Ok(_) => {
                        rt.failed.remove(&entry.id);
                    }
                    Err((code, msg)) => {
                        if code != "cancelled" {
                            rt.failed
                                .insert(entry.id.clone(), (code.clone(), msg.clone()));
                        }
                    }
                }
            }
        }

        match result {
            Ok(ev) => {
                sink.emit(ev.clone());
                Ok(ev)
            }
            Err((code, msg)) => {
                let final_state = if code == "cancelled" {
                    ModelDownloadState::NotDownloaded
                } else {
                    ModelDownloadState::Failed
                };
                sink.emit(ModelProgressEvent {
                    model_id: entry.id.clone(),
                    state: final_state,
                    percent: 0,
                    downloaded_bytes: 0,
                    total_bytes: entry.total_bytes,
                    speed_bytes_per_sec: 0,
                    eta_seconds: None,
                    error_code: Some(code),
                    error_message: Some(msg.clone()),
                });
                Err(msg)
            }
        }
    }

    fn record_failure(
        &self,
        model_id: &str,
        code: &str,
        msg: &str,
        sink: &Arc<dyn ModelProgressSink>,
        total_bytes: u64,
    ) {
        if let Ok(mut rt) = self.runtime.lock() {
            rt.failed
                .insert(model_id.to_string(), (code.to_string(), msg.to_string()));
        }
        sink.emit(ModelProgressEvent {
            model_id: model_id.to_string(),
            state: ModelDownloadState::Failed,
            percent: 0,
            downloaded_bytes: 0,
            total_bytes,
            speed_bytes_per_sec: 0,
            eta_seconds: None,
            error_code: Some(code.to_string()),
            error_message: Some(msg.to_string()),
        });
    }

    fn update_active_progress(&self, event: &ModelProgressEvent) {
        if let Ok(mut rt) = self.runtime.lock() {
            if let Some(active) = &mut rt.active_download {
                if active.model_id == event.model_id {
                    active.progress = event.clone();
                }
            }
        }
    }

    async fn run_download_inner(
        &self,
        entry: &ModelCatalogEntry,
        cancel: &AtomicBool,
        sink: &dyn ModelProgressSink,
    ) -> Result<ModelProgressEvent, (String, String)> {
        fs::create_dir_all(&self.models_dir)
            .map_err(|e| ("io_error".to_string(), format!("Failed to create models folder: {e}")))?;

        let final_dir = self.models_dir.join(&entry.id);
        let existing_bytes = if final_dir.exists() {
            dir_size_bytes(&final_dir)
        } else {
            0
        };
        let required = entry
            .total_bytes
            .saturating_add(existing_bytes)
            .saturating_add(DISK_SAFETY_MARGIN_BYTES);
        if let Some(free) = self.free_space.available_bytes(&self.models_dir) {
            if free < required {
                return Err((
                    "insufficient_disk_space".to_string(),
                    format!(
                        "Not enough disk space. Required: {:.1} MiB, available: {:.1} MiB.",
                        required as f64 / (1024.0 * 1024.0),
                        free as f64 / (1024.0 * 1024.0)
                    ),
                ));
            }
        }

        let tmp_root = self.temp_root();
        fs::create_dir_all(&tmp_root)
            .map_err(|e| ("io_error".to_string(), format!("Failed to create staging folder: {e}")))?;
        let mut nonce = [0u8; 6];
        rand::thread_rng().fill_bytes(&mut nonce);
        let nonce_hex = hex::encode(nonce);
        let staging_dir = tmp_root.join(format!("{}-{nonce_hex}", entry.id));
        fs::create_dir_all(&staging_dir)
            .map_err(|e| ("io_error".to_string(), format!("Failed to create temp directory: {e}")))?;
        let mut staging_guard = TempDirGuard::new(staging_dir.clone());

        let result = self
            .stream_and_verify_files(entry, &staging_dir, cancel, sink)
            .await?;

        let backup_root = self.backup_root();
        let backup_dir = if final_dir.exists() {
            fs::create_dir_all(&backup_root)
                .map_err(|e| ("io_error".to_string(), format!("Failed to create backup folder: {e}")))?;
            let bak = backup_root.join(format!("{}.bak-{nonce_hex}", entry.id));
            fs::rename(&final_dir, &bak)
                .map_err(|e| ("io_error".to_string(), format!("Failed to replace existing model: {e}")))?;
            Some(bak)
        } else {
            None
        };

        if let Err(e) = fs::rename(&staging_dir, &final_dir) {
            if let Some(bak) = backup_dir {
                let _ = fs::rename(&bak, &final_dir);
                let _ = fs::remove_dir(&backup_root);
            }
            return Err((
                "io_error".to_string(),
                format!("Failed to finalize model directory: {e}"),
            ));
        }
        staging_guard.disarm();
        if let Some(bak) = backup_dir {
            let _ = fs::remove_dir_all(&bak);
            let _ = fs::remove_dir(&backup_root);
        }

        Ok(result)
    }

    async fn stream_and_verify_files(
        &self,
        entry: &ModelCatalogEntry,
        staging_dir: &Path,
        cancel: &AtomicBool,
        sink: &dyn ModelProgressSink,
    ) -> Result<ModelProgressEvent, (String, String)> {
        let start = Instant::now();
        let mut last_emit = Instant::now();
        let mut downloaded_total: u64 = 0;

        for file in &entry.files {
            if cancel.load(Ordering::SeqCst) {
                return Err(("cancelled".to_string(), "Download cancelled.".to_string()));
            }
            let expected_hash = file
                .sha256
                .as_deref()
                .ok_or_else(|| {
                    (
                        "unverified_manifest".to_string(),
                        format!("Missing pinned SHA-256 for '{}'.", file.filename),
                    )
                })?;

            let url = file.resolve_url(&self.base_url);
            let mut resp = self
                .http_client
                .get(&url)
                .send()
                .await
                .map_err(|e| ("network_error".to_string(), format!("Download failed: {e}")))?;

            if !resp.status().is_success() {
                return Err((
                    "http_error".to_string(),
                    format!(
                        "Server returned HTTP {} for '{}'.",
                        resp.status().as_u16(),
                        file.filename
                    ),
                ));
            }

            let target_path = staging_dir.join(&file.filename);
            let mut out = File::create(&target_path)
                .map_err(|e| ("io_error".to_string(), format!("Failed to write file: {e}")))?;
            let mut hasher = Sha256::new();
            let mut file_bytes: u64 = 0;

            while let Some(chunk) = resp
                .chunk()
                .await
                .map_err(|e| ("network_error".to_string(), format!("Stream interrupted: {e}")))?
            {
                if cancel.load(Ordering::SeqCst) {
                    return Err(("cancelled".to_string(), "Download cancelled.".to_string()));
                }
                file_bytes = file_bytes.saturating_add(chunk.len() as u64);
                if file_bytes > file.size_bytes {
                    return Err((
                        "size_mismatch".to_string(),
                        format!(
                            "Downloaded file '{}' exceeded expected size ({} bytes).",
                            file.filename, file.size_bytes
                        ),
                    ));
                }
                out.write_all(&chunk)
                    .map_err(|e| ("io_error".to_string(), format!("Disk write failed: {e}")))?;
                hasher.update(&chunk);
                downloaded_total = downloaded_total.saturating_add(chunk.len() as u64);

                if last_emit.elapsed() >= PROGRESS_THROTTLE {
                    let elapsed = start.elapsed().as_secs_f64().max(0.001);
                    let speed = (downloaded_total as f64 / elapsed) as u64;
                    let remaining = entry.total_bytes.saturating_sub(downloaded_total);
                    let eta = remaining.checked_div(speed);
                    let pct = downloaded_total
                        .saturating_mul(100)
                        .checked_div(entry.total_bytes)
                        .unwrap_or(0)
                        .min(99) as u8;
                    let ev = ModelProgressEvent {
                        model_id: entry.id.clone(),
                        state: ModelDownloadState::Downloading,
                        percent: pct,
                        downloaded_bytes: downloaded_total,
                        total_bytes: entry.total_bytes,
                        speed_bytes_per_sec: speed,
                        eta_seconds: eta,
                        error_code: None,
                        error_message: None,
                    };
                    self.update_active_progress(&ev);
                    sink.emit(ev);
                    last_emit = Instant::now();
                }
            }

            out.sync_all()
                .map_err(|e| ("io_error".to_string(), format!("Disk sync failed: {e}")))?;

            if file_bytes != file.size_bytes {
                return Err((
                    "size_mismatch".to_string(),
                    format!(
                        "Incomplete download for '{}': expected {} bytes, got {file_bytes} bytes.",
                        file.filename, file.size_bytes
                    ),
                ));
            }

            let verifying_ev = ModelProgressEvent {
                model_id: entry.id.clone(),
                state: ModelDownloadState::Verifying,
                percent: 99,
                downloaded_bytes: downloaded_total,
                total_bytes: entry.total_bytes,
                speed_bytes_per_sec: 0,
                eta_seconds: Some(0),
                error_code: None,
                error_message: None,
            };
            self.update_active_progress(&verifying_ev);
            sink.emit(verifying_ev);

            let actual_hash = hex::encode(hasher.finalize());
            if !actual_hash.eq_ignore_ascii_case(expected_hash) {
                return Err((
                    "checksum_mismatch".to_string(),
                    format!(
                        "Checksum verification failed for '{}'. The download was discarded for safety.",
                        file.filename
                    ),
                ));
            }
        }

        Ok(ModelProgressEvent {
            model_id: entry.id.clone(),
            state: ModelDownloadState::Downloaded,
            percent: 100,
            downloaded_bytes: entry.total_bytes,
            total_bytes: entry.total_bytes,
            speed_bytes_per_sec: 0,
            eta_seconds: Some(0),
            error_code: None,
            error_message: None,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::body::Body;
    use axum::extract::Path as AxumPath;
    use axum::http::{Response, StatusCode};
    use axum::routing::get;
    use axum::Router;
    use tempfile::TempDir;
    use tokio::net::TcpListener;

    struct FakeHardware(HardwareFacts);
    impl HardwareProbe for FakeHardware {
        fn probe(&self) -> HardwareFacts {
            self.0.clone()
        }
    }

    struct FakeFreeSpace(Option<u64>);
    impl FreeSpaceProbe for FakeFreeSpace {
        fn available_bytes(&self, _path: &Path) -> Option<u64> {
            self.0
        }
    }

    #[derive(Default)]
    struct CollectingSink(Mutex<Vec<ModelProgressEvent>>);
    impl ModelProgressSink for CollectingSink {
        fn emit(&self, event: ModelProgressEvent) {
            self.0.lock().unwrap().push(event);
        }
    }

    fn sha256_hex(bytes: &[u8]) -> String {
        let mut h = Sha256::new();
        h.update(bytes);
        hex::encode(h.finalize())
    }

    fn sample_catalog(payload: &[u8], sha_override: Option<String>) -> Vec<ModelCatalogEntry> {
        vec![ModelCatalogEntry {
            id: "test-model".to_string(),
            display_name: "Test Model".to_string(),
            family: ModelFamily::Whisper,
            family_label: "Whisper (99 languages)".to_string(),
            language_count: 99,
            language_summary: "99 languages".to_string(),
            benchmark_name: "LibriSpeech test-clean (100% − WER)".to_string(),
            benchmark_source: "test".to_string(),
            wer_percent: 2.0,
            accuracy_percent: 98.0,
            quantized: false,
            quantized_caveat: None,
            working_memory_label: "~0.1 GB".to_string(),
            min_ram_gb: 2,
            license: "MIT".to_string(),
            attribution: "test".to_string(),
            is_default: true,
            highlight_tag: Some("Default multilingual".to_string()),
            total_bytes: payload.len() as u64,
            hashes_verified: sha_override.is_some(),
            files: vec![ModelFileSpec {
                repo_id: "org/repo".to_string(),
                revision: "rev1".to_string(),
                filename: "model.bin".to_string(),
                size_bytes: payload.len() as u64,
                sha256: sha_override,
            }],
        }]
    }

    async fn spawn_mock_server(bytes: Vec<u8>) -> (String, tokio::task::JoinHandle<()>) {
        let app = Router::new().route(
            "/org/repo/resolve/rev1/:file",
            get(move |AxumPath(_file): AxumPath<String>| {
                let data = bytes.clone();
                async move {
                    Response::builder()
                        .status(StatusCode::OK)
                        .body(Body::from(data))
                        .unwrap()
                }
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let handle = tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        (format!("http://{addr}"), handle)
    }

    #[test]
    fn curated_catalog_passes_validation_and_keeps_parakeet_honestly_unverified() {
        let catalog = curated_catalog();
        validate_catalog(&catalog).expect("curated catalog must be valid");
        assert_eq!(catalog.len(), 6);
        let default = catalog.iter().find(|m| m.is_default).expect("default model");
        assert_eq!(default.id, DEFAULT_MODEL_ID);
        let parakeet = catalog
            .iter()
            .find(|m| m.id == "parakeet-tdt-0.6b-v3-int8")
            .expect("parakeet");
        assert!(!parakeet.hashes_verified);
        assert!(parakeet.files.iter().all(|f| f.sha256.is_none()));
        assert_eq!(parakeet.total_bytes, 660_162_990);
    }

    #[test]
    fn validate_catalog_rejects_bad_hash_and_traversal() {
        let mut bad_hash = sample_catalog(b"abc", Some("not-a-hash".to_string()));
        bad_hash[0].hashes_verified = true;
        assert!(validate_catalog(&bad_hash).is_err());

        let mut traversal = sample_catalog(b"abc", Some(sha256_hex(b"abc")));
        traversal[0].files[0].filename = "../evil.bin".to_string();
        assert!(validate_catalog(&traversal).is_err());
    }

    #[test]
    fn legacy_selection_migration_follows_spec_rules() {
        let catalog = curated_catalog();
        assert_eq!(
            migrate_legacy_selection(None, &catalog).selected_model_id.as_deref(),
            Some(DEFAULT_MODEL_ID)
        );
        assert_eq!(
            migrate_legacy_selection(Some("medium"), &catalog)
                .selected_model_id
                .as_deref(),
            Some(DEFAULT_MODEL_ID)
        );
        assert_eq!(
            migrate_legacy_selection(Some("tiny"), &catalog)
                .selected_model_id
                .as_deref(),
            Some("whisper-tiny")
        );
        assert_eq!(
            migrate_legacy_selection(Some("base"), &catalog)
                .selected_model_id
                .as_deref(),
            Some("whisper-base")
        );
        assert_eq!(
            migrate_legacy_selection(Some("small"), &catalog)
                .selected_model_id
                .as_deref(),
            Some("whisper-small")
        );
        assert_eq!(
            migrate_legacy_selection(Some("large-v3-turbo"), &catalog)
                .selected_model_id
                .as_deref(),
            Some("whisper-large-v3-turbo-q5_0")
        );
        let unknown = migrate_legacy_selection(Some("nonexistent-model"), &catalog);
        assert!(unknown.selected_model_id.is_none());
        assert!(unknown.needs_reselect);
    }

    #[test]
    fn hardware_recommendations_cover_every_rule_boundary() {
        let catalog = curated_catalog();
        let gib = 1024 * 1024 * 1024;
        let facts = |ram_gb: u64, gpu: bool| HardwareFacts {
            os: "linux".to_string(),
            arch: "x86_64".to_string(),
            total_ram_bytes: ram_gb * gib,
            cpu_cores: 8,
            gpu_available: gpu,
            gpu_label: None,
        };

        assert_eq!(
            recommend_model(&facts(32, false), &catalog).model_id,
            "whisper-large-v3-q5_0"
        );
        assert_eq!(
            recommend_model(&facts(16, true), &catalog).model_id,
            "whisper-large-v3-q5_0"
        );
        assert_eq!(
            recommend_model(&facts(12, true), &catalog).model_id,
            "whisper-small"
        );
        assert_eq!(
            recommend_model(&facts(16, false), &catalog).model_id,
            "whisper-base"
        );
        assert_eq!(
            recommend_model(&facts(4, true), &catalog).model_id,
            "whisper-tiny"
        );
    }

    #[tokio::test]
    async fn download_verify_atomic_install_and_delete_roundtrip() {
        let payload = b"hello local transcription model bytes".to_vec();
        let expected_sha = sha256_hex(&payload);
        let (base_url, server) = spawn_mock_server(payload.clone()).await;

        let tmp = TempDir::new().unwrap();
        let manager = Arc::new(
            ModelManager::with_dependencies(
                tmp.path().join("models"),
                tmp.path().join("config"),
                base_url,
                sample_catalog(&payload, Some(expected_sha)),
                Arc::new(FakeFreeSpace(Some(1024 * 1024 * 1024))),
                Arc::new(FakeHardware(HardwareFacts {
                    os: "linux".to_string(),
                    arch: "x86_64".to_string(),
                    total_ram_bytes: 16 * 1024 * 1024 * 1024,
                    cpu_cores: 8,
                    gpu_available: false,
                    gpu_label: None,
                })),
            )
            .unwrap(),
        );

        let sink = Arc::new(CollectingSink::default());
        let done = manager
            .download_model("test-model", sink.clone())
            .await
            .expect("download should succeed");
        assert_eq!(done.state, ModelDownloadState::Downloaded);
        assert_eq!(done.percent, 100);

        let events = sink.0.lock().unwrap();
        assert!(events.iter().any(|e| e.state == ModelDownloadState::Downloading));
        assert!(events.iter().any(|e| e.state == ModelDownloadState::Verifying));
        assert!(events.iter().any(|e| e.state == ModelDownloadState::Downloaded));
        drop(events);

        let installed = tmp.path().join("models").join("test-model").join("model.bin");
        assert_eq!(fs::read(&installed).unwrap(), payload);

        // Delete refused while actively transcribing.
        let guard = manager.acquire_transcribing_guard("test-model");
        assert!(manager.delete_model("test-model").is_err());
        drop(guard);

        // Delete succeeds when idle and clears selection.
        let after = manager.delete_model("test-model").unwrap();
        assert!(!installed.exists());
        assert!(after.selection.selected_model_id.is_none());

        server.abort();
    }

    #[tokio::test]
    async fn download_discards_checksum_mismatch_and_checks_disk_space() {
        let payload = b"corrupted payload".to_vec();
        let wrong_sha = "0".repeat(64);
        let (base_url, server) = spawn_mock_server(payload.clone()).await;

        let tmp = TempDir::new().unwrap();
        let mgr_low_space = ModelManager::with_dependencies(
            tmp.path().join("models_low"),
            tmp.path().join("config_low"),
            base_url.clone(),
            sample_catalog(&payload, Some(sha256_hex(&payload))),
            Arc::new(FakeFreeSpace(Some(1024))),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();
        let err = mgr_low_space
            .download_model("test-model", Arc::new(NoopProgressSink))
            .await
            .unwrap_err();
        assert!(err.contains("Not enough disk space"), "unexpected err: {err}");

        let mgr_bad_sha = ModelManager::with_dependencies(
            tmp.path().join("models_bad"),
            tmp.path().join("config_bad"),
            base_url,
            sample_catalog(&payload, Some(wrong_sha)),
            Arc::new(FakeFreeSpace(Some(1024 * 1024 * 1024))),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();
        let err = mgr_bad_sha
            .download_model("test-model", Arc::new(NoopProgressSink))
            .await
            .unwrap_err();
        assert!(err.contains("Checksum verification failed"), "unexpected err: {err}");
        assert!(!tmp.path().join("models_bad").join("test-model").exists());

        server.abort();
    }

    #[test]
    fn startup_cleanup_removes_stale_temp_dirs_and_detects_truncated_install() {
        let payload = b"1234567890".to_vec();
        let tmp = TempDir::new().unwrap();
        let models_dir = tmp.path().join("models");
        let stale = models_dir.join(TEMP_ROOT_DIR).join("test-model-stale");
        fs::create_dir_all(&stale).unwrap();
        fs::write(stale.join("partial.bin"), b"abc").unwrap();

        let installed_dir = models_dir.join("test-model");
        fs::create_dir_all(&installed_dir).unwrap();
        fs::write(installed_dir.join("model.bin"), b"123").unwrap();

        let manager = ModelManager::with_dependencies(
            models_dir.clone(),
            tmp.path().join("config"),
            "http://127.0.0.1:9".to_string(),
            sample_catalog(&payload, Some(sha256_hex(&payload))),
            Arc::new(FakeFreeSpace(None)),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();

        manager.cleanup_stale_temp_dirs();
        assert!(!stale.exists());

        let snapshot = manager.list_models().unwrap();
        assert!(snapshot.models[0].needs_redownload);
        assert_eq!(snapshot.models[0].state, ModelDownloadState::Failed);
    }

    #[tokio::test]
    async fn unverified_manifest_refuses_download_fail_closed() {
        let payload = b"unverified".to_vec();
        let tmp = TempDir::new().unwrap();
        let manager = ModelManager::with_dependencies(
            tmp.path().join("models"),
            tmp.path().join("config"),
            "http://127.0.0.1:9".to_string(),
            sample_catalog(&payload, None),
            Arc::new(FakeFreeSpace(None)),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();

        let err = manager
            .download_model("test-model", Arc::new(NoopProgressSink))
            .await
            .unwrap_err();
        assert!(err.contains("pending live verification"), "unexpected err: {err}");
    }

    #[test]
    fn validate_base_url_enforces_https_huggingface_allowlist() {
        assert_eq!(
            validate_base_url("https://huggingface.co/").unwrap(),
            "https://huggingface.co"
        );
        assert!(validate_base_url("http://huggingface.co").is_err());
        assert!(validate_base_url("https://evil.example.com").is_err());
    }

    #[test]
    fn validate_legacy_whisper_model_rejects_ggml_catalog_ids() {
        let catalog = curated_catalog();
        assert!(validate_legacy_whisper_model(Some("whisper-large-v3-q5_0"), &catalog).is_err());
        assert!(validate_legacy_whisper_model(Some("whisper-base"), &catalog).is_err());
        assert_eq!(
            validate_legacy_whisper_model(Some("base"), &catalog).unwrap(),
            Some("base".to_string())
        );
        assert_eq!(
            validate_legacy_whisper_model(None, &catalog).unwrap(),
            None
        );
    }

    #[test]
    fn explicit_null_and_corrupt_selection_json_reload() {
        let tmp = TempDir::new().unwrap();
        let cfg = tmp.path().join("config");
        fs::create_dir_all(&cfg).unwrap();
        let manager = ModelManager::with_dependencies(
            tmp.path().join("models"),
            cfg.clone(),
            "http://127.0.0.1:9".to_string(),
            curated_catalog(),
            Arc::new(FakeFreeSpace(None)),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();

        fs::write(
            cfg.join(SELECTION_FILE_NAME),
            r#"{"selected_model_id": null}"#,
        )
        .unwrap();
        let null_sel = manager.load_selection();
        assert!(null_sel.selected_model_id.is_none());
        assert!(null_sel.needs_reselect);

        fs::write(cfg.join(SELECTION_FILE_NAME), "{corrupt json").unwrap();
        let corrupt_sel = manager.load_selection();
        assert_eq!(
            corrupt_sel.selected_model_id.as_deref(),
            Some(DEFAULT_MODEL_ID)
        );
    }

    #[test]
    fn verify_installed_model_detects_same_size_corruption() {
        let payload = b"authentic-weights".to_vec();
        let tmp = TempDir::new().unwrap();
        let models_dir = tmp.path().join("models");
        let dir = models_dir.join("test-model");
        fs::create_dir_all(&dir).unwrap();
        fs::write(dir.join("model.bin"), &payload).unwrap();

        let manager = ModelManager::with_dependencies(
            models_dir,
            tmp.path().join("config"),
            "http://127.0.0.1:9".to_string(),
            sample_catalog(&payload, Some(sha256_hex(&payload))),
            Arc::new(FakeFreeSpace(None)),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();

        assert!(manager.verify_installed_model("test-model").unwrap());

        let mut corrupted = payload.clone();
        corrupted[0] ^= 0x01;
        fs::write(dir.join("model.bin"), &corrupted).unwrap();
        assert!(!manager.verify_installed_model("test-model").unwrap());
    }

    #[tokio::test]
    async fn replace_existing_swap_checks_combined_disk_space_and_recovers_backup_outside_tmp() {
        let old_payload = b"old-model-bytes-1234".to_vec();
        let new_payload = b"new-model-bytes-5678".to_vec();
        let (base_url, server) = spawn_mock_server(new_payload.clone()).await;

        let tmp = TempDir::new().unwrap();
        let models_dir = tmp.path().join("models");
        let existing_dir = models_dir.join("test-model");
        fs::create_dir_all(&existing_dir).unwrap();
        fs::write(existing_dir.join("model.bin"), &old_payload).unwrap();

        // Enough for new + margin, NOT enough for old + new + margin.
        let just_new_plus_margin =
            (new_payload.len() as u64) + DISK_SAFETY_MARGIN_BYTES + 1;
        let mgr_tight = ModelManager::with_dependencies(
            models_dir.clone(),
            tmp.path().join("config"),
            base_url.clone(),
            sample_catalog(&new_payload, Some(sha256_hex(&new_payload))),
            Arc::new(FakeFreeSpace(Some(just_new_plus_margin))),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();
        let err = mgr_tight
            .download_model("test-model", Arc::new(NoopProgressSink))
            .await
            .unwrap_err();
        assert!(err.contains("Not enough disk space"), "unexpected err: {err}");
        assert_eq!(fs::read(existing_dir.join("model.bin")).unwrap(), old_payload);

        // Enough for old + new + margin -> swap succeeds cleanly.
        let enough = (old_payload.len() as u64)
            + (new_payload.len() as u64)
            + DISK_SAFETY_MARGIN_BYTES
            + 1024;
        let mgr_ok = ModelManager::with_dependencies(
            models_dir.clone(),
            tmp.path().join("config"),
            base_url,
            sample_catalog(&new_payload, Some(sha256_hex(&new_payload))),
            Arc::new(FakeFreeSpace(Some(enough))),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();
        let done = mgr_ok
            .download_model("test-model", Arc::new(NoopProgressSink))
            .await
            .expect("swap should succeed");
        assert_eq!(done.state, ModelDownloadState::Downloaded);
        assert_eq!(fs::read(existing_dir.join("model.bin")).unwrap(), new_payload);
        assert!(!models_dir.join(BACKUP_ROOT_DIR).exists());

        // Simulated crash between rename #1 and rename #2: backup lives in .backups (outside .tmp).
        let backup_dir = models_dir.join(BACKUP_ROOT_DIR).join("test-model.bak-abc123");
        fs::create_dir_all(&backup_dir).unwrap();
        fs::remove_dir_all(&existing_dir).unwrap();
        fs::write(backup_dir.join("model.bin"), &old_payload).unwrap();

        mgr_ok.cleanup_stale_temp_dirs();
        assert!(existing_dir.exists(), "backup must be restored on startup");
        assert_eq!(fs::read(existing_dir.join("model.bin")).unwrap(), old_payload);
        assert!(!backup_dir.exists());

        server.abort();
    }

    async fn spawn_slow_mock_server() -> (String, tokio::task::JoinHandle<()>) {
        let app = Router::new().route(
            "/org/repo/resolve/rev1/:file",
            get(|| async {
                tokio::time::sleep(Duration::from_secs(5)).await;
                Response::builder()
                    .status(StatusCode::OK)
                    .body(Body::from(b"slow".to_vec()))
                    .unwrap()
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let handle = tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        (format!("http://{addr}"), handle)
    }

    #[tokio::test]
    async fn concurrent_download_rejected_and_cancel_releases_slot_immediately() {
        let payload = b"slow".to_vec();
        let (base_url, server) = spawn_slow_mock_server().await;
        let tmp = TempDir::new().unwrap();
        let manager = Arc::new(
            ModelManager::with_dependencies(
                tmp.path().join("models"),
                tmp.path().join("config"),
                base_url,
                sample_catalog(&payload, Some(sha256_hex(&payload))),
                Arc::new(FakeFreeSpace(None)),
                Arc::new(SystemHardwareProbe),
            )
            .unwrap(),
        );

        let mgr1 = Arc::clone(&manager);
        let t1 = tokio::spawn(async move {
            mgr1.download_model("test-model", Arc::new(NoopProgressSink))
                .await
        });

        // Wait until the first download acquires the active slot.
        tokio::time::sleep(Duration::from_millis(50)).await;

        // Second concurrent download must be rejected while first is active.
        let concurrent_err = manager
            .download_model("test-model", Arc::new(NoopProgressSink))
            .await
            .unwrap_err();
        assert!(
            concurrent_err.contains("already in progress"),
            "unexpected err: {concurrent_err}"
        );

        // Cancel immediately releases the slot so a follow-up retry can start without racing.
        manager.cancel_download("test-model").unwrap();
        let mgr2 = Arc::clone(&manager);
        let t2 = tokio::spawn(async move {
            mgr2.download_model("test-model", Arc::new(NoopProgressSink))
                .await
        });
        tokio::time::sleep(Duration::from_millis(50)).await;
        // Cancel retry too so the test completes immediately.
        manager.cancel_download("test-model").unwrap();

        let res1 = t1.await.unwrap();
        let res2 = t2.await.unwrap();
        assert!(
            res1.unwrap_err().to_lowercase().contains("cancel"),
            "first task should be cancelled"
        );
        assert!(
            res2.unwrap_err().to_lowercase().contains("cancel"),
            "retry task should have started and then been cancelled, not rejected as already in progress"
        );

        server.abort();
    }

    #[tokio::test]
    async fn download_times_out_on_slow_drip_stream() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            if let Ok((mut socket, _)) = listener.accept().await {
                let mut req_buf = [0u8; 1024];
                let _ = socket.read(&mut req_buf).await;
                let headers = "HTTP/1.1 200 OK\r\nContent-Length: 20\r\nConnection: close\r\n\r\n";
                if socket.write_all(headers.as_bytes()).await.is_err() {
                    return;
                }
                for _ in 0..20 {
                    tokio::time::sleep(Duration::from_millis(80)).await;
                    if socket.write_all(b"x").await.is_err() {
                        return;
                    }
                    let _ = socket.flush().await;
                }
            }
        });

        let payload = vec![b'x'; 20];
        let tmp = TempDir::new().unwrap();
        let mut manager = ModelManager::with_dependencies(
            tmp.path().join("models"),
            tmp.path().join("config"),
            format!("http://{addr}"),
            sample_catalog(&payload, Some(sha256_hex(&payload))),
            Arc::new(FakeFreeSpace(Some(1024 * 1024 * 1024))),
            Arc::new(SystemHardwareProbe),
        )
        .unwrap();
        manager.set_download_timeout(Duration::from_millis(120));

        let err = manager
            .download_model("test-model", Arc::new(NoopProgressSink))
            .await
            .unwrap_err();
        assert!(
            err.to_lowercase().contains("timed out"),
            "expected overall timeout error on slow-drip stream, got: {err}"
        );
        // Active slot must be released and staging directory cleaned up.
        assert!(manager.list_models().unwrap().active_download_model_id.is_none());
        let tmp_root = tmp.path().join("models").join(".tmp");
        let remaining = if tmp_root.exists() {
            fs::read_dir(&tmp_root).unwrap().count()
        } else {
            0
        };
        assert_eq!(remaining, 0, "staging temp dir should be cleaned up after timeout");

        server.abort();
    }
}
