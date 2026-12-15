#!/usr/bin/env python3
"""Stage 2 of the v0.0.3 acceptance run: Java bundle -> dual-digest receiver -> transcript receipt.

Deliberately NOT named test_*.py so the ordinary `python -m unittest discover -s tests` suite
stays self-contained. The shell script invokes it after the JVM joined scenario has written the
upload bundle and the verified APK bytes.

Public seams used: Starlette's TestClient over the real ingestion ASGI app, the production
SubprocessVerificationRunner (no fake runner), and SHA-256 over both the audio and companion
metadata bytes Java staged. No HTTP socket, LAN responder, Android device or installer runs.
"""

from __future__ import annotations

import hashlib
import json
import os
import shutil
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

from fastapi.testclient import TestClient  # noqa: E402

import backend.ingestion_server as ing  # noqa: E402

DEFAULT_ARTIFACTS = ROOT / ".scratch" / "audio-lifelog-v003" / "evidence" / "acceptance"
ARTIFACTS = Path(os.environ.get("LIFELOG_ACCEPTANCE_V003_DIR", str(DEFAULT_ARTIFACTS)))
PHRASE_WORDS = ("quick", "brown", "fox")


class ReceiverChainTest(unittest.TestCase):
    """Verify the exact bytes Java staged through dual-digest checks and transcribe them."""

    def test_bundle_is_verified_and_transcribed_by_the_production_receiver(self) -> None:
        bundle = ARTIFACTS / "02-upload-bundle"
        request_file = bundle / "request.json"
        self.assertTrue(request_file.is_file(), f"missing JVM joined-scenario bundle: {request_file}")
        request = json.loads(request_file.read_text(encoding="utf-8"))
        audio_path = bundle / "part01.opus"
        metadata_path = bundle / "part01.json"
        self.assertTrue(audio_path.is_file() and metadata_path.is_file())

        audio_bytes = audio_path.read_bytes()
        metadata_bytes = metadata_path.read_bytes()
        digest = hashlib.sha256(audio_bytes).hexdigest()
        metadata_digest = hashlib.sha256(metadata_bytes).hexdigest()
        self.assertEqual(digest, request["audioSha256"],
                         "the receiver must verify the exact bytes the JVM offload hashed")
        self.assertEqual(metadata_digest, request["metadataSha256"],
                         "the companion bytes must match the sender's metadata fingerprint")

        receiver_root = ARTIFACTS / "03-receiver"
        for stale in ("staging", "transcripts", "verified.json"):
            target = receiver_root / stale
            if target.is_dir():
                shutil.rmtree(target)
            elif target.is_file():
                target.unlink()

        config = ing.ReceiverConfig(
            token=request["token"],
            staging_dir=receiver_root / "staging",
            transcripts_dir=receiver_root / "transcripts",
            host="127.0.0.1",
            port=int(request["port"]),
            advertise=False,
            model=os.environ.get("LIFELOG_MODEL", "tiny"),
        )
        # Production SubprocessVerificationRunner invoking verify_audio.py --json.
        app = ing.create_app(config)
        headers = {
            ing.CONTRACT.token_header: request["token"],
            ing.CONTRACT.digest_header: digest,
            ing.CONTRACT.metadata_digest_header: metadata_digest,
            ing.CONTRACT.session_header: request["sessionId"],
        }
        files = {
            "audio": (request["audioFileName"], audio_bytes, "audio/ogg"),
            "metadata": (request["metadataFileName"], metadata_bytes, "application/json"),
        }
        with TestClient(app) as client:
            response = client.post(ing.UPLOAD_PATH, headers=headers, files=files)
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(
            response.json(),
            {
                ing.CONTRACT.status_field: "verified",
                ing.CONTRACT.digest_field: digest,
                ing.CONTRACT.metadata_digest_field: metadata_digest,
            },
        )

        session_dir = config.staging_dir / request["sessionId"]
        self.assertEqual((session_dir / request["audioFileName"]).read_bytes(), audio_bytes)
        self.assertEqual((session_dir / request["metadataFileName"]).read_bytes(), metadata_bytes)

        # Bad audio digest, bad metadata digest, and bad token must all be rejected cleanly.
        with TestClient(app) as client:
            bad_digest = client.post(
                ing.UPLOAD_PATH,
                headers={**headers, ing.CONTRACT.digest_header: "0" * 64},
                files=files,
            )
            bad_metadata_digest = client.post(
                ing.UPLOAD_PATH,
                headers={**headers, ing.CONTRACT.metadata_digest_header: "0" * 64},
                files=files,
            )
            bad_token = client.post(
                ing.UPLOAD_PATH,
                headers={**headers, ing.CONTRACT.token_header: "wrong"},
                files=files,
            )
        self.assertEqual(bad_digest.status_code, 400)
        self.assertEqual(bad_metadata_digest.status_code, 400)
        self.assertEqual(bad_token.status_code, 401)
        self.assertEqual((session_dir / request["audioFileName"]).read_bytes(), audio_bytes)
        self.assertEqual((session_dir / request["metadataFileName"]).read_bytes(), metadata_bytes)

        transcripts = sorted(config.transcripts_dir.glob(f"{request['sessionId']}-*.json"))
        self.assertEqual(1, len(transcripts), "one timestamped transcript document expected")
        document = json.loads(transcripts[0].read_text(encoding="utf-8"))
        self.assertEqual(document["session_id"], request["sessionId"])
        self.assertEqual(document["sha256"], digest)
        self.assertIn("dispatched_at_utc", document)
        segments = document["report"].get("segments") or []
        text = " ".join(str(segment.get("text", "")) for segment in segments).strip()
        self.assertTrue(text, "the real verifier must produce non-empty transcript text")
        found = [word for word in PHRASE_WORDS if word in text.lower()]
        self.assertTrue(found, f"expected a phrase keyword from {PHRASE_WORDS}, got: {text!r}")

        # Independent cross-check of the update-release fixture bytes the JVM handed to install.
        update = json.loads((ARTIFACTS / "05-update.json").read_text(encoding="utf-8"))
        apk_bytes = (ARTIFACTS / "05-update" / "update-bytes.bin").read_bytes()
        apk_digest = hashlib.sha256(apk_bytes).hexdigest()
        self.assertEqual(
            apk_digest,
            update["apkSha256"],
            "the installer bytes must be the digest the checker verified",
        )

        receipt = {
            "stage": "03-receiver",
            "status": "verified",
            "responseStatus": response.json()[ing.CONTRACT.status_field],
            "responseBody": response.json(),
            "sessionId": request["sessionId"],
            "partNumber": request["partNumber"],
            "sha256": digest,
            "metadataSha256": metadata_digest,
            "metadataDigestVerifiedOnReceiver": True,
            "metadataBadDigestStatusCode": bad_metadata_digest.status_code,
            "stagedAudio": str(session_dir / request["audioFileName"]),
            "transcript": str(transcripts[0]),
            "transcriptText": text,
            "phraseKeywordsFound": found,
            "model": config.model,
            "apkSha256": apk_digest,
            "apkDigestVerified": True,
            "transport": "in-process ASGI TestClient; no socket or LAN",
        }
        target = receiver_root / "verified.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
        print(f"acceptance receiver: verified {digest} + {metadata_digest} -> {transcripts[0]}")
        print(f"acceptance update fixture bytes: verified {apk_digest} -> install spec emitted by JVM")


if __name__ == "__main__":
    unittest.main(verbosity=2)
