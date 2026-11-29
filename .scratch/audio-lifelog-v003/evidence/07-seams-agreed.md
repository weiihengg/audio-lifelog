# Ticket 07 — pre-agreed test seams

Scope from the ticket, the v0.0.3 spec (Implementation Decision 2, Testing Decision 1, User Story
3) and Critique 06 concern 2: a START_STICKY service restart restores the PERSISTED armed state
without opening the app, re-arms only when the stored flag is armed and the mandatory permissions
still hold, otherwise stays disarmed and records why through ticket 02's one `TriggerEventStore`.
Sensor listeners and the foreground notice are established exactly once. Out of scope: BOOT_COMPLETED
(08), any later ticket, any new permission prompt, any boot receiver. No device/emulator/real process
death is claimed — the restart is injected through a public seam and observed as JVM/Robolectric
framework state.

The task-6 carry-over (call state is not persisted on detach; restore-call vs inert-on-reboot) is a
human decision, not a test seam: it is recorded verbatim in `build-summaries/07-call-state-carry-over.md`
BEFORE any behaviour choice, and no call state is persisted by this ticket.

1. **Restore decision seam (`ArmedStateRestorer.restore()`, pure JVM).** The production class in
   `app/src/main` reads the one `ArmedStateStore` flag, checks the two permissions the service
   already treats as mandatory, appends ONE outcome entry through the real `TriggerEventStore`
   (temporary directory, injected clock/battery), and calls ONE injected re-arm callback. Tests
   inject a controlled flag store and a boolean re-arm callback and observe only the returned
   outcome, the callback count and the store entries. Catches a wrong gate, a missed reason, a
   second store owner and a silent request; misses OS delivery (covered by seam 3).

2. **Restart callback seam (public `LifelogForegroundService.restoreAfterRestart()`, Robolectric,
   existing suite).** The production `onStartCommand(null, ...)` branch — the START_STICKY redelivery
   — calls this same public method, so injecting a restart in a test exercises production code.
   Observations are public framework state: `ShadowSensorManager.getListeners()`,
   `ShadowNotificationManager.size()`/`getNotification(1)`, the service's existing public
   `state()` / `isSensorListenerRegistered()` / `isAudioFocusListenerRegistered()` /
   `isCallListenerRegistered()`, and the shared event store. Catches double registration, a
   duplicate foreground notice and a restore that arms while the stored flag is off; misses a real
   OS process kill.

3. **Flag persistence seam (Robolectric, existing suite).** `SharedPreferencesArmedStateStore` is
   the only owner of the durable boolean. The service writes it from the single state-change sink;
   no service field holds a copy. Tests arm/disarm through the real service, then read the flag out
   of band and restart a fresh service instance; they also flip the flag out of band to prove the
   restart reads the store rather than a live field. Catches a second flag copy and a missing write;
   misses a real device power-loss during the commit.

No private method, private field or mocked event store is used by any suite. No new Robolectric
class or `@ConscryptMode` annotation is introduced, so the README's host-only shim inventory is
unchanged.
