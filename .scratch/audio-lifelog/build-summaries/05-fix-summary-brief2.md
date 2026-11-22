# Fix summary — AUD-001-05, fix brief 2 (Critique B1, 86/100 -> re-review)

Worktree: `/home/ubuntu/Personal Projects/Audio-Lifelog-wt05`
Branch: `ticket/05-audio-capture-storage` (never main/integration). No PR opened.
Base for this fix: `6151c51`. Ticket file and all other tickets untouched.

## B1 resolution — the hidden contract is now explicit and observed

The spec keeps the `.opus` suffix (ticket criterion 4 is literal) and ratifies the extension-lie as
permanent. The contract is now a public seam instead of an unwritten convention:

- `RecordingStore.codecOf(PartMetadata)` returns `RecordingCodec.OPUS_OGG` or
  `RecordingCodec.AAC_LC_MPEG4`, derived from `PartMetadata.configuration()` — never from a
  filename. `RecordingCodec` is a small public value type in the storage module with the two
  codec/container pairs as its single source of truth; `RecorderConfiguration.codecLabel()` now
  delegates to it, so the persisted label cannot drift from the seam.
- `RecordingStore.codecOf(File metadataFile)` is the on-disk form for consumers that only have
  the companion JSON (AUD-001-08 dashboard, AUD-001-09 verifier, playback). Both `codec` and
  `container` are now persisted in `MetadataJson` and read back by this overload.
- Mandated notice, verbatim, in README and in `RecordingStore`'s public class Javadoc:
  "Filename extension follows the v0.0.1 naming contract; codec and container are authoritative
  in metadata. Consumers must not infer codec from extension."
- Observed-contract JVM test:
  `AudioCaptureCoordinatorTest.fallbackRecord_keepsOpusNameButCodecOfReportsAacMpeg4` drives a real
  AAC-LC fallback part through the coordinator, then asserts (a) the on-disk name is exactly
  `LIFELOG_20261122_134506_ses-9_part01.opus`, (b) `codecOf(metadata)` returns
  `AAC_LC_MPEG4` (`aac-lc` / `mpeg-4`), (c) the persisted JSON agrees, and (d) `codecOf(jsonFile)`
  gives the same answer to a consumer holding only the file. A sibling test in
  `RecordingFileStoreTest.codecOf_comesFromMetadataNotFromTheOpusExtension` shows the same `.opus`
  suffix resolving to `OPUS_OGG` or `AAC_LC_MPEG4` purely from metadata.

B1 is RESOLVED: no filename or extension changes, so criterion 4 still passes; downstream now has
an authoritative, typed, documented codec/container seam for both in-memory and on-disk metadata.
The one-way door is closed because the contract is ratified and consumed, not silently assumed.

## Other notes addressed

- Critique N3 / cheap rename: `supportsOggOpus()` -> `hasOpusEncoder()` across the interface,
  production adapter, fake and policy. Javadoc in `EncoderCapability`, `AndroidEncoderCapability`
  and `RecorderConfigurationPolicy` now states that Ogg is inferred from Opus-encoder presence
  (Android has no public Ogg query), is not confirmed, and needs device confirmation before
  AUD-001-07. Stale method name in the prior fix summary updated.
- Output-format mirror constants centralised in `RecorderConfiguration` (the policy had private
  duplicates); the naming-contract notice appears once in full in the README and in
  `RecordingStore`'s class Javadoc, with short cross-references elsewhere.

## Verification actually re-run

```
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
export QEMU_LD_PREFIX="$HOME/.local/share/aapt2-amd64-sysroot"
cd "/home/ubuntu/Personal Projects/Audio-Lifelog-wt05"
./gradlew clean testDebugUnitTest assembleDebug --console=plain
```
Result: **BUILD SUCCESSFUL in 15s**, 41 actionable tasks (40 executed, 1 up-to-date); APK built.
Only javac deprecation notes. Test XML: **12 suites, 68 tests, 0 failures, 0 errors, 0 skipped**
(was 66; +2 new AUD-001-05 tests). Ticket-05 suites: RecorderConfigurationPolicyTest 1,
RecordingFileStoreTest 6, AudioCaptureCoordinatorTest 8, AndroidMediaRecorderAdapterTest 2 = 17.
Tickets 01-04 remain green (51).

Encoded-format probe re-run with `bash scripts/verify-encoded-format.sh` and its stdout diffed
against `.scratch/audio-lifelog/evidence/05-encoded-probe.txt`: **diff exit 0 (byte-identical)**.
Evidence file refreshed from that fresh ffprobe run. Observed: source WAV `pcm_s16le/16000/1`;
encoded file `opus`, `ogg`, 1 channel, `bit_rate=32777`; OpusHead `4f70 7573 4865 6164 ... 803e
0000` (input rate 0x3E80 = 16000). The script's own bounded claim is unchanged: this proves the
format contract is achievable with ffmpeg/libopus on this host, not that Android MediaRecorder
emitted those bytes. Device confirmation remains open for AUD-001-07.

## /code-review disposition

Two fresh-context sub-agents reviewed the uncommitted diff (Standards + Spec).
- Standards: no documented standards exist, so zero hard violations. Judgement calls only:
  naming-contract text repeated (reduced to one canonical full statement plus cross-refs),
  thin `codecOf(PartMetadata)` (intentional public seam; the new file overload adds real logic),
  primitive int pair mapping (deliberate SDK mirror; labels now have one source of truth).
- Spec: two real gaps found and fixed in this same fix — (1) `codecOf` was unusable by a consumer
  holding only the JSON, and no container was persisted; resolved with `codecOf(File)` plus the
  persisted `container` field and a passing test. (2) README overstated what metadata contained;
  corrected. The remaining "more public surface than asked" note is judged an enabler of the
  mandated seam, not scope creep.

## Known gaps (unchanged, out of this ticket's scope)

- No production caller wires `AudioCaptureCoordinator`, `Effect.RecorderCommandEmitted` or
  `onClockTick()`; deferred to AUD-001-07 (Critique N1/N2).
- Device-only: Android MediaRecorder actually emits Ogg/Opus or MPEG-4/AAC-LC with these settings;
  Ogg muxing behind the Opus-encoder proxy (Critique N5, device check for N3).
- `AtomicMoveNotSupportedException` rename fallback still untested (Critique N8).
