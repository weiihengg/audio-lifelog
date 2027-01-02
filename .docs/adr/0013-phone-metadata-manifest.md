# ADR 0013: Phone Metadata Manifest Endpoint & Storage Seam

- **Status:** Accepted
- **Date:** 2027-01-01
- **Issue:** #131 (PR #139)

## Context

Desktop discovery of phone recordings previously relied on waiting for full audio uploads to `/api/v1/sessions/upload`. Users need to see what recordings exist on their phone immediately (grouped by day with `↗ On phone` status) without reading, hashing, or transferring audio bytes over the network.

## Decision

1. **Metadata-only endpoint:** Add `POST` and `GET /api/v1/phone/manifest` in `workstation-core` (`receiver.rs`), protected by constant-time `X-Lifelog-Token` validation and a dedicated **8 MiB** `DefaultBodyLimit` (separate from the 512 MiB audio upload limit).
2. **Atomic persistence & merge contract:** Persist manifests to `<storage_root>/phone_manifest.json` via `save_phone_manifest_merged` (`storage.rs`).
   - Entries are keyed by `(device_id, session_id)` (defaulting `device_id` to `"default"` for legacy/single-phone payloads).
   - Default mode (`replace: false`) merges incoming entries so a partial or empty POST never wipes previously discovered recordings and a second phone never clobbers the first.
   - Explicit `replace: true` replaces only that `device_id`'s entries while preserving other devices.
   - Staleness guards reject older `manifest_version` or older client `updated_at_ms` per device with `409 Conflict`.
   - Corrupt `phone_manifest.json` fails loud (`500 Internal Server Error` on `GET`, error without overwriting on `POST`).
   - Incoming payloads are capped at `MAX_PHONE_MANIFEST_ENTRIES = 5000`.
3. **Deduplication:** `merge_phone_manifest_with_sessions` (`storage.rs`) marks entries `imported` when matched by local `session_id` or known `transfers` SHA-256 digest; `store.js` mirrors `session_id`-level deduplication client-side.
4. **Backward compatibility & current Android limitation:** `GET /api/v1/sessions` and Android `PhoneManifestBuilder` payloads without `device_id`/`manifest_version`/`updated_at_ms` remain fully compatible. Optional fields `duration_ms` and `sha256` are accepted as `null`/omitted. **Known limitation:** the current Android producer does not yet emit `device_id`, `manifest_version`, or client `updated_at_ms`, so until a follow-up Android client update ships, multi-phone separation and per-device stale-write rejection (`409`) are enforced server-side only for clients supplying those fields (single-phone payloads default to `device_id = "default"` without a client stale guard).

## Consequences

- Android never reads or hashes audio bytes during manifest discovery, preserving battery.
- Multi-phone and partial re-POSTs are safe by default; stale updates fail loudly with `409`.
- Concurrent `POST /api/v1/phone/manifest` requests are serialized by `ReceiverState::manifest_write_lock` so read-modify-write merges cannot drop updates.
- Follow-up Android update should emit stable `device_id`, `manifest_version`, and `updated_at_ms` to enable multi-phone isolation and client-side stale rejection on devices.
- Per-row Import / Sync All is deferred to the #140 stack.
- Note: if a local audio file is imported outside `transfers` and its `session_id` differs from the phone's `session_id`, it cannot be SHA-256-matched without hashing local files.
