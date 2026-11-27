# Ticket 15 — pre-agreed test seams

The ticket fixes the boundary: "No device or live GitHub request: JVM tests with controlled
release responses; label framework observations honestly", and names the seam: "Use an
`UpdateChecker` seam that decouples release JSON parsing/version comparison from HTTP
transport." Spec Testing Decision 4 and Implementation Decision 5 confirm `UpdateChecker` and
the GitHub release feed as the two halves. The seams below are the only ones under test. No
private method, no preference key and no internal collaborator is asserted directly.

1. **UpdateChecker seam (pure JVM, `UpdateCheckerTest`)** — `UpdateChecker.check()` consumes a
   `ReleaseFeed` that returns controlled release JSON, `version.json` text and APK bytes.
   It observes `CheckResult.status()` / `reason()` and the URLs the fake feed was asked for.
   Catches string-vs-numeric version comparison, downgrade acceptance, digest mismatch,
   missing assets, malformed manifests and transport errors; misses real HTTP and real UI.
2. **Contract/endpoint seam (pure JVM, `ReleaseContractTest`)** — `ReleaseContract.fromJson`
   and `ReleaseEndpoint.releaseUrl()` observed through public accessors, fed with the exact
   `release-contract.json` content. Catches duplicated field names, tag drift and a wrong
   `latest-main` endpoint; misses network behaviour.
3. **Notification policy seam (pure JVM, `UpdateNotifierTest`)** — `UpdateNotifier` drives a
   `UpdateMessageSink` recorder. Catches a launch-time error leaking UI, a manual check staying
   silent, and an unverified update being offered; misses real dialogs and pixels.
4. **Threading seam (pure JVM, `UpdateCheckRunnerTest`)** — a capturing background `Executor` and
   a capturing UI `Executor` hold the two runnables. Catches I/O on the caller thread and dialogs
   delivered on the worker thread; misses OS thread scheduling.
5. **Settings/UI seam (Robolectric, `SettingsUpdateUiTest` + existing settings tests)** — real
   widgets in the real `SettingsActivity`, the resulting record read through `SettingsRepository`,
   and the visible result observed through `ShadowAlertDialog`. The check is fed controlled
   responses through the public `LaunchUpdateCheck.setFeedFactoryForTests` transport seam and a
   direct background executor — no Activity collaborator is replaced and no socket is opened.
   Robolectric does not rasterize pixels or show OS dialogs — these are **framework observations,
   NOT device evidence**.
6. **Settings value object (pure JVM, `SettingsTest` addition)** — `Settings.defaults()` and
   `Settings.Builder` observe `autoCheckUpdatesOnLaunch()`. Catches a wrong default; misses
   persistence and rendering.

Both entry points are gated by `updateChecksEnabled()`: the `lifelog.updateCheck.disabled` JVM
property set in `app/build.gradle` switches off the launch hook **and** the manual button, so no
existing Robolectric test can reach GitHub. Install dispatch and `REQUEST_INSTALL_PACKAGES` are
ticket 16 and are deliberately not implemented here.
