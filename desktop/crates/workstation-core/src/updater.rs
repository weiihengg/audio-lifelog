use serde::Serialize;
use sha2::{Digest, Sha256};
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

pub const ALLOWED_DOWNLOAD_PREFIX: &str =
    "https://github.com/weiihengg/audio-lifelog/releases/download/";
pub const ALLOWED_REDIRECT_HOSTS: &[&str] = &[
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
];
pub const MAX_INSTALLER_BYTES: u64 = 512 * 1024 * 1024; // 512 MiB safety cap
pub const HOMEBREW_BIN: &str = "/opt/homebrew/bin/brew";
pub const HOMEBREW_STABLE_CASK: &str = "audio-lifelog";
pub const HOMEBREW_BETA_CASK: &str = "audio-lifelog@beta";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "kebab-case")]
pub enum InstallMode {
    Homebrew,
    DirectDmg,
    Nsis,
    AppImage,
}

#[derive(Debug, Clone, Serialize)]
pub struct UpdateInstallResult {
    pub status: String,
    pub mode: InstallMode,
    pub message: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MacosInstallPlan {
    Homebrew { cask: &'static str, brew_bin: PathBuf },
    DirectDmg { app_bundle: PathBuf },
}

/// Normalize an optional SHA-256 digest (accepts raw hex or `"sha256:<hex>"`).
/// Returns `Ok(None)` when absent/empty, or `Ok(Some(lowercase_64_hex))`.
pub fn normalize_sha256(raw: Option<&str>) -> Result<Option<String>, String> {
    let Some(trimmed) = raw.map(str::trim).filter(|s| !s.is_empty()) else {
        return Ok(None);
    };
    let hex_part = trimmed
        .strip_prefix("sha256:")
        .or_else(|| trimmed.strip_prefix("SHA256:"))
        .unwrap_or(trimmed);
    if hex_part.len() != 64 || !hex_part.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err("Invalid SHA-256 checksum format from release metadata".to_string());
    }
    Ok(Some(hex_part.to_ascii_lowercase()))
}

/// Validate that a desktop update download URL points strictly to an HTTPS release
/// asset on `github.com/weiihengg/audio-lifelog/releases/download/` with no userinfo,
/// traversal segments (raw or percent-encoded), query/fragment injection, whitespace,
/// or disallowed file extension.
pub fn validate_download_url(url: &str, allowed_exts: &[&str]) -> Result<String, String> {
    let trimmed = url.trim();
    if trimmed.is_empty() {
        return Err("Update download URL is empty".to_string());
    }
    let Some(rest) = trimmed.strip_prefix(ALLOWED_DOWNLOAD_PREFIX) else {
        return Err(
            "Update downloads are restricted to official Audio-Lifelog GitHub Releases".to_string(),
        );
    };
    let rest_lower = rest.to_ascii_lowercase();
    if rest.is_empty()
        || rest.contains('?')
        || rest.contains('#')
        || rest.contains('@')
        || rest.contains('\\')
        || rest.contains('\0')
        || rest.contains('\n')
        || rest.contains('\r')
        || rest.contains(' ')
        || rest.contains('\t')
        || rest_lower.contains("%25")
        || rest_lower.contains("%2e")
        || rest_lower.contains("%2f")
        || rest_lower.contains("%3f")
        || rest_lower.contains("%23")
        || rest_lower.contains("%40")
        || rest_lower.contains("%5c")
    {
        return Err("Update download URL contains disallowed characters".to_string());
    }
    let segments: Vec<&str> = rest.split('/').collect();
    if segments.len() < 2 || segments.iter().any(|s| s.is_empty() || *s == "." || *s == "..") {
        return Err("Update download URL must include a release tag and asset filename".to_string());
    }
    let filename = segments[segments.len() - 1].to_ascii_lowercase();
    if !allowed_exts
        .iter()
        .any(|ext| filename.ends_with(&ext.to_ascii_lowercase()))
    {
        return Err(format!(
            "Unsupported update installer format (expected {})",
            allowed_exts.join(", ")
        ));
    }
    Ok(trimmed.to_string())
}

/// Return the allowed installer extensions for the current compile target.
pub fn current_platform_exts() -> &'static [&'static str] {
    #[cfg(target_os = "macos")]
    {
        &[".dmg"]
    }
    #[cfg(target_os = "windows")]
    {
        &[".exe"]
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        &[".appimage"]
    }
}

/// Compute a lowercase hex SHA-256 digest of a slice.
pub fn sha256_hex(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    hex::encode(hasher.finalize())
}

/// Sanitize a downloaded installer filename to a single safe basename and preserve
/// an allowed extension derived from the validated URL.
pub fn safe_asset_filename(url: &str, preferred: Option<&str>, allowed_exts: &[&str]) -> String {
    let url_name = url.rsplit('/').next().unwrap_or("audio-lifelog-update");
    let candidate = preferred
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(url_name);
    let cleaned: String = candidate
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') {
                c
            } else {
                '_'
            }
        })
        .collect();
    let stripped = cleaned.trim_matches('.');
    let base = if stripped.is_empty() {
        "audio-lifelog-update".to_string()
    } else {
        stripped.to_string()
    };
    let lower = base.to_ascii_lowercase();
    if allowed_exts
        .iter()
        .any(|ext| lower.ends_with(&ext.to_ascii_lowercase()))
    {
        return base;
    }
    // Preserve the validated extension from the URL if the preferred label omitted or changed it.
    let url_lower = url_name.to_ascii_lowercase();
    if let Some(ext) = allowed_exts
        .iter()
        .find(|ext| url_lower.ends_with(&ext.to_ascii_lowercase()))
    {
        format!("{base}{ext}")
    } else {
        base
    }
}

