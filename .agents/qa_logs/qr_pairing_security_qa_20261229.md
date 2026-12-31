# QA Log — Offline QR Scanner & Pairing Security Hardening (2026-12-29)

## Scope
- Built-in offline CameraX + ZXing `core` QR scanner (`QrScannerActivity`, `activity_qr_scanner.xml`, `bg_qr_viewfinder.xml`)
- Removed untrusted external scanner intent (`com.google.zxing.client.android.SCAN`) and `<queries>` entry
- Strict dependency-free JSON & URL validation in `PairingQrPayload`
- IPv4 leading-zero octet rejection in `LocalHostPolicy`
- Desktop `settings_modal.js` plain-English address labels, **Copy Setup Code** button, QR render error surfacing, and timer cleanup

## Independent Multi-Agent Persona Matrix

| Persona | Agent / Run | Key Checks & Findings | Resolution | Verdict |
|---|---|---|---|---|
| **Security & Hostile Edge-Case Auditor** | Subagent `c49ac02b` | Found: (1) cancel vs. decoded-frame race in `QrScannerActivity`, (2) missing `isFinishing()/isDestroyed()` guard in `startCamera()` listener, (3) lone UTF-16 surrogates & non-ASCII tokens in `PairingQrPayload`, (4) `rawJson.trim()` stripping leading control chars, (5) leading-zero IPv4 octets in `LocalHostPolicy`, (6) missing dimension/stride guards in `decodeQrFromImage`, (7) overloaded `EXTRA_QR_PAYLOAD` extra + missing pre-IPC length check, (8) silent `QRCode.toCanvas` failure & overlapping timer in `settings_modal.js`. | All 8 items fixed in-place and covered by new regression tests in `PairingQrPayloadTest`. | **PASS** |
| **Accessibility, UX & Spec Reviewer** | Subagent `af960777` | Found: (1) `IllegalArgumentException` crash risk on camera-less devices in `startCamera()`, (2) missing `accessibilityLiveRegion="polite"` on `qr_scanner_status`, (3) duplicate `contentDescription` on invisible viewfinder box + missing border, (4) `JSON` jargon in copy + unused strings, (5) unpadded `EditText` in paste dialog. | All items fixed (`bg_qr_viewfinder.xml`, `importantForAccessibility="no"`, `accessibilityLiveRegion="polite"`, `"setup code"` plain-English copy, unused strings removed, padded `EditText`, `IllegalArgumentException` caught). | **PASS** |
| **Desktop / Rust / Python Gate** | Automated suites | `cargo test -p workstation-core` (29/29), `cargo clippy --all-targets -- -D warnings` (PASS), `ruff check backend release tests` (PASS), `python3 -m unittest discover -s tests -v` (110/110), `npm run build` + `node --test tests/*.test.mjs` (34/34). | Re-run after QA polish fixes. | **PASS** |
| **Happy-Path Android Hardware Camera** | Physical device | Live CameraX preview & autofocus QR decode on physical Android device. | Cannot execute in headless Linux container. | **NOT EXECUTED (OS/hardware gap)** |
