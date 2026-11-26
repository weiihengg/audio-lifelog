# Ticket 06 — pre-agreed test seams

Scope from the ticket, the v0.0.3 spec (Implementation Decision 2, Testing Decision 1, User Story
2) and Critique 05 C4/C5: observe the platform's normal call state, translate it into the SAME
`AudioFocusEvent` inputs the focus path already feeds into `LifelogRuntime.dispatchFocus`, reuse the
one debounce timer and one pause/resume/finalize implementation, and append call start/end/outcome
through ticket 02's single `TriggerEventStore`. The domain-clock base is `sampler::nowSeconds()`
(elapsed realtime), never wall-clock epoch seconds; the UTC `EventClock` remains a separate stamp
for the event record. Out of scope: service reboot/boot (07/08), viewer (03), Wi-Fi auto-arm (11),
any second timer/recorder/store or permission UI. No device, emulator, real telephony, SIM or phone
call is claimed.

1. **Call input seam (`call/CallStateManager.handle(CallState)`, pure JVM).** The production class in
   `app/src/main` owns two injected time seams (UTC `EventClock`, domain-seconds `LongSupplier`), maps
   a call state onto an existing `AudioFocusEvent`, calls the ONE `FocusDecisionSink` the focus path
   uses, and appends `CALL_STARTED`/`CALL_ENDED` with the derived outcome through the single store
   owner. Tests inject a controlled `StepClock` for UTC and a separate controlled `LongSupplier`
   for domain seconds; they observe only output adapters (recorder commands, part/JSON files, event
   entries, returned outcome). Catches wrong translation, duplicate pauses/starts/finalizations,
   a missed late-resume decision and a bypass of the store owner; misses OS delivery and real
   radio behaviour.

2. **Platform adapter seam (`call/AndroidCallStateListener.map(int)`, JVM).** The production
   `TelephonyCallback.CallStateListener` adapter maps `TelephonyManager.CALL_STATE_*` constants to
   the three public `CallState` values and forwards them to the one manager. Tests call the public
   static mapper with compile-time constants, with no framework object. Catches a wrong
   platform-to-domain mapping; misses registration negotiation with the OS.

3. **Framework delivery seam (existing `ServiceLifecycleIntegrationTest`, Robolectric).** With no new
   Robolectric class or `@ConscryptMode` annotation (README inventory unchanged), `ShadowTelephonyManager`
   drives the real registered `TelephonyCallback.CallStateListener`; the observation is the app's
   shared event store containing `CALL_STARTED`/`CALL_ENDED` only while armed. This proves the
   production observer in `app/src/main` is wired to the runtime, not merely that a JVM fixture works.
   It does NOT claim a real telephony stack, SIM, permission grant on a device, or a phone call.

4. **Shared decision seam (no new seam).** Focus and call inputs both go through
   `LifelogRuntime.dispatchFocus`, which applies a `TimerTick` from the same injected domain seconds
   BEFORE the input. Idempotence lives in the existing `DebounceStateMachine` (a second loss while
   SUSPENDED, or a second gain while RECORDING, emits no command). Tests interleave both producers
   and assert command counts; no state-machine branch, timer or pause/resume rule is duplicated.

Every suite observes public seams: no private method, private field or mocked event store. The
clock-base regression pins UTC millis and domain seconds to DIFFERENT values so a wall-clock tick
cannot masquerade as a debounce tick (Critique 05 C5).
