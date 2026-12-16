# Releases

## Files in this folder

| File | Type | Source |
|---|---|---|
| `audio-lifelog-v0.0.3-debug.apk` | Debug build — unsigned, debuggable | Built locally by the nightly bots |
| `audio-lifelog-v0.0.3-release.apk` | ← **Drop the release APK here** | Download from GitHub → Releases → latest `v*` release |

## How to get the release APK

1. Go to: https://github.com/weiihengg/audio-lifelog/releases/latest
2. Download the `lifelog-release.apk` asset
3. Rename it to `audio-lifelog-v<version>-release.apk` and drop it here

## Why can't the release APK be built locally?

The `aapt2` resource linker bundled with the Android Gradle Plugin is an x86_64 binary.
This machine is ARM64, so the release build fails. The debug build uses a different path
that works on ARM64. GitHub Actions runs on x86_64 and handles the release build.
