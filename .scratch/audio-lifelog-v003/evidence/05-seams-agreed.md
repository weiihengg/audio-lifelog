# Ticket 05 — pre-agreed test seams

Scope from the ticket and spec: focus gain, transient loss and loss are translated into the
EXISTING pause/resume/finalize decisions; transient loss pauses and records a timestamped
interruption; gain inside the debounce window resumes the same session and part; gain after the
window finalizes with no resume; no second timer or duplicate decision logic; focus inputs and
outcomes go through ticket 02's single event-store owner. Out of scope: telephony (06), service
reboot/boot (07/08), viewer changes (03). No device, emulator, real audio focus or phone call is
claimed.

1. **Focus input seam (`AudioFocusManager.handle(AudioFocusEvent)`, pure JVM).** The production
   class in `app/src/main` owns the clock reading, the interruption append and the dispatch to the
   runtime. Tests inject one controlled `EventClock` (also given to the real `TriggerEventStore`)
   and submit public `AudioFocusEvent` values; they observe recorder commands, part files, the
   store's public `entries()`, and the returned `FocusOutcome`. Catches wrong mapping from event to
   pause/resume/finalize, duplicate commands, wrong session/part and missing/late events; misses
   real `AudioManager` callback delivery and device clock behaviour.

2. **Platform adapter seam (`AndroidAudioFocusListener.map(int)` and `onAudioFocusChange`, JVM).**
   The Android listener is production code in `app/src/main`; a static public mapper turns the
   platform's focus constants into the same domain event values. Tests use the compile-time
   `AudioManager` int constants and call the mapper directly, with no framework object. Catches a
   wrong platform-to-domain mapping; misses real registration/grant negotiation with the OS.

3. **Runtime decision seam (`LifelogRuntime.dispatchFocus`, pure JVM).** The runtime applies one
   `TimerTick` from the SAME injected clock before each focus event, so debounce expiry is checked
   by the existing timer branch, then hands the focus event to the existing state machine. Tests
   observe only output adapters; no domain `Transition` crosses this seam (the returned
   `FocusOutcome` is a derived result for the event record, not a consumed transition). Catches a
   second timer, expiry that fails to finalize, and a resume after expiry; misses OS scheduling of
   ticks, which this ticket does not introduce.

4. **Recorder/event seam (same suite).** The real `AudioCaptureCoordinator` drives a fake
   recorder writer with the injected clock and a real app-private `TriggerEventStore`; the store's
   `recordInterruption` is the one append seam used by the focus manager. Tests read command order,
   started part paths, companion JSON and timestamped `INTERRUPTION` entries. Catches a second
   pause, an extra START, a part change across a resume, rotation during a focus pause and a
   bypass of the store owner; misses encoded audio (the fake writes filler bytes).

5. **Rotation-policy decision from Critique C4 (no seam added).** C4 concern 4 suggested a
   `RotationPolicy` hook. The existing coordinator already suppresses `onClockTick` rotation while
   `paused` and excludes suspended time from `partActiveMillis`; focus loss/resume reach it as the
   same PAUSE/RESUME commands as a lift. A new policy hook would be speculative generality, so the
   suite instead pins the behaviour through test 4: no rotation across a focus pause that outlasts
   a chunk boundary. Recorded here and in the build summary; no chunk controller duplicate.

Every suite is plain JVM JUnit; no new Robolectric class is added, so the README
`@ConscryptMode(OFF)` inventory is unchanged. No test reads a private field, calls a private
method or mocks the event store.
