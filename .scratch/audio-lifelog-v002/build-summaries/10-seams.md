# Ticket 10 — agreed seams for the end-to-end acceptance run

One command must prove the v0.0.2 guards and the offload chain together. Tests observe only
these public seams; no production internals are mocked and no private method is called.

| # | Seam | Public boundary | Catches | Misses |
|---|------|-----------------|---------|--------|
| A | Zero-bloat defaults | `Settings.defaults()` accessors plus the shipped dependency/manifest files as data checks | A default drifting from FACE_DOWN_ONLY / wifi off / transit off / 30 s / nightly on / AUTO_MDNS / 48 h / empty token, or a cloud/analytics/proprietary dependency entering the build | Runtime permission dialogs and on-device behaviour |
| B | Context guards | `DebounceStateMachine.onEvent(DomainEvent) → Transition` (states, recorder commands, haptics, `SessionMetadata`) | Face-down, face-up, transit and network-filter states producing START / PAUSE / STOP with one metadata write | Real sensor cadence, real SSID, real activity classification |
| C | Offload handoff | `NightlyOffloadRun.run(...)` with injected `SyncStateStore`, `ServiceResolver` and `SyncCoordinator(SyncTransport)`; the fake transport writes a real file bundle at the existing `UploadRequest` seam | An unsynced finalized part is selected, hashed and turned into the exact audio+metadata+headers payload; PENDING/FAILED state is durable | A real socket, mDNS discovery and WorkManager dispatch |
| D | Receiver verification and transcript | `ingestion_server.create_app(config)` via Starlette `TestClient` with the **real** `SubprocessVerificationRunner` calling `verify_audio.py --json` on the bundle bytes | Token check, SHA-256 check, structured staging, a genuine transcript document from real inference | A live HTTP socket, a LAN responder, an Android client |
| E | Dashboard badge | `SyncCoordinator.sync(...)` fed by a transport whose verified response comes from the receiver receipt, then `DashboardController.badgeFor(...)` and `SyncBadge` | Pending → Synced is derived only from recorded state; the badge never guesses from a file | Screen rendering and touch interaction |

Artifact relay (no fabricated evidence): Java writes C's bundle; Python reads those exact bytes
for D and writes a receipt containing the verified digest and transcript path; Java E reads that
receipt and refuses to proceed if its digest disagrees with the local audio. The shell script is
the only orchestrator; every stage writes a real file under
`.scratch/audio-lifelog-v002/evidence/acceptance/`.

Device-only steps are listed in `scripts/acceptance-v002.sh` output and in `10.md`; none is
claimed as observed here. There is no new production behaviour in this ticket: the harness only
adds tests, one committed audio fixture, the runner script and documentation.
