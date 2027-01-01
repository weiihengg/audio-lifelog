use serde::{Deserialize, Serialize};
use std::cmp::Ordering;

/// Supported external local open-source tools managed outside the app installer.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ToolId {
    Omlx,
    Hindsight,
    Ollama,
}

/// Static definition and safe manual update guidance for an external local tool.
///
/// The desktop workstation never auto-downloads or silently runs upgrades for these
/// tools; it only displays configured endpoints, optional version comparison, and
/// safe copyable Homebrew commands or official release URLs.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub struct ToolDefinition {
    pub id: ToolId,
    pub name: &'static str,
    pub default_endpoint: &'static str,
    pub releases_url: &'static str,
    pub github_releases_api: Option<&'static str>,
    pub homebrew_command: Option<&'static str>,
    pub update_note: &'static str,
}

pub const KNOWN_LOCAL_TOOLS: &[ToolDefinition] = &[
    ToolDefinition {
        id: ToolId::Omlx,
        name: "oMLX",
        default_endpoint: "http://127.0.0.1:8000/v1",
        releases_url: "https://github.com/jundot/omlx/releases",
        github_releases_api: Some("https://api.github.com/repos/jundot/omlx/releases/latest"),
        homebrew_command: None,
        update_note: "Apple Silicon MLX server. Download or upgrade from official releases.",
    },
    ToolDefinition {
        id: ToolId::Hindsight,
        name: "Hindsight",
        default_endpoint: "http://127.0.0.1:8888",
        releases_url: "https://github.com/vectorize-io/hindsight/releases",
        github_releases_api: Some("https://api.github.com/repos/vectorize-io/hindsight/releases/latest"),
        homebrew_command: None,
        update_note: "External long-term memory server. Update your self-hosted container or release.",
    },
    ToolDefinition {
        id: ToolId::Ollama,
        name: "Ollama",
        default_endpoint: "http://127.0.0.1:11434/v1",
        releases_url: "https://github.com/ollama/ollama/releases",
        github_releases_api: Some("https://api.github.com/repos/ollama/ollama/releases/latest"),
        homebrew_command: Some("brew upgrade ollama"),
        update_note: "Local LLM runtime. Upgrade via Homebrew or official installer.",
    },
];

