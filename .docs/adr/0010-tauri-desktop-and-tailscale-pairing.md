# ADR 0010 — Tauri Workstation App, Tailscale/HTTPS Transport Policy & Zero-Cloud QR Pairing

**Status:** Accepted for v0.0.7

To deliver a native macOS Workstation first while keeping Windows (`x86_64`, `ARM64`) and Linux (`x86_64`, `ARM64`) builds first-class, we chose **Tauri (Rust + Web UI)** with a **native Rust HTTP receiver** (`/health` + `/upload` + SHA-256 verification) over SwiftUI (macOS-only), Electron (heavier runtime), or spawning `ingestion_server.py` as a Python sidecar. Verified sessions land in a simple 3-stage root (`Incoming/` → `Processing/` → `Archive/`, default `~/Lifelog/`) so `v0.0.7` validates file transfer cleanly without coupling to `v0.0.8+` transcription.

To support flexible user-entered endpoints without compromising transit security, Android's `LocalHostPolicy` permits `https://` for any host (requiring TLS + a non-empty `X-Lifelog-Token`) and permits `http://` **only** over encrypted tunnels (Tailscale `100.64.0.0/10` and `*.ts.net`) or local networks (RFC1918, loopback, `*.local`), failing closed on cleartext `http://` to public hosts. Device authentication uses **zero-cloud QR pairing** (sharing `{ url, token }` from the Workstation to Android in one scan) rather than Google OAuth, preserving `INTENT.md`'s zero-third-party-cloud guarantee while avoiding manual token typing.
