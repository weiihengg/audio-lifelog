# Ticket 03 — pre-agreed test seams

The ticket fixes the boundary: "Tests drive the screen and export through public seams with
injected events; no emulator or touch screen is claimed." Events enter each test only through
ticket 02's public append methods (`recordTransition`, `recordGuardRejection`,
`recordInterruption`, `recordChunkRotated`, `recordBatteryChanged`) on a real
`TriggerEventStore` rooted in the JVM/Robolectric app-private `filesDir`. The viewer and export
read that store **only** through `entries()`; neither calls `file()` or opens the JSONL file.
No device, emulator or rendered-screen claim is made.

1. Presentation seam (`EventLogFormatterTest`, pure JVM): public `rows(List<EventEntry>)` and
   `exportText(List<EventEntry>)` over an injected, already-read event list. Asserts newest-first
   order, one plain-language label per event kind/state/guard-reason, an empty list producing zero
   rows and a header-only export (no invented events), and the bounded-retention caption.
   Catches wrong order, raw enum leakage and placeholder rows; misses Android view wiring.

2. Export parity seam (same suite, pure JVM): the export text is built from the same list and
   formatter as the rows; asserts every visible row's four fields appear in the export in the
   same order. Catches a second, divergent timeline implementation; misses file effects.

3. Screen seam (`EventLogActivityTest`, Robolectric framework observation, JVM only): the real
   `EventLogActivity` is launched over the real app `filesDir`; events injected through the store
   appear in the real `ListView` adapter newest-first with timestamp/type/state/reason, and an
   empty store shows the empty-state view with zero rows. Catches broken view wiring and invented
   rows; misses rasterisation (Robolectric does not draw pixels).

4. Export-action seam (same Robolectric suite): clicking the real Export button writes a readable
   text snapshot to app-private `logs/event_log_export.txt` and shows it in an in-app dialog;
   the file content is asserted against the formatter's export of the same store snapshot.
   Catches a divergent export path and external writes; misses a share target / external app.
   Export stays in-app ("inspect") rather than adding an external-share/FileProvider path, which
   the ticket does not require and which would need new dependencies.

5. Navigation + hard-gate seam (same Robolectric suite): the main screen's Event Log button starts
   `EventLogActivity`; no runtime permission is requested by the viewer/export, and the packed
   manifest still declares no `INTERNET` permission. Catches missing entry point and telemetry
   creep; misses a physical device.

Not tested here (correctly out of scope): real sensor producers (later tickets), real touch
gestures, actual rendering, and whether the store actually pruned on a given day. The store does
not expose a prune signal, so the UI states the retention window as policy instead of claiming a
prune happened; adding such a signal would be a store/backend change and is routed to Head Engineer.

Every suite is plain JUnit; the two Robolectric suites observe framework wiring only and carry
`@ConscryptMode(OFF)` like the existing Robolectric suites on this aarch64 host. No device or
emulator is used or claimed.
