# ADR 0003 — Phone sync transport seams

**Status:** Accepted; decision 3 is in conflict with the retention rule of ticket 09 — see the
verbatim quotes and requested human ruling in
`.scratch/audio-lifelog-v002/build-summaries/09-synced-transition-decision.md` and ADR 0006. The
decision text below is left unchanged as the historical record.
**Scope:** `app/src/main/java/com/audio/lifelog/sync/**`, the sync fields of the one settings
record, `AndroidManifest.xml` (INTERNET declaration) and their JVM/Robolectric tests.

## Context

Ticket 06 needs a delivery path that can be tested without a live workstation, while guaranteeing
that a transfer is never claimed successful on a bad response. The existing receiver (AUD-002-05)
accepts one multipart POST with a single audio digest. The next tickets add a WorkManager worker,
a Sync Now button, badges and pruning; they need stable public seams and durable state.

## Decisions

1. **One abstract client seam.** `SyncTransport.upload(UploadRequest)` is the only payload seam.
   `HttpSyncTransport` is the one real adapter in `app/src/main`; its `HttpConnectionOpener` /
   `HttpConnection` pair is a narrow JDK-HTTP boundary that tests fake. A fake `SyncTransport` is
   enough to observe coordinator behaviour. `SyncTransportException` and
   `TransportTimeoutException` are the failure vocabulary.

2. **The coordinator owns policy, the transport owns bytes.** `SyncCoordinator` resolves the
   target, reads the whole `Settings` record, computes both SHA-256 digests, retries, checks the
   verified response and writes state. `HttpSyncTransport` only builds multipart bytes, sends the
   agreed headers and parses the response. Retry is therefore observable with a fake transport.

3. **Bounded retry only for timeout and 5xx.** Three attempts total with linear backoff; a 4xx,
   malformed response, generic I/O failure or exhausted budget does not retry. The coordinator
   records `FAILED` on every non-success exit, including an already-`SYNCED` part whose retry
   failed. A `Sleeper` seam keeps backoff out of test runtime.

4. **Verified response is the only route to SYNCED.** A 200 with `status == "verified"` and a
   `sha256` equal to the computed audio digest is required. A mismatched or missing digest fails
   the transfer; no success is inferred from a 2xx alone. State is keyed by `(sessionId,
   partNumber)` because v0.0.1 writes per-part metadata only. The spec's "update of metadata to
   SYNCED" wording is quoted verbatim in
   `.scratch/audio-lifelog-v002/build-summaries/06-sync-state-location-decision.md` and left to a
   human.

5. **Per-file checksums; one header is still receiver-compatible.** The audio digest goes in
   `X-Lifelog-SHA256`; the companion JSON digest goes in `X-Lifelog-Metadata-SHA256`, an additive
   client header. The receiver currently validates only the audio header. Ticket/spec/receiver
   wording is quoted verbatim in
   `.scratch/audio-lifelog-v002/build-summaries/06-digest-scope-decision.md`; the receiver change
   is a human ruling, not a silent reconciliation.

6. **Settings stay in one record.** Workstation address (AUTO_MDNS default, manual override) and
   48-hour retention were already in `Settings`; the local pre-shared token joins them with an
   empty default so an unconfigured device fails closed. `SharedPreferencesSettingsRepository`
   commits the whole snapshot in one transaction. No second defaults-bearing class exists.

7. **Local network only.** The normal `INTERNET` permission is declared for the HTTP client; it
   needs no runtime request. There is no cloud account, analytics, telemetry or proprietary SDK.
   The earlier no-INTERNET test wording is quoted verbatim in
   `.scratch/audio-lifelog-v002/build-summaries/06-internet-permission-decision.md`.

## Consequences

- Tests need no phone, router, mDNS responder, workstation, socket or live service. The production
  HTTP path exists in `app/src/main` and its bytes/headers are observed through a fake connection.
- mDNS resolution is not implemented here: `SyncTarget.resolve` consumes a discovered target
  supplied by the worker ticket and fails closed when AUTO_MDNS is unconfigured.
- The companion JSON digest is sent but not yet verified by the receiver; a human must decide
  whether to extend the receiver's header contract.
- Adding a second transport or state store is a new implementation of an existing interface.

## Superseding note — v0.0.3 ticket 09 (phone dual-digest gate)

Decisions 4 and 5 above remain the v0.0.2 record and are not rewritten here. Ticket 09 of the
v0.0.3 spec extends the phone gate: the coordinator now requires the verified response to echo
**both** the audio digest and the companion digest (`metadata_sha256` in the response JSON) before
it writes `SYNCED`; a wrong or missing companion echo writes `FAILED` with
`METADATA_DIGEST_MISMATCH`. The request headers are unchanged. The old audio-only receiver
contract and the verbatim source conflict are recorded in
`.scratch/audio-lifelog-v003/build-summaries/09-dual-digest-conflict-decision.md`. The receiver
itself is v0.0.3 ticket 10 and is deliberately not changed here; until it lands, a v0.0.2 receiver
cannot satisfy the new phone gate.