/// Create a unique, private (`0o700` on Unix) temp directory for staging an update download.
pub fn create_staging_dir(base_temp: &Path) -> Result<PathBuf, String> {
    fs::create_dir_all(base_temp)
        .map_err(|e| format!("Failed to access temporary directory: {e}"))?;
    let ts = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let pid = std::process::id();
    let dir = base_temp.join(format!("audio-lifelog-update-{pid}-{ts}"));
    #[cfg(unix)]
    {
        use std::os::unix::fs::DirBuilderExt;
        fs::DirBuilder::new()
            .mode(0o700)
            .create(&dir)
            .map_err(|e| format!("Failed to create temporary update folder: {e}"))?;
    }
    #[cfg(not(unix))]
    {
        fs::create_dir(&dir)
            .map_err(|e| format!("Failed to create temporary update folder: {e}"))?;
    }
    Ok(dir)
}

/// Build an HTTPS-only `reqwest::Client` whose redirects are restricted to GitHub
/// release asset hosts.
pub fn build_updater_http_client() -> Result<reqwest::Client, String> {
    let policy = reqwest::redirect::Policy::custom(|attempt| {
        if attempt.previous().len() >= 5 {
            return attempt.error("Too many redirects while downloading update");
        }
        let url = attempt.url();
        let host = url.host_str().unwrap_or("");
        let is_https = url.scheme() == "https";
        let host_allowed = ALLOWED_REDIRECT_HOSTS
            .iter()
            .any(|allowed| host.eq_ignore_ascii_case(allowed));
        if is_https && host_allowed {
            attempt.follow()
        } else {
            attempt.error("Update download redirected to a disallowed host or non-HTTPS URL")
        }
    });
    reqwest::Client::builder()
        .https_only(true)
        .redirect(policy)
        .timeout(std::time::Duration::from_secs(300))
        .build()
        .map_err(|e| format!("Failed to initialize update HTTP client: {e}"))
}

/// Download an installer to `dest_path` using `client`, streaming chunks directly to disk
/// while hashing incrementally with SHA-256 and enforcing `MAX_INSTALLER_BYTES`.
/// Fails closed if `expected_sha256` is missing or invalid. Removes `dest_path` on any error.
pub async fn download_to_path(
    client: &reqwest::Client,
    url: &str,
    dest_path: &Path,
    expected_sha256: Option<&str>,
) -> Result<u64, String> {
    let expected = normalize_sha256(expected_sha256)?.ok_or_else(|| {
        "Update refused: release metadata is missing a required SHA-256 checksum".to_string()
    })?;
    let mut resp = client
        .get(url)
        .header("User-Agent", "Audio-Lifelog-Workstation-Updater")
        .send()
        .await
        .map_err(|e| format!("Failed to download update: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("Update download returned HTTP {}", resp.status()));
    }
    if let Some(len) = resp.content_length() {
        if len > MAX_INSTALLER_BYTES {
            return Err("Update installer exceeds maximum allowed size".to_string());
        }
    }
    if let Some(parent) = dest_path.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| format!("Failed to create update directory: {e}"))?;
    }
    let file = fs::File::create(dest_path)
        .map_err(|e| format!("Failed to create update installer file: {e}"))?;
    let mut writer = std::io::BufWriter::new(file);
    let mut hasher = Sha256::new();
    let mut total_bytes: u64 = 0;

    let stream_result: Result<(), String> = async {
        use std::io::Write;
        while let Some(chunk) = resp
            .chunk()
            .await
            .map_err(|e| format!("Failed to read update download: {e}"))?
        {
            total_bytes = total_bytes.saturating_add(chunk.len() as u64);
            if total_bytes > MAX_INSTALLER_BYTES {
                return Err("Update installer exceeds maximum allowed size".to_string());
            }
            hasher.update(&chunk);
            writer
                .write_all(&chunk)
                .map_err(|e| format!("Failed to write update installer: {e}"))?;
        }
        writer
            .flush()
            .map_err(|e| format!("Failed to flush update installer: {e}"))?;
        Ok(())
    }
    .await;

    drop(writer);
    if let Err(err) = stream_result {
        let _ = fs::remove_file(dest_path);
        return Err(err);
    }
    if total_bytes == 0 {
        let _ = fs::remove_file(dest_path);
        return Err("Downloaded update installer was empty".to_string());
    }
    let actual = hex::encode(hasher.finalize());
    if actual != expected {
        let _ = fs::remove_file(dest_path);
        return Err(format!(
            "Update integrity check failed (expected SHA-256 {expected}, got {actual})"
        ));
    }
    Ok(total_bytes)
}

