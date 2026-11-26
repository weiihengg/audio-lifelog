# Ticket 08 — pre-agreed test seams

Scope from ticket 08, v0.0.3 spec (Implementation Decision 2, User Story 3), the task-07 restore
seam/notes and Critique 07 concern 3: after `BOOT_COMPLETED`, restore the persisted armed state
through the ONE `ArmedStateStore` flag and the SAME two mandatory grants the service already gates,
using ONE `ArmedStateRestorer` decision and ONE `TriggerEventStore`. Boot, restore success and
restore refusal are observable in that single event timeline. The boot entry re-arms through the
ordinary `ACTION_ARM` service path (Critique 07: no service instance exists at boot, so the
service's `Rearm` callback cannot be reused); it must not add restore logic, a second flag or a
permission beyond `RECEIVE_BOOT_COMPLETED`. Out of scope: tickets 09-17, a device/emulator/real
reboot, any new prompt, any new permission for call state. Evidence is JVM/Robolectric framework
state only.

The task-6 carry-over (in-flight call state is not persisted; restore-call vs inert-on-reboot and
`READ_PHONE_STATE` are a human decision) is NOT a test seam. It is recorded verbatim, before any
behaviour choice, in `build-summaries/08-call-state-carry-over.md`; no call state is persisted and
no product choice is made for calls by this ticket.

1. **Boot decision seam (`BootRestoreCoordinator.onBootCompleted()`, pure JVM).** Production class
   in `app/src/main` records one boot observation in the real `TriggerEventStore` and delegates the
   whole restore decision to one `ArmedStateRestorer` (flag, read-only permission probe, outcome
   event, one injected `Rearm`). Tests inject a controlled flag, permission probe, real temporary
   event store and counting re-arm; they observe only the returned outcome, callback count and
   structured store entries. Catches a wrong gate, a missed reason, a second store owner, a silent
   request and a second restore implementation; misses OS delivery (covered by seam 2) and manifest
   wiring (covered by seam 3).

2. **Boot event seam (public `BootAndRestartReceiver.onReceive(Context, Intent)`, existing
   Robolectric suite).** Tests inject a real `Intent.ACTION_BOOT_COMPLETED` into the production
   receiver and observe the ordinary ARM intent through `ShadowApplication.getNextStartedService()`
   plus `ShadowSensorManager` / `ShadowNotificationManager` / public service accessors when that
   emitted intent is driven through `startCommand`. A non-boot intent must produce nothing. Revoked
   grants and a stored-disarmed flag must start no service and record the named refusal. Catches a
   receiver that bypasses ARM, arms without permission, or writes to a second store; misses a real
   system boot and real Android background-FGS enforcement.

3. **Packaging seam (pure JVM, AGP merged manifest on the test classpath).** Reads the same
   `com/android/tools/test_config.properties` path ticket 02 already uses and asserts the receiver
   is packaged with the `BOOT_COMPLETED` intent filter and that `RECEIVE_BOOT_COMPLETED` (the normal
   permission the boot event requires) is declared; also asserts no `READ_PHONE_STATE` was added.
   Catches a test-only receiver and a silent extra permission; misses real OEM boot behaviour.

No private method, private field or mocked event store is used by any suite. No new Robolectric
class or `@ConscryptMode` annotation is introduced: the boot framework tests live in the existing
`ServiceLifecycleIntegrationTest`, so the README host-only shim inventory stays unchanged.
