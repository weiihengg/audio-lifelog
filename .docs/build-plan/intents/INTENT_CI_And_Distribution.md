# Feature Intent: CI Quality Gate & GitHub Self-Update Distribution

> **Note:** Superseded in release mechanics by [ADR 0012](../../adr/0012-beta-to-main-semver-and-build-standard.md) (two-channel `beta` → `main` SemVer releases, Apple Silicon-only `aarch64-apple-darwin`, in-repo `Casks/`, detached Homebrew updater, no `tauri-plugin-updater` / `latest.json`, Android R8 shrinking, and CI lint/packaging gates). Retained below as original feature intent.

## 1. Purpose
Eliminate manual ADB/APK uninstall-reinstall cycles during real-world field testing while ensuring that only builds passing all automated checks are distributed to the user's phone.

---

## 2. GitHub Actions CI Pipeline (On Push to `main`)
1. **Automated Verification Gate:**
   - Runs `./gradlew clean testDebugUnitTest assembleDebug` (all JVM & Robolectric tests).
   - Runs `python3 -m unittest discover -s tests -v` (ingestion server & transcription verifier tests).
   - Fails fast if any test fails—broken commits never produce a downloadable release.
2. **Consistent APK Signing & Versioning:**
   - Signs the APK using a consistent signing keystore stored in GitHub Actions Secrets so Android accepts in-place upgrades without requiring uninstall.
   - Injects a monotonically increasing `versionCode` (e.g., `github.run_number` or timestamp-based) and embeds the commit SHA in `versionName`.
3. **Rolling GitHub Release Publication:**
   - Publishes the signed APK and a `version.json` / `.sha256` manifest (containing `versionCode`, `versionName`, `commitSha`, `apkSha256`, `releaseNotes`) to a rolling GitHub Release tag (e.g., `latest-main`).

---

## 3. In-App Self-Updater
* **Trigger:** Automatically queries the GitHub Releases API when the app opens (non-blocking, fails silently if offline) + manual "Check for Updates" button in Settings.
* **Comparison:** Compares remote `versionCode` against `BuildConfig.VERSION_CODE`.
* **Integrity & Install:**
  - Downloads the APK to app-private cache.
  - Verifies the downloaded file's SHA-256 against the release manifest before proceeding.
  - Requests `REQUEST_INSTALL_PACKAGES` if not yet granted, then hands the APK via `FileProvider` to Android's package installer for seamless in-place upgrade.

---

## 4. Cross-Platform Desktop App CI & Auto-Update (`v0.0.7`)
* **Multi-Platform Release Matrix (GitHub Actions):**
  - **macOS:** `.dmg` + updater `.tar.gz` (`aarch64` / `x86_64`, primary target).
  - **Windows:** `.msi` / `.exe` + updater `.nsis.zip` (`x86_64` and `ARM64`).
  - **Linux:** `.AppImage` / `.deb` + updater `.tar.gz` (`x86_64` and `ARM64`).
* **Automated Verification Gate:** Runs `cargo test` on the Tauri Rust receiver before packaging release artifacts.
* **GitHub Auto-Update (`tauri-plugin-updater`):**
  - Publishes a unified `latest.json` updater manifest signed with a Tauri minisign keypair stored in GitHub Actions Secrets.
  - The Desktop App automatically checks GitHub Releases on launch (non-blocking) and provides a manual **"Check for Updates"** action in Desktop Settings.
