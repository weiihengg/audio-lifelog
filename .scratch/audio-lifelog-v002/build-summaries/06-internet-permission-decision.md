# Decision note — INTERNET permission versus ticket 01's earlier test wording

Ticket 06 keeps the ticket's value (a real production HTTP transport) and leaves this conflict to
a human. Both sources are quoted verbatim.

**Ticket 06 brief (authoritative for this build):**

> Avoid the task 3 trap: the production HTTP transport path must exist in app/src/main, not only in tests.

**Ticket 01-era test `SharedPreferencesSettingsRepositoryTest.manifestDeclaresOptionalPermissionsButNoInternetPermission` (before this change), verbatim:**

> No INTERNET permission is added: the SSID check is a local lookup, not a network call.

**The task 01 AndroidManifest.xml comment (before this change), verbatim:**

> <!-- Normal permission for a local SSID lookup. No INTERNET permission is needed. -->

**EVALUATION.md hard gate, verbatim:**

> No cloud account, telemetry or proprietary SDK is introduced.

**Build_v0.0.2 User Story 6, verbatim:**

> As a user, I want the app to remain completely free of third-party cloud analytics, telemetry, and external proprietary SDKs, so that my device performance and privacy remain uncompromised.

## What this build did

Declared `android.permission.INTERNET` for the local-workstation HTTP client only. It is a normal
permission: no runtime prompt is added, and the optional location/activity permissions remain
gated exactly as before. No cloud endpoint, account, analytics, telemetry or proprietary SDK was
introduced; every URL is built from a manually configured host/port or a discovered LAN address.

The old test was not deleted or weakened. Its original rationale above is preserved verbatim in
the Javadoc; the test now asserts that INTERNET **is** declared, still rejects
`ACCESS_COARSE_LOCATION`, and still relies on the two framework tests that prove optional
permissions are not requested while their guards are off.

## Left to a human

Whether the original no-INTERNET rule should have been kept by moving the transport entirely out
of the app process. No such redesign was in scope, so the ticket's explicit transport requirement
wins here.
