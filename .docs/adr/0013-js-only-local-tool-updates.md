# ADR 0013 — Single JS Implementation for Opt-In Local Tool Update Checks

- **Status:** Accepted
- **Date:** 2027-01-02
- **Refs:** Issue #135, PR #137

## Context
During the Issue #135 settings cleanup, we added an opt-in **Local Tools & Updates** card under **Updates & Privacy** so users can manually check upstream GitHub Releases for configured external local tools (`oMLX`, `Ollama`, `Hindsight`). An initial draft introduced both a Rust module (`upstream_updates.rs`) and a JS module (`desktop/src/local_tools.js`), creating two divergent implementations of release parsing, prerelease filtering, and URL validation.

## Decision
Keep a **single implementation** in `desktop/src/local_tools.js` and remove the unused Rust duplicate (`upstream_updates.rs`):
- Release checks are strictly opt-in (zero background network calls) and run only when the user clicks **Check Tool Updates**.
- Only **configured** tools are queried (active preset-matched `oMLX`/`Ollama` endpoint or Hindsight `enabled`), avoiding unnecessary calls to unrelated upstream repositories.
- SemVer build metadata (`+build-...`) is stripped before prerelease detection (`-beta`, `-rc`) in both `updater.js` and `local_tools.js`.
- External tools are never auto-downloaded or executed; release links must pass the `https://github.com/` allowlist or fall back to static official URLs.

## Consequences
- One source of truth for version parsing, prerelease skipping, and URL safety, covered directly by `desktop/tests/settings_ai_tools.test.mjs`.
- Zero dead Rust code or redundant Tauri IPC commands to maintain.
- If a future feature requires authenticated or non-CORS upstream checks from the OS layer, introduce a single Rust command and delete the JS fetcher at that time rather than keeping both.
