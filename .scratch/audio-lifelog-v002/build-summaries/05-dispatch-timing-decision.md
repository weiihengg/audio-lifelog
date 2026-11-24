# Decision note — dispatch timing on the ingestion receiver (ticket 05)

Status: **human action open.** Both sources are quoted verbatim. The ticket's
observable outcome (a transcript produced without a manual command) was kept;
the spec's "asynchronous" wording is not silently reconciled.

## Source A — spec, Implementation Decision 5

> "- Spawns asynchronous verification/transcription via `verify_audio.py` and outputs timestamped transcript documents into `~/Lifelog/Transcripts/`."

## Source B — ticket 05, checkbox 5

> "- Verified audio is automatically handed to the existing transcription verifier and a timestamped transcript is produced without a manual command."

## What is in code today

The injected `VerificationRunner.run` is called after the digest check and
before the 200 response, using a blocking local `subprocess.run` in the real
adapter. The transcript document is therefore present when the upload is
acknowledged, and the fake-runner test can observe that in one HTTP request.
This satisfies the ticket's outcome and the spec's transcript location
(directly in `~/Lifelog/Transcripts/`), but the work is not backgrounded: an
upload waits for transcription.

## Human action requested

Confirm whether "asynchronous" is a hard requirement (needed because real Whisper
can take minutes per session), or whether "spawned automatically" was meant.
If background dispatch is required, the next change should move the same runner
call behind a queue/BackgroundTasks seam and add a transcript-status read model;
the 200 response contract for a verified upload should stay unchanged.
