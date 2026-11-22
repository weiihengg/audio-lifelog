# 08: In-app audit dashboard

**ticket-id:** AUD-001-08
**title:** In-app audit dashboard
**type-tag:** [design]
**quality-threshold:** 85
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** 05 - Audio/storage

**What to build:** Session list with timestamps, durations and sizes, scrubbing playback, and per-session deletion.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] List shows every finalized session with timestamp, duration, and size. **Evidence:** Dashboard inspection against files on disk.
- [ ] [blocking] Playback supports scrubbing. **Evidence:** Emulator interaction; seek position changes.
- [ ] Delete removes both the audio file and its metadata JSON after confirmation. **Evidence:** Filesystem listing before and after.
- [ ] Empty state renders when no sessions exist. **Evidence:** Fresh install screen.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 85 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 85 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
