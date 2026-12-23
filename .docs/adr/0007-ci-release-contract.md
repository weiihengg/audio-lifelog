# ADR 0007 — CI signing, rolling release, and the version.json contract

**Status:** Accepted for ticket 14; the downgrade risk is explicitly accepted and
assigned to ticket 15. Superseded by ADR 0011 for the release/tagging model.
**Scope:** `.github/workflows/ci-release.yml`, `app/build.gradle` signing and
versionCode baseline, `release_contract.py`, and the `version.json` manifest
consumed by ticket 15's in-app updater.

## Context

Ticket 14 publishes a signed APK after the ticket-13 test gate passes. The
decisions below are the ones a later maintainer is most likely to re-litigate
(ticket 15's updater in particular). They previously lived only in the build
summary; this ADR records them durably. It does not amend any earlier ADR.

## Decisions

1. **versionCode source is `baseline + github.run_number`.** The checked-in
   `defaultVersionCode` baseline in `app/build.gradle` stays the only
   build-file owner; CI parses it with `release_contract.read_baseline_version_code`
   and derives the published code with `compute_release_version_code`, which
   rejects malformed input with one `::error::` line. This source is
   spec-mandated; no remote max-version check was substituted. The exact-format
   `grep` was replaced because it coupled the workflow to one line's spacing.
2. **The release tag rolls.** One GitHub Release tagged `latest-main` is reused
   with `overwrite_files: true`; the signed APK and `version.json` are its only
   assets. `release-contract.json` is the language-neutral single owner of the
   tag, asset name, manifest filename and the three version.json field names;
   the workflow reads them through `release_contract.py` and exports them as
   step outputs instead of repeating the literals. Ticket 15 reads the same
   JSON rather than copying constants.
3. **The secret set is closed.** Exactly four repository Secrets are referenced:
   `LIFELOG_KEYSTORE_BASE64`, `LIFELOG_KEYSTORE_PASSWORD`, `LIFELOG_KEY_ALIAS`,
   `LIFELOG_KEY_PASSWORD`. They are checked before any build step; a missing one
   prints an instruction and exits 1. The keystore is decoded to
   `$RUNNER_TEMP`, never to a tracked path, and no secret value, alias or
   keystore binary is committed.
4. **The digest manifest is additive-only.** `version.json` contains exactly
   `versionCode`, `apkSha256` and `apkName`, in that order, generated from the
   signed APK's real bytes. `release-contract.json` is the single owner of those
   names for both the publisher and ticket 15; `release_contract.py` is its
   Python view. New fields must be appended, never renamed or removed, or the
   updater breaks.

## Consequences

- **Accepted downgrade risk.** `github.run_number` does not change on a re-run
  of the *same* run, but re-running an **old** run republishes that run's lower
  versionCode over the rolling asset with `overwrite_files: true`. This is
  accepted here rather than mitigated by a remote max-version check, because
  the spec fixes the source to `github.run_number`. **Ticket 15 must compare the
  manifest `versionCode` against the installed app's versionCode and refuse an
  update when it is not strictly greater.** This is a hard requirement for the
  updater, not an optional hardening step.
- No live GitHub Actions run or published release is claimed. Trigger dispatch,
  runner image contents and release-action behaviour are verified locally by
  committed tests that parse the workflow and execute its embedded manifest
  step against a generated APK fixture.
- Forced assumption, recorded verbatim: "Ticket 15 is an in-app Android updater
  and cannot import a Python module at runtime, so `release_contract.py` is not
  a usable owner for it. `release-contract.json` is the language-neutral owner:
  the workflow reads it through `release_contract.py`, and ticket 15 must read
  the same checked-in JSON (e.g. as a generated constant or bundled asset)
  instead of duplicating the field names, tag or asset name."
- Forced assumption, recorded verbatim: "The workflow's `python3 -` heredocs
  run with the checked-out repository as the working directory, so relative
  paths such as `app/build.gradle` and `build/release` resolve as written.
  `release_contract.py` resolves `release-contract.json` from its own file
  location and does not depend on the working directory."
