# ADR 0012 — Two-Channel `beta` → `main` SemVer Releases, Homebrew Distribution & Hardened Build Gates

**Status:** Accepted. Supersedes ADR 0011's single-branch `main`-only release model.
**Scope:** `.github/workflows/release.yml`, `.github/workflows/ci.yml`,
`.github/workflows/test-gate.yml`, `release/`, `Casks/`, `android/app/build.gradle`,
`desktop/`, and `.agents/rules/AGENTS.md`.

## Context

Under ADR 0011, every merge to `main` immediately published a unified `v0.0.<run_number>`
release with `make_latest: true`, containing a signed Android APK alongside unsigned
macOS `.dmg` and Windows `.exe` installers. That created three problems:

1. No staging channel existed between feature PRs and `main` (`releases/latest`), and
   `AGENTS.md` §5 contradicted `release.yml` by requiring unsigned desktop builds to
   stay `prerelease`.
2. Desktop packaging invariants (`universal-apple-darwin`, no `CARGO_MANIFEST_DIR`
   runtime paths, real icons, no all-zero updater key) and lint checks were written in
   `AGENTS.md` but not enforced by CI or build configs.
3. Android `assembleRelease` ran with `minifyEnabled false`, so R8/ProGuard shrinking
   was never exercised, and macOS distribution lacked a clean path without an Apple
   Developer ID certificate.

## Decisions

1. **Two-channel promotion (`beta` → `main`).**
   - All feature, fix, and ticket PRs merge into `beta` only.
   - Pushing to `beta` publishes a **Beta Release** (`prerelease: true`,
     `make_latest: false`) tagged `vX.Y.Z-beta.N` (e.g. `v0.0.42-beta.1`).
   - Only `beta` may be promoted into `main`. Pushing to `main` publishes a **Stable
     Release** (`prerelease: false`, `make_latest: true`) tagged `vX.Y.Z`.
   - Android retains `versionCode = 100000 + github.run_number` across the shared
     workflow so in-place upgrades remain strictly monotonic across channel switches.
2. **Apple Silicon macOS target & in-repo Homebrew casks.**
   - macOS CI and release builds target `aarch64-apple-darwin` (Apple Silicon only),
     dropping Intel / `universal-apple-darwin` builds.
   - Homebrew casks live in `Casks/` inside this repository (`audio-lifelog.rb` for
     Stable, `audio-lifelog@beta.rb` for Beta) and reference each GitHub Release's
     `.dmg` with its verified SHA-256 checksum.
   - Desktop UI provides a Stable / Beta channel switcher and an **Update & Restart**
     button that performs a **verified in-place self-update** — **never** a fresh
     reinstall (all existing user state, settings, pairings, and recordings are retained
     on both macOS and Windows), never opening a browser `.dmg` download as the primary
     update action, and never asking users to manually drag to `/Applications` or run
     `xattr`.
   - Security is **fail-closed**: the updater requires an official GitHub Releases HTTPS
     URL (rejecting traversal and percent/double-encoding such as `%25`), restricts
     redirects to GitHub asset hosts, streams the installer directly to a private temp
     staging directory (512 MiB cap), and **requires a valid SHA-256 checksum**
     (`asset.digest`). Missing or mismatched checksums abort the update and clean up
     staged files immediately.
   - After verification, a **detached helper** waits for the running PID to exit before
     replacing the app in place and relaunching:
     - **macOS:** always uses the direct verified `.dmg` atomic `.app` swap today
       (silently mounts with `hdiutil attach -nobrowse -readonly`, swaps the `.app`
       bundle with backup rollback, runs `/usr/bin/xattr -cr` automatically,
       detaches/cleans up, and relaunches via `open -n`). Automated Homebrew cask
       upgrades are deferred until `release.yml` keeps `Casks/` automatically in sync.
     - **Windows:** runs the NSIS installer silently (`/S`, interactive fallback on
       non-zero exit) to upgrade in place while preserving user data/settings, cleans up,
       and relaunches.
     - **Linux:** atomically replaces `$APPIMAGE`, cleans up, and relaunches.
   - A manual **Open release page** link is shown **only** as a secondary recovery
     control if the automatic update fails, the release is missing a required SHA-256
     checksum, or no OS asset is published.
3. **Lightweight `verify_audio.py` packaging (no embedded runtime).**
   - Only `backend/verify_audio.py` is bundled via `tauri.conf.json`
     `bundle.resources` and resolved through `app.path().resource_dir()`.
   - Runtime code never references `CARGO_MANIFEST_DIR` or repo-relative `../../`
     paths; it probes candidate Python binaries across macOS/Windows (with an
     optional user override in Settings) and surfaces actionable errors in the UI if
     Python or `faster-whisper` is missing.
4. **Asset & updater hygiene.**
   - Placeholder icons are replaced with high-resolution monochrome "Quiet Instrument"
     `.png`, `.icns`, and multi-size `.ico` assets.
   - The unused `tauri-plugin-updater` dependency and all-zero placeholder `pubkey`
     are removed so there is a single updater path.
5. **Android R8 release shrinking.**
   - `android/app/build.gradle` enables `minifyEnabled true` and
     `shrinkResources true` for `release` builds with explicit keep rules in
     `proguard-rules.pro`. On-device smoke testing on `beta` validates shrunk builds
     before promotion to `main`.
6. **Lean automated lint & packaging gates in `test-gate.yml`.**
   - Every PR and release runs `./gradlew lintDebug`,
     `cargo clippy --manifest-path desktop/Cargo.toml --all-targets -- -D warnings`,
     `ruff check backend release tests`, and a lightweight packaging sanity check
     (icon sizes/formats, no all-zero updater keys, no `CARGO_MANIFEST_DIR` runtime
     paths). Strict formatter checks remain out of the blocking gate.

## Consequences

- Users on both Android and Desktop can explicitly stay on **Stable** (`main`) or opt
  into **Beta** (`beta`) releases without mixing untested PRs into `releases/latest`.
- Homebrew casks avoid waiting on an Apple Developer ID certificate, though future
  macOS/Homebrew changes to quarantine handling remain a known risk to monitor.
- Keeping `Casks/` inside the main repo keeps everything organized in one place; the
  trade-off is that `brew tap` clones this repo once.
- Enabling R8 shrinking and CI linters requires follow-up cleanup PRs to align the
  existing workflows, build configs, icons, and `verify_audio.py` resolution with this
  ADR.
