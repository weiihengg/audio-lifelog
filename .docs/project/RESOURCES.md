# Audio-Lifelog v0.0.1 Resources

## Knowledge

- [Specification: Context-Aware Audio Lifelog (v0.0.1 MVP)](file:///home/ubuntu/Personal%20Projects/Audio-Lifelog_ProjectFolder/Audio-Lifelog/BuildPlan/Build_V0.0.1)
  The authoritative v0.0.1 requirement specification. Use for: core user stories, debounce rules, and testing seams.
- [Project Intent & System Architecture](file:///home/ubuntu/Personal%20Projects/Audio-Lifelog_ProjectFolder/Audio-Lifelog/BuildPlan/INTENT.md)
  Broad multi-phase architecture. Use for: high-level intent and understanding Phase 1 vs Phase 2/3 boundaries.
- [Build Report — 2026-11-23](file:///home/ubuntu/Personal%20Projects/Audio-Lifelog_ProjectFolder/Audio-Lifelog/build-report.md)
  Complete audit of the 10 PRs, QA scores, Critique scores, and escalation details. Use for: PR review checklist and gap analysis.
- [ADR 0001: Transcription Verifier Seams](file:///home/ubuntu/Personal%20Projects/Audio-Lifelog_ProjectFolder/Audio-Lifelog/.docs/adr/0001-transcription-verifier-seams.md)
  Decision record for `verify_audio.py`. Use for: understanding report canonicalization and the ffprobe data source seam.
- [ADR 0002: Single Owner for Calibration Thresholds](file:///home/ubuntu/Personal%20Projects/Audio-Lifelog_ProjectFolder/Audio-Lifelog/.docs/adr/0002-calibration-thresholds.md)
  Decision record for `CalibrationThresholds`. Use for: resolving the 3.0s vs 5.0s stillness window open decision.
- [Android Foreground Service Types Documentation](https://developer.android.com/develop/background-work/services/fgs/service-types)
  Official Android guide on microphone foreground services on Android 14+ (API 34). Use for: understanding security exceptions and manifest requirements.

## Wisdom (Communities)

- [Android Developers Community / IssueTracker](https://issuetracker.google.com/issues)
  High-signal official tracker for OEM background service killing and Doze behavior. Use for: evaluating memory-pressure survival strategies.
