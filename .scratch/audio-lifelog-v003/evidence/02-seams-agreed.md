# Ticket 02 — pre-agreed test seams

The ticket fixes the boundary itself: "Tests use an injected clock and observable file effects;
no device or emulator is required or claimed." All suites are plain JVM JUnit tests with a
`TemporaryFolder` standing in for `filesDir`. No Robolectric suite is added, so the README's
host-only `@ConscryptMode` inventory is unchanged. Tests observe the real JSONL file produced by
the real production store; no private method, internal codec helper or collaborator is faked.

1. Structured-entry seam (`TriggerEventStoreTest`, pure JVM): public `recordTransition`,
   `recordGuardRejection`, `recordInterruption`, `recordChunkRotated` and `recordBatteryChanged`
   methods append to the injected directory; the resulting `logs/trigger_events.jsonl` is read
   back and asserted field by field (injected-clock `timestampUtc`, `eventType`, `fromState`,
   `toState`, `reason`, `batteryPct`, `details`). Catches missing/mislabelled fields; misses the
   Android `Context` path.
2. Throttle seam (same suite, pure JVM): repeated identical guard rejections across many sensor
   samples, then a reason change and a state change; battery values repeated then changed.
   Catches per-sample growth; misses real sensor cadence.
3. Bound/prune seam (same suite, pure JVM): a small entry cap and a short age window with an
   injected clock; asserts FIFO order, the exact surviving set, deterministic rewriting and no
   leftover temporary files. Catches unbounded disk growth; misses real elapsed days.
4. Persistence and app-private locality seam (same suite, pure JVM): two store instances over the
   same injected `filesDir` observe the same entries across a restart; the only file created is
   `logs/trigger_events.jsonl`, nothing is written beside it, and the packed manifest declares no
   `INTERNET` permission. The production `forApp(Context)` factory is verified to derive its path
   from `getFilesDir()` by signature/source inspection, not by claiming a device run. Catches a
   second storage owner, external paths and telemetry; misses a physical filesystem.

Not tested here (correctly out of scope, per the ticket): the viewer/export (ticket 03) and the
chunking, focus/call and restore producers (later tickets). Those tickets will call the store's
record methods; this ticket supplies only the seam.

No device or emulator is used or claimed. The `@ConscryptMode(OFF)` shims listed in the README
belong to pre-existing Robolectric suites and are not touched by this ticket.
