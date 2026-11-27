# Ticket 15 — self-check /code-review

Two parallel fresh sub-agents reviewed the working tree along the Standards and Spec axes.
Verdicts below are reported separately, as the skill requires; findings were triaged and the
real defects fixed before the final verification run.

## Standards

- **Role boundary (hard, noted):** SOUL.md forbids the Senior Designer from building backend
  logic. The new package adds a client-side HTTP GET adapter, JSON reader and SHA-256 check.
  Decision: this is the ticket's app-side check path; no server, workflow or release code was
  touched, so nothing was routed away that belongs to Head Engineer. No CI/signing change.
- **Seam placement (hard, FIXED):** the first draft injected an `UpdateCheckRunner` into a
  package-visible `SettingsActivity` field. Removed. The Robolectric test now drives the real
  button and feeds controlled responses at the public `ReleaseFeed` seam, observing the resulting
  dialog via `ShadowAlertDialog`; no Activity collaborator is replaced.
- **Design system (hard, judgement):** dialog/toast strings are Java literals while Settings
  labels are resources. Kept: matches ticket 12's accepted controller-status convention, and
  `UpdateNotifier` is a framework-free pure-JVM seam. Non-blocking.
- **ADR alignment (judgement):** three copies of the contract values (root JSON in wt14, bundled
  asset, test fixture). ADR 0007 explicitly permits a bundled asset; the bundled copy is
  byte-identical to the wt14 owner and flagged in the summary for sync.
- **Duplicated Code (judgement, FIXED):** `HttpReleaseFeed` had two identical read bodies; now one
  `readBytes` used by text and APK reads. `LaunchUpdateCheck` reads the contract once per runner.
- **Primitive Obsession / Mysterious Name (judgement):** `check(boolean manual)` is an unlabelled
  flag. Accepted: the boolean is named at both call sites (`check(true)` on the manual button,
  `check(false)` on launch) and adding an enum would widen the seam without new behaviour.

## Spec

- **UI thread (high, FIXED):** the first draft delivered dialogs on the background executor.
  `UpdateCheckRunner` now takes separate background and UI executors; production uses
  `context.getMainExecutor()`, tests use recording/direct executors. Test:
  `checkIsSubmittedToBackgroundExecutor_notRunOnCallingThread`.
- **Manual-path gate (medium, FIXED):** `lifelog.updateCheck.disabled` previously gated only the
  launch hook. `SettingsActivity.checkForUpdates()` now checks `updateChecksEnabled()` too, so no
  unit test can reach GitHub from either entry point.
- **Launch success dialog (low, accepted):** the BuildPlan says "quietly checks"; the ticket says
  checks are silent on offline/error, and the fingerprint is verified "before offering an
  install". The dialog is that offer, is shown only for a verified newer build, and names ticket
  16 as the install path. Flagged as an interpretation in the summary.
- **APK name check (low, accepted):** `APK_NAME_MISMATCH` is an extra rejection beyond the
  digest-only rule, derived from the contract's own `apkName` field. Defensive, not scope creep.
- **NO_UPDATE dead branch (low, FIXED wording):** equal version codes are REJECTED per the user's
  explicit "reject remote <= installed" rule, so the manual message now reads "not newer ...
  nothing to install" rather than implying an error.
- **Conflicting source (info):** BuildPlan Testing Decision 5 says "install-intent dispatch on
  verified APK" while the user says "REQUEST_INSTALL_PACKAGES is NOT requested here — that is
  ticket 16". Recorded verbatim in the build summary; no install intent was emitted.

## Aggregate

Standards: 1 accepted role-boundary note, 2 fixed, 2 accepted judgement calls.
Spec: 2 fixed, 1 wording fixed, 2 accepted interpretations, 1 conflict recorded.
Final full run: 61 suites / 404 tests / 0 failures / 0 errors / 0 skipped; BUILD SUCCESSFUL.
