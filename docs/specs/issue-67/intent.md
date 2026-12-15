# Spec — QR pairing: built-in camera scan + paste fallback (Issue #67)

**Status:** Proposed — awaiting human approval. No code has been written and no branch has been created.
**Scope note:** The v0.0.7 Workstation feature this belongs to is already built and merged (sub-issues #68–#75, PRs #76–#84). This spec covers only the remaining open item on #67: the QR pairing flow flagged on 8 December.

## Problem Statement

On Android, pairing to the Workstation currently starts with a "Scan Pairing QR" button. That button hands the job to a separate third-party QR-scanner app and only offers a paste box if that app happens to be installed. On many phones the scan path therefore does nothing useful, and the user is left with a cryptic fallback. The user wants to pair by pointing the phone camera at the Workstation's QR code, and also to have an obvious way to type or paste the pairing code when scanning isn't practical.

The pairing payload itself is already correct: the Workstation shows a QR code containing `{"url": "...", "token": "..."}`, and the phone already has a parser and a save path that validate the URL and token against the transport-security rules. The gap is capture and the choice of how to input the code — not the payload format or the security rules.

## Solution

Add a built-in camera scanner to the Android Settings screen and keep a first-class paste option. Both paths should produce the same pairing payload and hand it to the same existing validation and save logic, so there is one definition of a valid pairing code.

1. **Built-in camera scan.** A "Scan Pairing QR" action opens the phone camera directly (no extra app). When a QR code is read, the payload is parsed and applied using the existing pairing parser and the existing settings save path.
2. **Paste/type option.** A "Pair by pasting code" action (always available, not only as a fallback) opens a small text box for the pairing JSON and applies it with the same validation.
3. **Clear feedback.** Plain-language states for scanning, camera permission needed or denied, no code found, invalid/unsafe code, and paired successfully. Denying camera permission must not block pairing — the paste option remains.
4. **One validation path.** Reuse the existing pairing parser and settings save path so the URL policy, token requirement, and "no partial save on invalid input" behavior are unchanged.

## User Stories

1. As an Android user, I want to tap "Scan Pairing QR" and point the camera at the Workstation's QR code, so that the Workstation address and token are entered without typing.
2. As a user without a camera (or who prefers typing), I want a "Pair by pasting code" option, so that I can paste the details shown by the Workstation.
3. As a user who has just denied the camera permission, I want a clear explanation and the paste option still available, so that pairing is not blocked by a permission mistake.
4. As a user who scans an old or wrong code, I want a clear error and my current settings left untouched, so that I can fix it and try again.
5. As a user, I want the existing paste workflow to keep working exactly as before, so that nothing that already works breaks.
6. As a privacy-conscious user, I want the scan to happen entirely on the phone, so that no camera frames or pairing codes leave the device.

## Implementation Decisions

- **Capture:** Add a small camera-screen flow (camera preview + on-device QR recognition) using CameraX for the preview and the ZXing Java barcode decoder for recognition. The decoder is isolated behind a narrow `QrCodeDecoder`-style seam so the rest of the flow can be tested with a fake decoder. Recognition runs entirely on-device; no frame or payload is sent anywhere.
- **Input contract:** The scanner and the paste box both produce a raw string. The string goes through the existing pairing parser, which already enforces JSON shape, the transport-security policy (cleartext only to allowed networks, HTTPS requires a token), and non-empty address/token. The result is applied with the existing settings save/render path, preserving the current single-writer behavior and the "no partial save on invalid input" rule.
- **Permission handling:** Request the camera permission with a plain-language rationale. If denied or permanently denied, show an actionable message and keep the paste option available. Do not crash or silently do nothing.
- **UX:** Keep the existing "Scan Pairing QR" label/placement, add the paste action next to it, and reuse the existing invalid-pairing error dialog. Add a short "no code found — try again" state rather than a dead end.
- **Desktop:** No change to the Workstation's QR payload or rendering for this ticket. If a manual phone test shows the Workstation's QR itself is unreadable (for example, too small or low contrast), that is a separate follow-up; the ticket's acceptance criterion includes a real-device scan check to catch that.
- **Trade-offs:** A built-in camera adds one permission and a camera-preview screen, plus a camera library dependency, in exchange for not depending on a third-party scanner app being installed. An on-device decoder keeps the zero-cloud promise; a network/decoder service would break it. The paste option stays as the accessible fallback for users without a camera or with the camera denied.

## Edge Cases

- Camera permission granted, denied, or permanently denied.
- Device has no usable camera.
- Camera open but no QR in view; user backs out.
- QR contains valid JSON but a URL the transport policy rejects (e.g. public cleartext HTTP) — rejected, existing settings unchanged.
- QR contains HTTPS with an empty/missing token — rejected (HTTPS requires a token).
- QR is malformed JSON, missing `url`, or has extra/unknown fields — clear error, no partial save.
- The user scans a code for a different Workstation/address than the one currently shown — the code wins; the paired address is what was scanned (the existing flow replaces the address/token).
- Screen rotation or leaving the scanner screen mid-scan.
- Rapid repeated scans / duplicate apply calls — the second apply is idempotent for the same values.
- The user pastes a token only, or a truncated JSON — clear error explaining the expected format.

## Testing Decisions

- Test at the highest seam that can run in CI: a fake decoder returns known strings; exercise the scan-result → parse → apply flow and the paste flow through the existing settings activity/parser.
- Add Robolectric/unit tests for: valid payload applies and persists address + token; invalid JSON, missing `url`, and policy-rejected URLs are rejected without overwriting existing settings; the camera-denied/no-scanner path surfaces the paste option (UI state, not a real camera).
- Keep the existing pairing parser and settings QR tests green.
- Real camera capture and a real QR scan are device-only: document the exact manual check (install the debug build, grant camera, scan the Workstation QR, confirm the address/token fields, then run a test upload). Do not claim on-device verification from Robolectric.
- A green suite must be able to fail: the scan-flow test must fail if the decoder result is not wired to the parser (verified by temporarily breaking the wiring on a scratch copy).

## Scope

**In:** Android Settings pairing UX only — built-in camera scan, paste/type option, camera permission and error handling, tests, and the device-only manual check.
**Out:** The desktop Workstation app and its QR rendering, the upload/file-transfer protocol, transcription/RAG, and any other v0.0.7 work (already merged).

## Further Notes

- The existing code already has a paste path and a parser; this ticket replaces the external-scanner dependency with a built-in camera and makes paste a first-class choice.
- The pairing payload is `{"url": "...", "token": "..."}`; the Workstation's desktop UI already generates it.
- Build note: the repo's main working tree is currently dirty with files that already exist in `main` (leftovers from the v0.0.7 work) and is on an older branch. This ticket's work must start from a clean branch off the latest `main`, not from that dirty tree.

## Effort

- **Tier:** M
- **Estimated:** ~120 minutes
- **Rationale:** One new camera screen with permission handling, a second input path that reuses the existing parser/saver, a decoder seam with tests, and one real-device pairing check. No changes to the transport, receiver, or file-transfer code.

## Quality Threshold

- **85/100** for the automated ticket gate. All functional and safety criteria below must pass; the real-device scan check is a required manual acceptance step and must be recorded as device-only (it cannot be verified in CI).

## Acceptance Criteria

1. "Scan Pairing QR" opens the phone's camera directly (no third-party scanner app required) and, when a QR is read, pairs the Workstation using the existing parser and save path.
2. "Pair by pasting code" is always available, accepts the same `{"url","token"}` payload, and applies it with the same validation.
3. Camera permission denied or unavailable shows a clear message and still offers the paste option; the app does not crash or silently fail.
4. Invalid, malformed, or policy-rejected codes are rejected with a clear message and leave existing settings unchanged.
5. Existing tests pass (`./gradlew testDebugUnitTest`), and new tests cover the fake-decoder scan flow, the paste flow, and the rejection cases.
6. On a physical device, scanning the Workstation QR pairs the app and a test upload/sync succeeds (recorded as a device-only check with the exact steps).