/// Download a verified official GitHub Release installer into a staging directory.
pub async fn download_verified_asset(
    url: &str,
    asset_name: Option<&str>,
    expected_sha256: Option<&str>,
    allowed_exts: &[&str],
) -> Result<(PathBuf, PathBuf), String> {
    let valid_url = validate_download_url(url, allowed_exts)?;
    let filename = safe_asset_filename(&valid_url, asset_name, allowed_exts);
    let staging_dir = create_staging_dir(&std::env::temp_dir())?;
    let installer_path = staging_dir.join(filename);
    let client = build_updater_http_client()?;
    if let Err(err) = download_to_path(&client, &valid_url, &installer_path, expected_sha256).await {
        let _ = fs::remove_dir_all(&staging_dir);
        return Err(err);
    }
    Ok((staging_dir, installer_path))
}

/// Resolve the enclosing macOS `.app` bundle path from an executable path such as
/// `/Applications/Audio-Lifelog Workstation.app/Contents/MacOS/audio-lifelog-workstation`.
pub fn resolve_macos_app_bundle(exe_path: &Path) -> Option<PathBuf> {
    exe_path
        .ancestors()
        .find(|p| p.extension().and_then(|e| e.to_str()) == Some("app"))
        .map(Path::to_path_buf)
}

/// Return true if a directory appears writable by the current user by attempting
/// to create and immediately remove a tiny hidden probe file.
pub fn is_dir_writable(dir: &Path) -> bool {
    let ts = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let probe = dir.join(format!(".audio-lifelog-write-probe-{}-{ts}", std::process::id()));
    match fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&probe)
    {
        Ok(_) => {
            let _ = fs::remove_file(&probe);
            true
        }
        Err(_) => false,
    }
}

/// Preflight check executed **before** downloading an installer or quitting the app.
/// Rejects read-only locations (e.g. macOS App Translocation or non-admin `/Applications`)
/// and unsupported packaging modes (e.g. Linux non-AppImage) with plain-English errors.
pub fn preflight_install_target() -> Result<(), String> {
    let exe_path = std::env::current_exe()
        .map_err(|e| format!("Could not locate the running application binary: {e}"))?;
    #[cfg(target_os = "macos")]
    {
        let app_bundle = resolve_macos_app_bundle(&exe_path).ok_or_else(|| {
            "In-place update requires running Audio-Lifelog Workstation from its .app bundle."
                .to_string()
        })?;
        let app_str = app_bundle.to_string_lossy();
        if app_str.contains("/AppTranslocation/") {
            return Err(
                "Please move Audio-Lifelog Workstation into /Applications once so future updates can install automatically."
                    .to_string(),
            );
        }
        let parent = app_bundle
            .parent()
            .ok_or_else(|| "Could not determine application folder.".to_string())?;
        if !is_dir_writable(parent) {
            return Err(format!(
                "Cannot write to {} to apply the update automatically. Try updating from a writable Applications folder or open the release page.",
                parent.display()
            ));
        }
        Ok(())
    }
    #[cfg(target_os = "windows")]
    {
        let _ = exe_path;
        Ok(())
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        let _ = exe_path;
        let raw = std::env::var_os("APPIMAGE").ok_or_else(|| {
            "In-place update on Linux requires running from an AppImage.".to_string()
        })?;
        let path = PathBuf::from(raw);
        if path.as_os_str().is_empty() || !path.is_absolute() || !path.is_file() {
            return Err(
                "In-place update on Linux requires a valid running AppImage path.".to_string(),
            );
        }
        let parent = path
            .parent()
            .ok_or_else(|| "Could not determine AppImage folder.".to_string())?;
        if !is_dir_writable(parent) {
            return Err(format!(
                "Cannot write to {} to replace the AppImage automatically.",
                parent.display()
            ));
        }
        Ok(())
    }
}

/// Decide between Homebrew cask upgrade (only when the installed cask matches the
/// requested channel and is explicitly known to be synced to the target release) and
/// direct in-place `.dmg` atomic replacement.
pub fn select_macos_install_plan(
    app_bundle: &Path,
    installed_cask: Option<&str>,
    requested_channel: &str,
    brew_bin: &Path,
    cask_matches_target: bool,
) -> MacosInstallPlan {
    let desired_cask = if requested_channel.eq_ignore_ascii_case("beta") {
        HOMEBREW_BETA_CASK
    } else {
        HOMEBREW_STABLE_CASK
    };
    if cask_matches_target && brew_bin.is_file() && installed_cask == Some(desired_cask) {
        MacosInstallPlan::Homebrew {
            cask: desired_cask,
            brew_bin: brew_bin.to_path_buf(),
        }
    } else {
        MacosInstallPlan::DirectDmg {
            app_bundle: app_bundle.to_path_buf(),
        }
    }
}

/// Quote a string safely for POSIX `/bin/sh` using single quotes.
pub fn shell_single_quote(value: &str) -> String {
    let mut out = String::with_capacity(value.len() + 2);
    out.push('\'');
    for ch in value.chars() {
        if ch == '\'' {
            out.push_str("'\\''");
        } else {
            out.push(ch);
        }
    }
    out.push('\'');
    out
}

