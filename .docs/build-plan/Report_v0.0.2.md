# Nightly Build Report — 2026-11-25 (Asia/Singapore)

Good morning. Here is what your bots built last night. They worked through the night window from 11 pm on 24 November to 7 am on 25 November Singapore time; you waived the 7 am cut-off, so they kept going until 2:55 pm.

**Tonight's summary:** All ten features the bots set out to build are finished — five are already a permanent part of the app and five are waiting for your approval — with nothing stuck and a handful of choices only you can make.

---

## 🔴 Your Action Required

> Do these first. Nothing is stuck, but these choices are yours to make and no new work is queued until they are settled.

Five of the ten features are finished but not yet a permanent part of the app. Their approval links are in the Finished section below — please click each one. The choices below are grouped by topic, so you can answer each group in a sentence.

### ⚠️ Needs your decision: when the phone counts as sitting on a desk

**What this is about:** The app decides you are at your desk partly by how long the phone stays still. One note says wait 3 seconds before face-down recording and another says 5; the face-up mode has a similar 3-versus-4-second wording mismatch. The bots picked 3 seconds for face-down and 4 for face-up, and wrote down both versions.

**Why the bots need you:** They found conflicting instructions and are not allowed to pick a winner on your behalf.

**What you need to do:**
1. Pick "3 seconds" or "5 seconds" for face-down recording.
2. Say whether the face-up mode should say 3 seconds or 4 seconds.
3. Then come back and tell the bots: "Use my stillness choices and update the other document to match."

**Is this urgent?** No — the app works with today's choices, but these set how quickly recording starts.

### ⚠️ Needs your decision: when recording should stop or start again

**What this is about:** The travel guard stops recording while you move. One document says it should be on from the start and another says off; the bots went with off. Separately, if you rejoin a network you had allowed, the app currently waits for you to arm it again rather than starting on its own.

**Why the bots need you:** Both are choices about how much the app does for you automatically.

**What you need to do:**
1. Pick "travel guard on by default" or "travel guard off by default".
2. Pick "restart recording when I rejoin an allowed network" or "keep it manual".
3. Then come back and tell the bots: "Here are my travel and network choices — apply them."

**Is this urgent?** No — both work today with the bots' choices.

### ⚠️ Needs your decision: permission questions and internet access

**What this is about:** The bots ask for a permission from the Settings screen when you switch a feature on; another plan puts that question in first-time setup. The app also now needs to ask to use the internet to send recordings, and there is an open question about how much access the ordinary web sending route should request.

**Why the bots need you:** These change what your phone asks you for and when, so the bots left the call to you.

**What you need to do:**
1. Say where you want the permission question: in Settings or during first-time setup.
2. Say whether the ordinary web sending route should ask for broad internet access or a narrower one.
3. Then come back and tell the bots: "Here is where to ask and how much access to request — apply it."

**Is this urgent?** No — the features work as built.

### ⚠️ Needs your decision: what counts as sent, and what gets cleaned up

**What this is about:** The workstation currently checks the fingerprint of the audio only, not the companion details. There is an open choice about where the record of a successful send is kept, and if you pick manual-only cleanup, nothing is deleted automatically and there is no button to start it yourself.

**Why the bots need you:** These decide how strictly the app checks a transfer and how much housekeeping it does for you.

**What you need to do:**
1. Say whether the workstation should also check the companion details.
2. Say where the record of a successful send should be kept.
3. Say whether manual-only cleanup should get its own button.
4. Then come back and tell the bots: "Here are my sending and cleanup choices — apply them."

**Is this urgent?** No — nothing is lost; the app keeps the record either way.

### ⚠️ Needs your decision: wording and the late finish

**What this is about:** Some task notes use different story numbers and describe battery impact in two different ways. You also agreed to let the bots work past 7 am, which they did until 2:55 pm.

**Why the bots need you:** They kept both versions of the wording rather than silently choosing, and they cannot approve their own late finish.

**What you need to do:**
1. Say which story numbering and which battery wording to keep.
2. Confirm you are happy with the 7 am waiver and the 2:55 pm finish.
3. Then come back and tell the bots: "Confirm the wording and the timing waiver."

**Is this urgent?** No — these are record-keeping choices.

---

## ✅ Finished — Ready for You to Try

These ten features are built, checked, and waiting for your sign-off. Five are already a permanent part of the app; the other five need your click. For each one: try it on your phone, then approve it. Two checks were run on each feature — one that exercises the app and one that looks at how cleanly it is put together. Nothing here was tried on a real phone, a real Wi-Fi router or a real network connection, so your hands-on test will be the first one. To arm the app means switching it on so it is ready to record.

---

### ✅ A settings screen with sensible starting choices

**What you can do now that you couldn't before:**
You can open a settings screen and see how the app is set up, with sensible choices already filled in, so you do not have to change anything to get going. You can pick how long the app waits before it stops a recording — 15, 30 or 60 seconds — and your choice takes effect from the next time you arm the app.

**How well did the bots do?**
Quality passed all checks. The bots needed one redo to get this right.

**Things to watch when you test it:**
One thing to check is that a new pause choice applies from the next arming, not to a recording already under way.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/12

---

### ✅ Recording when the phone lies face-up on a lit desk

**What you can do now that you couldn't before:**
You can switch on a mode where the app records when the phone is lying face-up on a well-lit desk. Face-down recording is still the default, so nothing changes for you unless you choose the new mode.

**How well did the bots do?**
Quality passed all checks.

