# Ticket 04 — pre-agreed test seams

Scope from the ticket: rotation at the chosen limit (30 min default / 60 min / Off), same logical
session id across parts, no dropped audio at a boundary, one `CHUNK_ROTATED` event per rotation
through ticket 02's public append seam, multi-hour sessions simulated with an injected clock.
No device, emulator, audio codec, focus/call handling, service reboot or viewer change is claimed.

1. Rotation-decision seam (`ChunkedSessionTest`, pure JVM): the production
   `AudioCaptureCoordinator` takes a `ChunkDuration` from the one `Settings` record and a
   `ChunkRotationSink`, plus the existing `RecordingClock`, `RecorderBackend` and
   `RecordingStore` seams. Tests advance a fake clock in wall-clock minutes, call the public
   `onClockTick()`/`handle()` entry points, and observe real part files, companion JSON, recorder
   command order and sink calls. Catches wrong boundaries, Off still rotating, paused time
   counting, dropped audio (no stop→start pair) and a changed session id; misses Android
   scheduling and real MediaRecorder behaviour.

2. Event-producer seam (same suite, pure JVM): the sink is wired to the ticket 02 store's public
   `recordChunkRotated` method. Tests read `entries()` and the JSONL file in app-private
   `filesDir` and assert exactly one structured `CHUNK_ROTATED` entry per rotation with the
   opened part number. The coordinator never writes a file directly and does not know the event
   format. Catches a bypass of the store seam and duplicated/missing events; misses a second
   producer holding a separate store instance unless that case is exercised explicitly.

3. Single-owner seam (same suite plus one Robolectric observation): one `TriggerEventStore`
   instance is shared by both producers in a two-session simulation and retains both appends;
   `TriggerEventStore.forApp(Context)` returns the same owner to the producer's service and the
   ticket 03 viewer, and an append through that owner is visible in the viewer's list. Catches
   the per-instance clobbering recorded in critique 02 (C1) and critique 03 (C3); misses two
   processes, which this app does not create.

4. Settings seam (existing `SettingsDomainWiringTest`, Robolectric framework observation): the
   saved chunk length is visible in the service's single `Settings` snapshot at arm time, which
   is where the coordinator's limit is constructed. Catches a second defaults-bearing primitive;
   misses a mid-session settings change, which is deliberately an arm-time setting like the
   debounce window (recorded as an assumption in the build summary).

Every suite is JUnit; the Robolectric suite is a framework observation, not a device claim, and
carries `@ConscryptMode(OFF)` like the existing ones on this aarch64 host. No new Robolectric
class is needed, so the README shim inventory is unchanged. No test reads a private field, calls
a private method or mocks the event store.