/// Quote a string safely for Windows PowerShell using single quotes, escaping both
/// ASCII `'` and Unicode curly single quotes that PowerShell accepts as delimiters.
pub fn ps_single_quote(value: &str) -> String {
    let mut out = String::with_capacity(value.len() + 2);
    out.push('\'');
    for ch in value.chars() {
        if matches!(ch, '\'' | '\u{2018}' | '\u{2019}' | '\u{201A}' | '\u{201B}') {
            out.push(ch);
            out.push(ch);
        } else {
            out.push(ch);
        }
    }
    out.push('\'');
    out
}

/// Build the detached POSIX helper script for upgrading via Homebrew Cask after
/// the running process exits, cleaning up `staging_dir`, and relaunching.
pub fn build_macos_homebrew_script(
    pid: u32,
    brew_bin: &Path,
    cask: &str,
    staging_dir: &Path,
    app_bundle: &Path,
    log_path: &Path,
) -> String {
    let brew_q = shell_single_quote(&brew_bin.to_string_lossy());
    let cask_q = shell_single_quote(cask);
    let staging_q = shell_single_quote(&staging_dir.to_string_lossy());
    let app_q = shell_single_quote(&app_bundle.to_string_lossy());
    let log_q = shell_single_quote(&log_path.to_string_lossy());
    format!(
        r#"#!/bin/sh
set -u
PID={pid}
BREW={brew_q}
CASK={cask_q}
STAGING={staging_q}
APP={app_q}
LOG={log_q}
mkdir -p "$(dirname "$LOG")" >/dev/null 2>&1 || true
exec >>"$LOG" 2>&1
trap 'rm -rf "$STAGING" >/dev/null 2>&1 || true' EXIT
echo "[$(date -u +%Y-%m-%dT%H:%M:%SZ)] Starting Homebrew update for $CASK (waiting for PID $PID)"
i=0
while kill -0 "$PID" 2>/dev/null && [ "$i" -lt 120 ]; do
  sleep 0.5
  i=$((i + 1))
done
if "$BREW" update && "$BREW" upgrade --cask "$CASK"; then
  echo "Homebrew upgrade succeeded."
else
  echo "Homebrew upgrade failed; relaunching existing app."
fi
open -n "$APP"
"#
    )
}

/// Build the detached POSIX helper script that silently mounts a downloaded `.dmg`,
/// atomically swaps the installed `.app` bundle (with rollback on failure), clears
/// `com.apple.quarantine` via `xattr -cr`, cleans up temp files, and relaunches.
pub fn build_macos_direct_dmg_script(
    pid: u32,
    dmg_path: &Path,
    staging_dir: &Path,
    target_app: &Path,
    log_path: &Path,
) -> String {
    let dmg_q = shell_single_quote(&dmg_path.to_string_lossy());
    let staging_q = shell_single_quote(&staging_dir.to_string_lossy());
    let target_q = shell_single_quote(&target_app.to_string_lossy());
    let log_q = shell_single_quote(&log_path.to_string_lossy());
    format!(
        r#"#!/bin/sh
set -u
PID={pid}
DMG={dmg_q}
STAGING={staging_q}
TARGET={target_q}
LOG={log_q}
MOUNT_DIR="$STAGING/mount"
TARGET_DIR="$(dirname "$TARGET")"
NEXT_APP="$TARGET_DIR/.Audio-Lifelog-Update.app.new"
BACKUP_APP="$TARGET_DIR/.Audio-Lifelog-Update.app.bak"
mkdir -p "$(dirname "$LOG")" >/dev/null 2>&1 || true
exec >>"$LOG" 2>&1

cleanup() {{
  if [ -d "$MOUNT_DIR" ]; then
    hdiutil detach "$MOUNT_DIR" -force >/dev/null 2>&1 || true
  fi
  rm -rf "$NEXT_APP" >/dev/null 2>&1 || true
  rm -rf "$STAGING" >/dev/null 2>&1 || true
}}
relaunch_and_exit() {{
  code="$1"
  if [ -d "$TARGET" ]; then
    open -n "$TARGET" || true
  fi
  exit "$code"
}}
trap cleanup EXIT

echo "[$(date -u +%Y-%m-%dT%H:%M:%SZ)] Starting in-place DMG update (waiting for PID $PID)"
i=0
while kill -0 "$PID" 2>/dev/null && [ "$i" -lt 120 ]; do
  sleep 0.5
  i=$((i + 1))
done

mkdir -p "$MOUNT_DIR"
if ! hdiutil attach "$DMG" -nobrowse -readonly -mountpoint "$MOUNT_DIR"; then
  echo "ERROR: Failed to mount DMG $DMG"
  relaunch_and_exit 1
fi

SRC_APP="$(find "$MOUNT_DIR" -maxdepth 1 -name '*.app' -print | head -n 1)"
if [ -z "$SRC_APP" ] || [ ! -d "$SRC_APP" ]; then
  echo "ERROR: No .app bundle found inside mounted DMG"
  relaunch_and_exit 1
fi

rm -rf "$NEXT_APP" "$BACKUP_APP"
if ! ditto "$SRC_APP" "$NEXT_APP"; then
  rm -rf "$NEXT_APP"
  if ! cp -Rp "$SRC_APP" "$NEXT_APP"; then
    echo "ERROR: Failed to copy new app bundle to $NEXT_APP"
    relaunch_and_exit 1
  fi
fi

# Strip quarantine so users never have to run xattr manually.
if [ -x /usr/bin/xattr ]; then
  /usr/bin/xattr -cr "$NEXT_APP" || true
fi

if [ -d "$TARGET" ]; then
  if ! mv "$TARGET" "$BACKUP_APP"; then
    echo "ERROR: Failed to move existing app bundle aside"
    relaunch_and_exit 1
  fi
fi

if ! mv "$NEXT_APP" "$TARGET"; then
  echo "ERROR: Failed to move new app bundle into place; restoring backup"
  if [ -d "$BACKUP_APP" ]; then
    mv "$BACKUP_APP" "$TARGET" || true
  fi
  relaunch_and_exit 1
fi

rm -rf "$BACKUP_APP"
if [ -x /usr/bin/xattr ]; then
  /usr/bin/xattr -cr "$TARGET" || true
fi

echo "In-place update succeeded; relaunching $TARGET"
relaunch_and_exit 0
"#
    )
}