pub fn lookup_tool(id: ToolId) -> Option<&'static ToolDefinition> {
    KNOWN_LOCAL_TOOLS.iter().find(|tool| tool.id == id)
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SemVer {
    pub major: u64,
    pub minor: u64,
    pub patch: u64,
    pub prerelease: Vec<PreId>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PreId {
    Numeric(u64),
    AlphaNum(String),
}

impl Ord for PreId {
    fn cmp(&self, other: &Self) -> Ordering {
        match (self, other) {
            (Self::Numeric(a), Self::Numeric(b)) => a.cmp(b),
            (Self::Numeric(_), Self::AlphaNum(_)) => Ordering::Less,
            (Self::AlphaNum(_), Self::Numeric(_)) => Ordering::Greater,
            (Self::AlphaNum(a), Self::AlphaNum(b)) => a.cmp(b),
        }
    }
}

impl PartialOrd for PreId {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

impl Ord for SemVer {
    fn cmp(&self, other: &Self) -> Ordering {
        self.major
            .cmp(&other.major)
            .then_with(|| self.minor.cmp(&other.minor))
            .then_with(|| self.patch.cmp(&other.patch))
            .then_with(|| match (self.prerelease.is_empty(), other.prerelease.is_empty()) {
                (true, true) => Ordering::Equal,
                (true, false) => Ordering::Greater,
                (false, true) => Ordering::Less,
                (false, false) => self.prerelease.cmp(&other.prerelease),
            })
    }
}

impl PartialOrd for SemVer {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

/// Parse a SemVer string (accepting an optional leading `v`/`V` and ignoring `+build` metadata).
/// Missing minor or patch segments default to `0` (e.g. `1.2` -> `1.2.0`).
pub fn parse_semver(raw: &str) -> Option<SemVer> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let without_v = trimmed
        .strip_prefix('v')
        .or_else(|| trimmed.strip_prefix('V'))
        .unwrap_or(trimmed);
    let without_build = without_v.split('+').next()?;
    let (core, pre_opt) = match without_build.split_once('-') {
        Some((c, p)) => (c, Some(p)),
        None => (without_build, None),
    };

    let core_parts: Vec<&str> = core.split('.').collect();
    if core_parts.is_empty() || core_parts.len() > 3 {
        return None;
    }
    let mut nums = [0u64; 3];
    for (idx, part) in core_parts.iter().enumerate() {
        if part.is_empty() || !part.bytes().all(|b| b.is_ascii_digit()) {
            return None;
        }
        nums[idx] = part.parse::<u64>().ok()?;
    }

    let mut prerelease = Vec::new();
    if let Some(pre) = pre_opt {
        if pre.is_empty() {
            return None;
        }
        for part in pre.split('.') {
            if part.is_empty()
                || !part
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b == b'-')
            {
                return None;
            }
            if part.bytes().all(|b| b.is_ascii_digit()) {
                prerelease.push(PreId::Numeric(part.parse::<u64>().ok()?));
            } else {
                prerelease.push(PreId::AlphaNum(part.to_string()));
            }
        }
    }

    Some(SemVer {
        major: nums[0],
        minor: nums[1],
        patch: nums[2],
        prerelease,
    })
}

/// Compare two version strings using SemVer ordering. Returns `None` if either cannot be parsed.
pub fn compare_semver(left: &str, right: &str) -> Option<Ordering> {
    Some(parse_semver(left)?.cmp(&parse_semver(right)?))
}

/// Returns `true` strictly when `latest` is a valid SemVer newer than `current`.
pub fn is_newer_version(latest: &str, current: &str) -> bool {
    compare_semver(latest, current) == Some(Ordering::Greater)
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct UpstreamRelease {
    pub version: String,
    pub tag_name: String,
    pub html_url: String,
    pub prerelease: bool,
    pub published_at: Option<String>,
}

#[derive(Debug, Deserialize)]
struct GitHubReleasePayload {
    tag_name: String,
    #[serde(default)]
    html_url: String,
    #[serde(default)]
    draft: bool,
    #[serde(default)]
    prerelease: bool,
    #[serde(default)]
    published_at: Option<String>,
}

fn is_safe_github_release_url(url: &str) -> bool {
    let trimmed = url.trim();
    trimmed.starts_with("https://github.com/")
        && !trimmed.contains(' ')
        && !trimmed.contains('\n')
        && !trimmed.contains('\r')
        && !trimmed.contains('@')
}

fn convert_payload(payload: GitHubReleasePayload) -> Result<Option<UpstreamRelease>, String> {
    if payload.draft {
        return Ok(None);
    }
    let tag = payload.tag_name.trim();
    if parse_semver(tag).is_none() {
        return Err(format!("Invalid release tag version: '{tag}'"));
    }
    if !is_safe_github_release_url(&payload.html_url) {
        return Err("Refused unsafe upstream release URL (expected https://github.com/)".to_string());
    }
    let version = tag
        .strip_prefix('v')
        .or_else(|| tag.strip_prefix('V'))
        .unwrap_or(tag)
        .to_string();
    Ok(Some(UpstreamRelease {
        version,
        tag_name: tag.to_string(),
        html_url: payload.html_url.trim().to_string(),
        prerelease: payload.prerelease,
        published_at: payload.published_at,
    }))
}

/// Parse a single GitHub Releases API JSON object (`/releases/latest`).
pub fn parse_github_release_json(raw: &str) -> Result<Option<UpstreamRelease>, String> {
    let payload: GitHubReleasePayload =
        serde_json::from_str(raw).map_err(|e| format!("Invalid GitHub release JSON: {e}"))?;
    convert_payload(payload)
}

/// Parse a GitHub Releases list JSON array (`/releases`) and return the newest valid release.
pub fn parse_github_releases_list_json(
    raw: &str,
    include_prerelease: bool,
) -> Result<Option<UpstreamRelease>, String> {
    let payloads: Vec<GitHubReleasePayload> =
        serde_json::from_str(raw).map_err(|e| format!("Invalid GitHub releases list JSON: {e}"))?;

    let mut best: Option<(SemVer, UpstreamRelease)> = None;
    for payload in payloads {
        if payload.draft || (!include_prerelease && payload.prerelease) {
            continue;
        }
        if let Ok(Some(release)) = convert_payload(payload) {
            if let Some(sv) = parse_semver(&release.tag_name) {
                let replace = match &best {
                    None => true,
                    Some((best_sv, _)) => sv > *best_sv,
                };
                if replace {
                    best = Some((sv, release));
                }
            }
        }
    }
    Ok(best.map(|(_, r)| r))
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "kebab-case")]
pub enum UpdateAvailability {
    UpToDate,
    UpdateAvailable,
    UnknownCurrent,
}

/// Compare an optional local version against a parsed upstream release.
pub fn evaluate_update_availability(
    current_version: Option<&str>,
    latest: &UpstreamRelease,
) -> UpdateAvailability {
    let Some(current) = current_version.map(str::trim).filter(|s| !s.is_empty()) else {
        return UpdateAvailability::UnknownCurrent;
    };
    match compare_semver(&latest.tag_name, current) {
        Some(Ordering::Greater) => UpdateAvailability::UpdateAvailable,
        Some(_) => UpdateAvailability::UpToDate,
        None => UpdateAvailability::UnknownCurrent,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn known_local_tools_include_omlx_hindsight_and_ollama() {
        assert_eq!(KNOWN_LOCAL_TOOLS.len(), 3);
        let omlx = lookup_tool(ToolId::Omlx).expect("oMLX defined");
        assert_eq!(omlx.default_endpoint, "http://127.0.0.1:8000/v1");
        assert!(omlx.releases_url.starts_with("https://github.com/"));

        let hindsight = lookup_tool(ToolId::Hindsight).expect("Hindsight defined");
        assert_eq!(hindsight.default_endpoint, "http://127.0.0.1:8888");
        assert!(hindsight.releases_url.starts_with("https://github.com/"));

        let ollama = lookup_tool(ToolId::Ollama).expect("Ollama defined");
        assert_eq!(ollama.default_endpoint, "http://127.0.0.1:11434/v1");
        assert_eq!(ollama.homebrew_command, Some("brew upgrade ollama"));
    }

    #[test]
    fn parse_and_compare_semver_handles_prefixes_prereleases_and_build_metadata() {
        assert_eq!(compare_semver("v1.2.3", "1.2.3"), Some(Ordering::Equal));
        assert_eq!(compare_semver("1.2.4", "1.2.3"), Some(Ordering::Greater));
        assert_eq!(compare_semver("1.2.3", "1.2.4"), Some(Ordering::Less));
        assert_eq!(compare_semver("1.10.0", "1.2.0"), Some(Ordering::Greater));
        assert_eq!(compare_semver("1.2", "1.2.0"), Some(Ordering::Equal));
        assert_eq!(
            compare_semver("1.2.3+build.42", "1.2.3"),
            Some(Ordering::Equal)
        );
        assert!(is_newer_version("v0.5.0", "v0.5.0-beta.2"));
        assert!(is_newer_version("0.5.0-beta.10", "0.5.0-beta.2"));
        assert!(!is_newer_version("0.5.0-rc.1", "0.5.0"));
        assert_eq!(parse_semver(""), None);
        assert_eq!(parse_semver("not-a-version"), None);
        assert_eq!(parse_semver("1.2.3-"), None);
        assert_eq!(parse_semver("1.2.3.4"), None);
    }

    #[test]
    fn parse_github_release_json_parses_valid_and_rejects_unsafe_urls() {
        let valid = r#"{
            "tag_name": "v0.9.1",
            "html_url": "https://github.com/ollama/ollama/releases/tag/v0.9.1",
            "draft": false,
            "prerelease": false,
            "published_at": "2026-01-01T00:00:00Z"
        }"#;
        let parsed = parse_github_release_json(valid)
            .expect("valid release")
            .expect("not draft");
        assert_eq!(parsed.version, "0.9.1");
        assert_eq!(parsed.tag_name, "v0.9.1");
        assert!(!parsed.prerelease);

        let draft = r#"{
            "tag_name": "v0.9.2",
            "html_url": "https://github.com/ollama/ollama/releases/tag/v0.9.2",
            "draft": true
        }"#;
        assert_eq!(parse_github_release_json(draft).expect("draft ok"), None);

        let unsafe_url = r#"{
            "tag_name": "v0.9.3",
            "html_url": "http://evil.example.com/release",
            "draft": false
        }"#;
        assert!(parse_github_release_json(unsafe_url).is_err());

        let bad_tag = r#"{
            "tag_name": "nightly",
            "html_url": "https://github.com/ollama/ollama/releases/tag/nightly",
            "draft": false
        }"#;
        assert!(parse_github_release_json(bad_tag).is_err());
    }

    #[test]
    fn parse_github_releases_list_picks_newest_matching_channel() {
        let list = r#"[
            {
                "tag_name": "v1.0.0-beta.1",
                "html_url": "https://github.com/jundot/omlx/releases/tag/v1.0.0-beta.1",
                "draft": false,
                "prerelease": true
            },
            {
                "tag_name": "v0.8.0",
                "html_url": "https://github.com/jundot/omlx/releases/tag/v0.8.0",
                "draft": false,
                "prerelease": false
            },
            {
                "tag_name": "v0.9.0",
                "html_url": "https://github.com/jundot/omlx/releases/tag/v0.9.0",
                "draft": false,
                "prerelease": false
            },
            {
                "tag_name": "v2.0.0",
                "html_url": "https://github.com/jundot/omlx/releases/tag/v2.0.0",
                "draft": true,
                "prerelease": false
            }
        ]"#;

        let stable = parse_github_releases_list_json(list, false)
            .expect("list ok")
            .expect("stable found");
        assert_eq!(stable.tag_name, "v0.9.0");

        let beta = parse_github_releases_list_json(list, true)
            .expect("list ok")
            .expect("beta found");
        assert_eq!(beta.tag_name, "v1.0.0-beta.1");
    }

    #[test]
    fn evaluate_update_availability_handles_all_cases() {
        let latest = UpstreamRelease {
            version: "0.9.0".to_string(),
            tag_name: "v0.9.0".to_string(),
            html_url: "https://github.com/ollama/ollama/releases/tag/v0.9.0".to_string(),
            prerelease: false,
            published_at: None,
        };
        assert_eq!(
            evaluate_update_availability(Some("0.8.0"), &latest),
            UpdateAvailability::UpdateAvailable
        );
        assert_eq!(
            evaluate_update_availability(Some("v0.9.0"), &latest),
            UpdateAvailability::UpToDate
        );
        assert_eq!(
            evaluate_update_availability(Some("1.0.0"), &latest),
            UpdateAvailability::UpToDate
        );
        assert_eq!(
            evaluate_update_availability(None, &latest),
            UpdateAvailability::UnknownCurrent
        );
        assert_eq!(
            evaluate_update_availability(Some("invalid"), &latest),
            UpdateAvailability::UnknownCurrent
        );
    }
}
