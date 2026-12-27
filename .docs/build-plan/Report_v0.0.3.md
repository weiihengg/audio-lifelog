# Nightly Build Report — 2026-11-28 (Asia/Singapore) — Status: MERGED & CLOSED

**Final v0.0.3 Status:** All PRs (#22–#28, #30–#38) are **merged into `main`**. 
- PR #29 (Boot-time auto-arm) was explicitly **closed and declared a non-goal** in `INTENT.md` (Android 14+ prohibits starting a microphone service from `BOOT_COMPLETED`, and auto-arming on boot is undesirable).
- PR #38 (v0.0.3 Acceptance Harness) brought all finished features together and passed integration checks.
- Remaining field-test item: **Real-phone testing** remains pending physical hardware validation.

---

## 🟢 Resolution of Previous Decisions

All pending decisions from the initial draft of this report have been settled:
1. **Boot auto-arm**: Rejected / Non-goal. User arms manually after phone reboot.
2. **Acceptance harness**: Completed & merged via PR #38.
3. **Dual SHA-256 digests**: Phone (`X-Lifelog-Metadata-SHA256`) and workstation validation merged (#30, #31).
4. **Wi-Fi Rejoin Auto-Arm**: Merged (#32).
5. **Manual Cleanup Button**: Merged (#33).
6. **CI Gating & Signed Releases**: Merged (#34, #35).
7. **Release Checker & Install Handoff**: Merged (#36, #37).

---

## ⚠️ Pending Verification
- **Physical Phone Field Testing**: Real sensor fusion, background Doze longevity, cellular/Wi-Fi transitions, audio focus interruption with real calls, and APK in-place update installation require real-device testing.

---

## ✅ Finished — Ready for You to Try

These fifteen features are built, checked, and waiting for your sign-off. Seven are already a permanent part of the app; eight need your click. For each one: try it on your phone, then approve it so it becomes part of the app permanently. Two checks were run on each feature — one that exercises the app and one that looks at how cleanly it is put together. Nothing here was tried on a real phone, a real Wi-Fi router or a real network connection, so your hands-on test will be the first one. To arm the app means switching it on so it is ready to record.

---

### ✅ New starting choices in Settings

**What you can do now that you couldn't before:**
You can choose how long a recording should run before it is split into parts, whether coming back to a trusted Wi-Fi network arms the app, and whether the app checks for updates when it launches. Your choices are saved and picked up the next time you arm the app.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
The Wi-Fi auto-arm choice is greyed out unless the Wi-Fi filter is on, and it switches itself off if you turn the filter off.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/22

---

### ✅ A private history of what the app did

**What you can do now that you couldn't before:**
The app keeps a short history on your phone of the moments that mattered — when it armed, when it paused, and why it did not record — so you can look back and see what happened. The list is kept small on purpose and cannot grow without limit.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
Older entries are dropped after about a week or two thousand events, so a very old moment may no longer be in the list.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/23

---

### ✅ A screen to read and export that history

**What you can do now that you couldn't before:**
You can open a screen in the app that shows what it did and why, and save that history as a plain text file you can read outside the app. The file shows the same events in the same order as the screen.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
Older recordings made before a detail was saved will say "Not captured" for that detail — that is the app being honest about missing information, not a fault.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/24

---

### ✅ Long recordings split into parts

**What you can do now that you couldn't before:**
A recording that runs for hours is saved as separate 30- or 60-minute parts instead of one large file. The parts belong to the same session, so they still read and send as one recording.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
One thing to check is that the split happens at the length you chose and that the parts stay grouped together under one session.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/25

---

### ✅ Pausing when something else uses the microphone

**What you can do now that you couldn't before:**
If another app takes the microphone — for example a voice message or a navigation prompt — the app pauses instead of fighting for it, and picks up again when the microphone is free.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
The bots could only simulate this on a computer, so try it with a real voice message or spoken map instruction.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/26

---

### ✅ Pausing for phone calls

**What you can do now that you couldn't before:**
When a phone call comes in, the app pauses the recording and picks up again or finishes it once the call ends, using the same path as any other microphone interruption.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
Try an answered call and a call you decline — the bots could only simulate calls on a computer.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/27

---

### ✅ Ready to record again when the service restarts

**What you can do now that you couldn't before:**
If Android shuts down and restarts the background service that runs the app, the app remembers that it was armed and gets ready to record again, after checking your permissions first.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
If a permission was switched off in the meantime, the app stays disarmed and records the reason in its history.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/28

---

### ✅ The phone checks both fingerprints before sending

**What you can do now that you couldn't before:**
The phone checks a fingerprint of both the audio and its companion details before it marks a recording as sent. If either does not match what the workstation reports, the recording stays marked as failed instead of being called sent.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
The name of the field carrying the companion fingerprint was picked by the bots because the plan never named it; please confirm it in the red section. Nothing was sent across a real network here.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/30 and approve it.

---

### ✅ The workstation checks both fingerprints

**What you can do now that you couldn't before:**
The workstation now refuses an upload if either the audio or the companion details fail the fingerprint check, and it leaves no half-finished recording behind when it refuses.

**How well did the bots do?**
Quality passed all checks. The bots needed a second attempt to get this right.

**Things to watch when you test it:**
Real sending across a network was not tried here, so the refusal behaviour was only observed on a computer.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/31 and approve it.

---

### ✅ Optional auto-arm when trusted Wi-Fi returns

**What you can do now that you couldn't before:**
If you switch this on, the app arms itself once when you reconnect to a Wi-Fi network you have allowed. It stays off by default, and reconnecting changes nothing while the switch is off.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
This works only while the Wi-Fi filter is on, and the bots used a simulated network rather than a real router — try it on your own Wi-Fi.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/32 and approve it.

---

### ✅ One-tap cleanup of already-sent audio

**What you can do now that you couldn't before:**
A button on the main screen removes audio that has already been sent, while keeping its written history in the app. Recordings that are waiting or failed are never removed.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
In Manual Only mode the button removes every verified sent recording, not just old ones — confirm that rule in the red section.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/33 and approve it.

---

### ✅ Automated checks before publishing

**What you can do now that you couldn't before:**
From now on, a change has to pass both sets of automatic checks before the app can be published, and a failed check stops the release rather than shipping a broken build.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
The bots ran the checks on their own computer; the live publishing service was not exercised, so this needs a real run there.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/34 and approve it.

---

### ✅ Signed builds in a rolling release

**What you can do now that you couldn't before:**
The app can now be built with your own signing seal and published as an ongoing release that always carries the latest version. This needs the four secrets in the red section before it can actually run.

**How well did the bots do?**
Quality passed all checks. The bots needed a second attempt to get this right.

**Things to watch when you test it:**
No live release was published here, and the bots could not check the release service on GitHub.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/35 and approve it.

---

### ✅ In-app update check with fingerprint verification

**What you can do now that you couldn't before:**
The app can quietly check for a newer version, and you can also check by hand. It accepts an update only when the fingerprint of the downloaded file matches the one published with it.

**How well did the bots do?**
Quality passed all checks. The bots needed one attempt to get this right.

**Things to watch when you test it:**
One thing to check is that the app refuses an update whose version number is not higher than the one already installed.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/36 and approve it.

---

### ✅ Handing a verified update to the installer

**What you can do now that you couldn't before:**
Once an update has been checked and verified, the app hands it to the phone's normal installer so you can install it without a cable. The permission to install is asked for only at the moment you install.

**How well did the bots do?**
Quality passed all checks. The bots needed a second attempt to get this right.

**Things to watch when you test it:**
The real installer round trip has not been tried on a phone — the bots could only simulate the phone granting permission. Also confirm the in-app installer method in the red section.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/37 and approve it.

---

## 📊 Build v0.0.3 Outcome Summary

| | |
|---|---|
| Features attempted | 17 |
| Features merged into main | 16 (PRs #22-#28, #30-#38) |
| Features closed as non-goal | 1 (PR #29: Boot-time auto-arm) |
| Integration harness | Passing (PR #38: AUD-003-17) |
| Field hardware testing | Pending user testing on real phone |

---

## 🎯 Next Steps for v0.0.4
- Perform field validation on a physical Android phone.
- **v0.0.4 Primary Objective**: Clean up directory clutter, consolidate root artifacts, and refactor module depth across the repository according to `/improve-codebase-architecture`.