/// Build the detached PowerShell script for Windows NSIS silent self-update.
/// Caller should write this with a UTF-8 BOM (`\u{FEFF}`) for Windows PowerShell 5.1.
pub fn build_windows_nsis_script(
    pid: u32,
    installer_path: &Path,
    staging_dir: &Path,
    relaunch_exe: &Path,
) -> String {
    let inst_q = ps_single_quote(&installer_path.to_string_lossy());
    let staging_q = ps_single_quote(&staging_dir.to_string_lossy());
    let exe_q = ps_single_quote(&relaunch_exe.to_string_lossy());
    format!(
        r#"$ErrorActionPreference = 'Continue'
$pidToWait = {pid}
$installer = {inst_q}
$staging = {staging_q}
$exe = {exe_q}
for ($i = 0; $i -lt 120; $i++) {{
  if (-not (Get-Process -Id $pidToWait -ErrorAction SilentlyContinue)) {{ break }}
  Start-Sleep -Milliseconds 500
}}
try {{
  $proc = Start-Process -FilePath $installer -ArgumentList '/S' -Wait -PassThru
  if ($proc -and $proc.ExitCode -ne 0) {{
    Start-Process -FilePath $installer -Wait
  }}
}} catch {{
  # Fall through to cleanup and relaunch existing executable if install was cancelled.
}} finally {{
  Remove-Item -LiteralPath $staging -Recurse -Force -ErrorAction SilentlyContinue
}}
if (Test-Path -LiteralPath $exe) {{
  Start-Process -FilePath $exe
}}
"#
    )
}

/// Build the detached POSIX helper script for Linux AppImage atomic replacement.
pub fn build_linux_appimage_script(
    pid: u32,
    new_appimage: &Path,
    staging_dir: &Path,
    target_appimage: &Path,
) -> String {
    let new_q = shell_single_quote(&new_appimage.to_string_lossy());
    let staging_q = shell_single_quote(&staging_dir.to_string_lossy());
    let target_q = shell_single_quote(&target_appimage.to_string_lossy());
    format!(
        r#"#!/bin/sh
set -u
PID={pid}
NEW_IMG={new_q}
STAGING={staging_q}
TARGET={target_q}
NEXT_IMG="${{TARGET}}.new"
trap 'rm -f "$NEXT_IMG" >/dev/null 2>&1 || true; rm -rf "$STAGING" >/dev/null 2>&1 || true' EXIT
i=0
while kill -0 "$PID" 2>/dev/null && [ "$i" -lt 120 ]; do
  sleep 0.5
  i=$((i + 1))
done
cp "$NEW_IMG" "$NEXT_IMG" || exit 1
chmod +x "$NEXT_IMG" || exit 1
mv -f "$NEXT_IMG" "$TARGET" || exit 1
nohup "$TARGET" >/dev/null 2>&1 &
"#
    )
}

#[cfg(unix)]
fn write_executable_script(path: &Path, script: &str) -> Result<(), String> {
    use std::os::unix::fs::PermissionsExt;
    fs::write(path, script).map_err(|e| format!("Failed to write update helper script: {e}"))?;
    let perms = fs::Permissions::from_mode(0o700);
    fs::set_permissions(path, perms)
        .map_err(|e| format!("Failed to mark update helper executable: {e}"))?;
    Ok(())
}

