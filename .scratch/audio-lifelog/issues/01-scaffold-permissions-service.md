# 01: Project scaffold, permissions & foreground service

**ticket-id:** AUD-001-01
**title:** Project scaffold, permissions & foreground service
**type-tag:** [infra]
**quality-threshold:** 85
**status:** approved-provisionally — human confirmation of the canonical state model is still required before any build starts
**blocked by:** None (can start immediately)

**What to build:** Installable app on API 31-34 that requests RECORD_AUDIO, declares the microphone foreground-service type, shows a persistent notification while armed/recording, and prompts for battery-optimization exemption.

## Acceptance criteria (QA evaluates these)

- [ ] [blocking] App builds and installs on API 31-34. **Evidence:** ./gradlew assembleDebug succeeds.
- [ ] [blocking] RECORD_AUDIO is requested before any audio path is reachable. **Evidence:** Fresh install shows the permission dialog; denial leaves the service disarmed.
- [ ] Manifest declares FOREGROUND_SERVICE_TYPE_MICROPHONE. **Evidence:** Manifest inspection; service starts on API 34 without SecurityException.
- [ ] Persistent low-priority notification while armed or recording. **Evidence:** Notification dump on emulator while armed.
- [ ] Battery-optimization exemption prompt appears once in onboarding. **Evidence:** First-run flow observed end to end.

## Evaluation

- QA: score = 100 x (passed / total); Pass iff score >= 85 and every `[blocking]` criterion passed. See [../EVALUATION.md](../EVALUATION.md).
- Critique: five 20-point dimensions; Pass iff score >= 85 and no blocking concern. See [../EVALUATION.md](../EVALUATION.md).