**Things to watch when you test it:**
You might find that holding a very steady phone in your palm looks like a desk to the app — it uses stillness as its stand-in for being on a desk. Face-down recording should carry on working exactly as before.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/13

---

### ✅ Stopping recording while you are travelling

**What you can do now that you couldn't before:**
When you switch this on, the app notices walking, cycling or being in a vehicle using the phone's own motion sensors, and stops recording. You do not need any extra hardware for it to work.

**How well did the bots do?**
Quality passed all checks. The bots needed one redo to get this right.

**Things to watch when you test it:**
Travel spotting is a simple guess based on motion, not a perfect detector — a very smooth ride may not be noticed, and a bumpy desk may look like travel. The bots could only use made-up motion on a computer, so try it while you actually walk or cycle.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/14

---

### ✅ Recording only on trusted Wi-Fi, if you want it

**What you can do now that you couldn't before:**
You can ask the app to record only while connected to Wi-Fi networks you trust, with a one-tap button to add the network you are on. It stays off unless you choose it, and while it is off it asks for no new permission.

**How well did the bots do?**
Quality passed all checks.

**Things to watch when you test it:**
After you edit the list of allowed networks by hand, the network you are on may not count until you reconnect or arm the app again. The bots used a simulated network, not a real Wi-Fi router, so try it on your own network.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/15

---

### ✅ Turning recordings into text on your workstation

**What you can do now that you couldn't before:**
Your workstation can take a recording handed to it, check it, and write out a transcript — a written version of what was said — stamped with the time. That means you can read what was said instead of listening to the audio.

**How well did the bots do?**
Quality passed all checks. The bots needed one redo to get this right.

**Things to watch when you test it:**
If the text-checking model is not available, the workstation still reports the transfer as received but produces no transcript. The bots did not test this with a real phone or a real network connection.

**To approve this:** Already approved and part of the app — https://github.com/weiihengg/audio-lifelog/pull/16

---

### ✅ Safe sending setup with fingerprints and retries

**What you can do now that you couldn't before:**
A failed transfer is never reported as a success. The app checks a fingerprint — a short code made from a file that changes if the file changes — of the audio and its companion details, and only calls a session sent once the workstation confirms it. It retries timeouts and server errors, lets you enter the workstation address by hand or let the app find it, and lets you set a secret word shared with the workstation.

**How well did the bots do?**
Quality passed all checks. The bots needed one redo to get this right.

**Things to watch when you test it:**
Other connection problems, such as not being able to reach the workstation at all, fail straight away rather than being retried. The bots could not send anything over a real network connection here.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/17 and approve it.

---

### ✅ Automatic overnight sending, only while charging on unmetered Wi-Fi

**What you can do now that you couldn't before:**
Overnight, while your phone is charging and on Wi-Fi that does not count against a data cap, the app sends recordings you have not sent yet. It will not send over mobile data and will not run on battery power.

**How well did the bots do?**
Quality passed all checks.

**Things to watch when you test it:**
The bots could not try this on a real phone, so real charging and real Wi-Fi behaviour were not exercised. On some phones the automatic way of finding your workstation may not work, in which case you would need to enter its address yourself.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/18 and approve it.

---

### ✅ A send-now button, sent-status badges and saved context

**What you can do now that you couldn't before:**
You can press a button to send straight away instead of waiting for overnight, and each recording shows whether it is waiting, sent or failed. Opening a recording shows what was saved at the time: the network name, the recording mode, and whether the phone was charging.

**How well did the bots do?**
Quality passed all checks. The bots needed one redo to get this right.

**Things to watch when you test it:**
Older recordings were made before this detail was saved, so their details will say "Not captured" — that is honest, not a fault. If you change the recording mode part way through, the current recording keeps the mode it started with.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/19 and approve it.

---

### ✅ Clearing out old recordings that were already sent

**What you can do now that you couldn't before:**
Recordings that have been sent and are older than the time you choose can be cleared out automatically, while their written history stays in the app. Anything still waiting or failed is never removed.

**How well did the bots do?**
Quality passed all checks.

**Things to watch when you test it:**
If you choose manual only, nothing is deleted for you and there is no separate "clean up now" button — the only removal is the delete button on a single recording in the app.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/20 and approve it.

---

### ✅ One command that checks the whole version

**What you can do now that you couldn't before:**
A single command runs one full pass over all the new behaviour — the ways the app decides to record, the sending chain, the workstation check that produces the transcript, and the badge that shows the result — so you can see in one place that everything works together.

**How well did the bots do?**
Quality passed all checks.

**Things to watch when you test it:**
The final check used a local stand-in for the workstation rather than a real network connection, so actually sending across a network is still untested.

**To approve this:** Go to https://github.com/weiihengg/audio-lifelog/pull/21 and approve it.

---

## 📊 Last Night at a Glance

| | |
|---|---|
| Features attempted | 10 |
| Features finished | 10 |
| Features stuck | 0 |
| Quality checks run | 20 (ten test checks and ten design checks) |
| Times bots had to redo their work | 4 |

---

## 🌙 Tonight's Plan

**What the bots will work on tonight:**
Nothing new is queued for another version. All ten features are built; the bots will wait for your rulings and your approvals.

**What you should do before tonight:**
- Make the five rulings in the red section so the bots know which answers to keep.
- Try the ten features on your phone — nothing here has been checked on a real phone, router or network connection.
- Approve the five features still waiting: the safe sending setup, automatic overnight sending, the send-now button, cleanup, and the one-command final check.