/// Spawn the detached platform updater helper for a downloaded installer.
/// On success, the caller should exit the running app shortly afterward so the
/// helper can replace the bundle/binary and relaunch automatically.
pub fn spawn_detached_updater(
    pid: u32,
    staging_dir: &Path,
    installer_path: &Path,
    channel: &str,
    config_dir: &Path,
) -> Result<UpdateInstallResult, String> {
    let exe_path = std::env::current_exe()
        .map_err(|e| format!("Could not locate the running application binary: {e}"))?;
    #[cfg(target_os = "macos")]
    {
        let _ = channel;
        let app_bundle = resolve_macos_app_bundle(&exe_path).ok_or_else(|| {
            "In-place update requires running Audio-Lifelog Workstation from its .app bundle."
                .to_string()
        })?;
        let log_path = config_dir.join("updater.log");
        // Use direct verified .dmg atomic swap so users always receive the exact GitHub
        // Release asset they clicked Update & Restart for, even if Casks/ lags behind.
        let helper_path = staging_dir.join("apply-update.sh");
        let script = build_macos_direct_dmg_script(
            pid,
            installer_path,
            staging_dir,
            &app_bundle,
            &log_path,
        );
        write_executable_script(&helper_path, &script)?;
        std::process::Command::new("/bin/sh")
            .arg(&helper_path)
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .spawn()
            .map_err(|e| format!("Failed to start update helper: {e}"))?;

        Ok(UpdateInstallResult {
            status: "restarting".to_string(),
            mode: InstallMode::DirectDmg,
            message: "Installing update in place and restarting automatically…".to_string(),
        })
    }

    #[cfg(target_os = "windows")]
    {
        let _ = (channel, config_dir);
        let helper_path = staging_dir.join("apply-update.ps1");
        let script = build_windows_nsis_script(pid, installer_path, staging_dir, &exe_path);
        // Write UTF-8 with BOM so Windows PowerShell 5.1 decodes non-ASCII paths properly.
        let mut with_bom = Vec::with_capacity(3 + script.len());
        with_bom.extend_from_slice(&[0xEF, 0xBB, 0xBF]);
        with_bom.extend_from_slice(script.as_bytes());
        fs::write(&helper_path, with_bom)
            .map_err(|e| format!("Failed to write update helper script: {e}"))?;
        std::process::Command::new("powershell.exe")
            .args([
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy",
                "Bypass",
                "-WindowStyle",
                "Hidden",
                "-File",
            ])
            .arg(&helper_path)
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .spawn()
            .map_err(|e| format!("Failed to start Windows update helper: {e}"))?;

        Ok(UpdateInstallResult {
            status: "restarting".to_string(),
            mode: InstallMode::Nsis,
            message: "Installing update and restarting automatically…".to_string(),
        })
    }

    #[cfg(all(unix, not(target_os = "macos")))]
    {
        let _ = (channel, config_dir, exe_path);
        let target_appimage = std::env::var_os("APPIMAGE")
            .map(PathBuf::from)
            .filter(|p| !p.as_os_str().is_empty() && p.is_absolute() && p.is_file())
            .ok_or_else(|| {
                "In-place update on Linux requires running from an AppImage.".to_string()
            })?;
        let helper_path = staging_dir.join("apply-update.sh");
        let script =
            build_linux_appimage_script(pid, installer_path, staging_dir, &target_appimage);
        write_executable_script(&helper_path, &script)?;
        std::process::Command::new("/bin/sh")
            .arg(&helper_path)
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .spawn()
            .map_err(|e| format!("Failed to start Linux update helper: {e}"))?;

        Ok(UpdateInstallResult {
            status: "restarting".to_string(),
            mode: InstallMode::AppImage,
            message: "Installing update and restarting automatically…".to_string(),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{routing::get, Router};
    use std::os::unix::fs::PermissionsExt;
    use tempfile::tempdir;

    #[test]
    fn validates_official_release_urls_and_rejects_unsafe_inputs() {
        let ok_dmg = "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42/Audio-Lifelog_0.0.42_aarch64.dmg";
        assert_eq!(
            validate_download_url(ok_dmg, &[".dmg"]).expect("valid dmg url"),
            ok_dmg
        );

        let bad_cases = [
            "",
            "http://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42/app.dmg",
            "https://evil.example/weiihengg/audio-lifelog/releases/download/v0.0.42/app.dmg",
            "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42/../app.dmg",
            "https://github.com/weiihengg/audio-lifelog/releases/download/%2e%2e/app.dmg",
            "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42%2fapp.dmg",
            "https://github.com/weiihengg/audio-lifelog/releases/download/%252e%252e/app.dmg",
            "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42%252fapp.dmg",
            "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42/app.dmg?foo=bar",
            "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42/app dmg.dmg",
            "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42/app.exe",
            "https://github.com/weiihengg/audio-lifelog/releases/tag/v0.0.42",
        ];
        for bad in bad_cases {
            assert!(
                validate_download_url(bad, &[".dmg"]).is_err(),
                "expected rejection for {bad}"
            );
        }
    }

    #[test]
    fn safe_asset_filename_preserves_validated_extension() {
        let url = "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.42/app.exe";
        assert_eq!(safe_asset_filename(url, Some("evil.txt"), &[".exe"]), "evil.txt.exe");
        assert_eq!(safe_asset_filename(url, Some("good.exe"), &[".exe"]), "good.exe");
    }

    #[test]
    fn normalizes_sha256_digests_strictly() {
        let raw = "A".repeat(64);
        assert_eq!(
            normalize_sha256(Some(&format!("sha256:{raw}"))).expect("valid"),
            Some("a".repeat(64))
        );
        assert_eq!(normalize_sha256(None).expect("none"), None);
        assert_eq!(normalize_sha256(Some("   ")).expect("empty"), None);
        assert!(normalize_sha256(Some("sha256:tooshort")).is_err());
        assert!(normalize_sha256(Some(&"g".repeat(64))).is_err());
    }

    #[test]
    fn resolves_macos_app_bundle_and_selects_install_plan() {
        let exe = Path::new(
            "/Applications/Audio-Lifelog Workstation.app/Contents/MacOS/audio-lifelog-workstation",
        );
        let bundle = resolve_macos_app_bundle(exe).expect("finds .app bundle");
        assert_eq!(
            bundle,
            PathBuf::from("/Applications/Audio-Lifelog Workstation.app")
        );
        assert!(resolve_macos_app_bundle(Path::new("/usr/local/bin/app")).is_none());

        let tmp = tempdir().expect("tempdir");
        let fake_brew = tmp.path().join("brew");
        fs::write(&fake_brew, "#!/bin/sh\n").expect("write fake brew");

        assert_eq!(
            select_macos_install_plan(
                &bundle,
                Some(HOMEBREW_STABLE_CASK),
                "stable",
                &fake_brew,
                true
            ),
            MacosInstallPlan::Homebrew {
                cask: HOMEBREW_STABLE_CASK,
                brew_bin: fake_brew.clone(),
            }
        );
        // When cask version is not synced to target, use DirectDmg so user gets the exact release.
        assert_eq!(
            select_macos_install_plan(
                &bundle,
                Some(HOMEBREW_STABLE_CASK),
                "stable",
                &fake_brew,
                false
            ),
            MacosInstallPlan::DirectDmg {
                app_bundle: bundle.clone(),
            }
        );
        // Switching channels falls back to direct in-place DMG swap so casks don't conflict.
        assert_eq!(
            select_macos_install_plan(
                &bundle,
                Some(HOMEBREW_STABLE_CASK),
                "beta",
                &fake_brew,
                true
            ),
            MacosInstallPlan::DirectDmg {
                app_bundle: bundle.clone(),
            }
        );
        // Absent Homebrew always uses direct in-place DMG swap (never opens browser).
        assert_eq!(
            select_macos_install_plan(
                &bundle,
                None,
                "stable",
                &tmp.path().join("missing-brew"),
                true
            ),
            MacosInstallPlan::DirectDmg { app_bundle: bundle }
        );
    }

    #[test]
    fn quotes_shell_and_powershell_arguments_safely() {
        assert_eq!(shell_single_quote("it's a.app"), "'it'\\''s a.app'");
        assert_eq!(ps_single_quote("C:\\App's\\run.exe"), "'C:\\App''s\\run.exe'");
        assert_eq!(
            ps_single_quote("C:\\O\u{2019}Brien\\app.exe"),
            "'C:\\O\u{2019}\u{2019}Brien\\app.exe'"
        );
    }

    #[test]
    fn generated_scripts_are_bsd_safe_and_clean_up_staging() {
        let dmg_script = build_macos_direct_dmg_script(
            1234,
            Path::new("/tmp/stage/app.dmg"),
            Path::new("/tmp/stage"),
            Path::new("/Applications/Audio-Lifelog Workstation.app"),
            Path::new("/tmp/updater.log"),
        );
        assert!(!dmg_script.contains("-quit"), "BSD find on macOS does not support -quit");
        assert!(dmg_script.contains("rm -rf \"$NEXT_APP\"\n  if ! cp -Rp"));

        let brew_script = build_macos_homebrew_script(
            1234,
            Path::new("/opt/homebrew/bin/brew"),
            HOMEBREW_STABLE_CASK,
            Path::new("/tmp/stage"),
            Path::new("/Applications/Audio-Lifelog Workstation.app"),
            Path::new("/tmp/updater.log"),
        );
        assert!(brew_script.contains("trap 'rm -rf \"$STAGING\""));

        let win_script = build_windows_nsis_script(
            1234,
            Path::new("C:\\Users\\O'Brien\\app.exe"),
            Path::new("C:\\Users\\O'Brien\\stage"),
            Path::new("C:\\Program Files\\App\\app.exe"),
        );
        assert!(win_script.contains("-LiteralPath $staging"));
        assert!(win_script.contains("-LiteralPath $exe"));
    }

    #[tokio::test]
    async fn downloads_verifies_sha256_and_cleans_up_on_mismatch() {
        let payload = b"fake-dmg-payload-bytes".to_vec();
        let valid_hash = sha256_hex(&payload);
        let payload_route = payload.clone();
        let app = Router::new().route(
            "/ok",
            get(move || {
                let p = payload_route.clone();
                async move { p }
            }),
        );
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0")
            .await
            .expect("bind");
        let addr = listener.local_addr().expect("addr");
        let server = tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let tmp = tempdir().expect("tempdir");
        let client = reqwest::Client::new();
        let ok_dest = tmp.path().join("good.dmg");
        let written = download_to_path(
            &client,
            &format!("http://{addr}/ok"),
            &ok_dest,
            Some(&format!("sha256:{valid_hash}")),
        )
        .await
        .expect("matching checksum succeeds");
        assert_eq!(written as usize, payload.len());
        assert_eq!(fs::read(&ok_dest).expect("read"), payload);

        let bad_dest = tmp.path().join("bad.dmg");
        let err = download_to_path(
            &client,
            &format!("http://{addr}/ok"),
            &bad_dest,
            Some(&"0".repeat(64)),
        )
        .await
        .expect_err("mismatched checksum must fail");
        assert!(err.contains("integrity check failed"), "unexpected err: {err}");
        assert!(!bad_dest.exists(), "bad download must not remain on disk");

        // Fail closed when release metadata omits a SHA-256 digest.
        let missing_dest = tmp.path().join("missing-digest.dmg");
        let missing_err = download_to_path(
            &client,
            &format!("http://{addr}/ok"),
            &missing_dest,
            None,
        )
        .await
        .expect_err("missing SHA-256 digest must fail closed");
        assert!(
            missing_err.to_ascii_lowercase().contains("sha-256"),
            "unexpected err: {missing_err}"
        );
        assert!(!missing_dest.exists(), "unverified download must not remain on disk");

        let blank_dest = tmp.path().join("blank-digest.dmg");
        let blank_err = download_to_path(
            &client,
            &format!("http://{addr}/ok"),
            &blank_dest,
            Some("   "),
        )
        .await
        .expect_err("blank SHA-256 digest must fail closed");
        assert!(
            blank_err.to_ascii_lowercase().contains("sha-256"),
            "unexpected err: {blank_err}"
        );
        assert!(!blank_dest.exists(), "unverified download must not remain on disk");

        server.abort();
    }

    #[cfg(unix)]
    #[test]
    fn direct_dmg_helper_swaps_bundle_clears_quarantine_and_relaunches() {
        let tmp = tempdir().expect("tempdir");
        let fake_bin = tmp.path().join("bin");
        let staging = tmp.path().join("staging");
        let apps_dir = tmp.path().join("Applications");
        let target_app = apps_dir.join("Audio-Lifelog Workstation.app");
        let src_dmg = staging.join("update.dmg");
        let fake_dmg_app = tmp.path().join("dmg_source/Audio-Lifelog Workstation.app");
        let log_path = tmp.path().join("logs/updater.log");
        let trace_path = tmp.path().join("trace.log");

        fs::create_dir_all(&fake_bin).expect("bin");
        fs::create_dir_all(&staging).expect("staging");
        fs::create_dir_all(target_app.join("Contents")).expect("old app");
        fs::write(target_app.join("Contents/version"), "old").expect("old ver");
        fs::create_dir_all(fake_dmg_app.join("Contents")).expect("new app");
        fs::write(fake_dmg_app.join("Contents/version"), "new").expect("new ver");
        fs::write(&src_dmg, "dmg").expect("dmg");

        let write_tool = |name: &str, body: &str| {
            let p = fake_bin.join(name);
            fs::write(&p, format!("#!/bin/sh\n{body}\n")).expect("write tool");
            fs::set_permissions(&p, fs::Permissions::from_mode(0o755)).expect("chmod");
        };

        let dmg_src_root = tmp.path().join("dmg_source");
        // hdiutil attach "$DMG" -nobrowse -readonly -mountpoint "$MOUNT_DIR" -> $6 is MOUNT_DIR
        write_tool(
            "hdiutil",
            &format!(
                "if [ \"$1\" = 'attach' ]; then echo \"hdiutil attach\" >> '{0}'; rm -rf \"$6\"; cp -R '{1}' \"$6\"; fi\nif [ \"$1\" = 'detach' ]; then echo \"hdiutil detach\" >> '{0}'; fi",
                trace_path.display(),
                dmg_src_root.display()
            ),
        );
        write_tool(
            "ditto",
            &format!("cp -R \"$1\" \"$2\" && echo \"ditto\" >> '{}'", trace_path.display()),
        );
        write_tool(
            "open",
            &format!("echo \"open $*\" >> '{}'", trace_path.display()),
        );

        let script = build_macos_direct_dmg_script(
            999_999, // non-existent PID exits wait loop immediately
            &src_dmg,
            &staging,
            &target_app,
            &log_path,
        );
        let script_path = tmp.path().join("apply.sh");
        write_executable_script(&script_path, &script).expect("write script");

        let old_path = std::env::var("PATH").unwrap_or_default();
        let status = std::process::Command::new("/bin/sh")
            .arg(&script_path)
            .env("PATH", format!("{}:{}", fake_bin.display(), old_path))
            .status()
            .expect("run helper script");
        assert!(status.success(), "helper failed; log: {:?}", fs::read_to_string(&log_path));
        assert_eq!(
            fs::read_to_string(target_app.join("Contents/version")).expect("new ver"),
            "new"
        );
        assert!(!staging.exists(), "staging directory must be cleaned up");
        let trace = fs::read_to_string(&trace_path).expect("trace");
        assert!(trace.contains("hdiutil attach"));
        assert!(trace.contains("hdiutil detach"));
        assert!(trace.contains("open -n"));
    }
}
