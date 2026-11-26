# Decision note — companion-digest verification (ticket 07)

Status: **inherited from task 06 and recorded for the human; no receiver change made here.**

## Source A — ticket 07

> "- [ ] Only unsynced audio and companion metadata are uploaded, with checksum verification before the session is marked Synced."

## Source B — spec, User Story 23

> "23. As a user offloading recordings, I want the phone and workstation to verify the SHA-256 cryptographic checksum of each audio and metadata file upon upload, so that corrupted or incomplete transfers are rejected and retried."

## Source C — task 06 build summary, Known limitations

> "- `X-Lifelog-Metadata-SHA256` is computed, sent and tested, but the task-05 receiver ignores it; a corrupted companion JSON is rejected by its JSON parse, not by digest verification."

## What is in code

`SyncCoordinator` computes and sends both digests but requires only the audio digest echo in the
200 `verified` response before writing SYNCED. Ticket 07 reuses that coordinator unchanged and
adds no second verification path. The companion JSON is uploaded with every unsynced part and
remains on disk.

## Human action requested

Decide whether the workstation receiver must echo and verify `X-Lifelog-Metadata-SHA256` before
acknowledgement. Changing it affects the already-passed task-05 and task-06 contracts, so this
ticket does not do it unilaterally.
