#!/usr/bin/env python3
"""Stage 3 of the v0.0.2 acceptance run: Java bundle -> real receiver -> transcript receipt.

This module is deliberately NOT named test_*.py so the ordinary
`python -m unittest discover -s tests` suite stays self-contained. The acceptance shell script
invokes it after the JVM offload stage has written the upload bundle.

Public seams used: Starlette's TestClient over the real ingestion ASGI app and the production
SubprocessVerificationRunner (no fake runner). No HTTP socket, LAN responder, Android device or
cloud service is involved.
"""

from __future__ import annotations

import hashlib
import json
import os
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

from fastapi.testclient import TestClient  # noqa: E402

import backend.ingestion_server as ing  # noqa: E402

DEFAULT_ARTIFACTS = ROOT / ".scratch" / "audio-lifelog-v002" / "evidence" / "acceptance"
ARTIFACTS = Path(os.environ.get("LIFELOG_ACCEPTANCE_DIR", str(DEFAULT_ARTIFACTS)))
PHRASE_WORDS = ("quick", "brown", "fox")


class ReceiverChainTest(unittest.TestCase):
    """Verify the exact bytes Java staged, then prove a real transcript was produced."""

    def test_bundle_is_verified_and_transcribed_by_the_production_receiver(self) -> None:
        bundle = ARTIFACTS / "02-upload-bundle"
        request_file = bundle / "request.json"
        self.assertTrue(request_file.is_file(), f"missing JVM offload bundle: {request_file}")
        request = json.loads(request_file.read_text(encoding="utf-8"))
        audio_path = bundle / "part01.opus"
        metadata_path = bundle / "part01.json"
        self.assertTrue(audio_path.is_file() and metadata_path.is_file())

        audio_bytes = audio_path.read_bytes()
        metadata_bytes = metadata_path.read_bytes()
        digest = hashlib.sha256(audio_bytes).hexdigest()
        self.assertEqual(digest, request["audioSha256"],
                         "the receiver must verify the exact bytes the JVM offload hashed")
        self.assertEqual(hashlib.sha256(metadata_bytes).hexdigest(),
                         request["metadataSha256"])

        receiver_root = ARTIFACTS / "03-receiver"
        config = ing.ReceiverConfig(
            token=request["token"],
            staging_dir=receiver_root / "staging",
            transcripts_dir=receiver_root / "transcripts",
            host="127.0.0.1",
            port=int(request["port"]),
            advertise=False,
            model=os.environ.get("LIFELOG_MODEL", "tiny"),
        )
        # No runner is injected: this is the production SubprocessVerificationRunner calling
        # verify_audio.py --json on the staged speech fixture.
        app = ing.create_app(config)
        headers = {
            "X-Lifelog-Token": request["token"],
            "X-Lifelog-SHA256": digest,
            "X-Lifelog-Session-ID": request["sessionId"],
        }
        files = {
            "audio": (request["audioFileName"], audio_bytes, "audio/ogg"),
            "metadata": (request["metadataFileName"], metadata_bytes, "application/json"),
        }
        with TestClient(app) as client:
            response = client.post(ing.UPLOAD_PATH, headers=headers, files=files)
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(response.json(), {"status": "verified", "sha256": digest})

        session_dir = config.staging_dir / request["sessionId"]
        self.assertEqual((session_dir / request["audioFileName"]).read_bytes(), audio_bytes)
        self.assertEqual((session_dir / request["metadataFileName"]).read_bytes(), metadata_bytes)

        # A bad digest and a bad token must be rejected on this same real bundle.
        with TestClient(app) as client:
            bad_digest = client.post(ing.UPLOAD_PATH,
                                     headers={**headers, "X-Lifelog-SHA256": "0" * 64},
                                     files=files)
            bad_token = client.post(ing.UPLOAD_PATH,
                                    headers={**headers, "X-Lifelog-Token": "wrong"},
                                    files=files)
        self.assertEqual(bad_digest.status_code, 400)
        self.assertEqual(bad_token.status_code, 401)
        self.assertEqual((session_dir / request["audioFileName"]).read_bytes(), audio_bytes)

        transcripts = sorted(config.transcripts_dir.glob(
            f"{request['sessionId']}-*.json"))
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

        receipt = {
            "stage": "03-receiver",
            "status": "verified",
            "responseStatus": response.json()["status"],
            "responseBody": response.json(),
            "sessionId": request["sessionId"],
            "partNumber": request["partNumber"],
            "sha256": digest,
            "metadataSha256": request["metadataSha256"],
            "stagedAudio": str(session_dir / request["audioFileName"]),
            "transcript": str(transcripts[0]),
            "transcriptText": text,
            "phraseKeywordsFound": found,
            "model": config.model,
            "transport": "in-process ASGI TestClient; no socket or LAN",
        }
        target = receiver_root / "verified.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
        print(f"acceptance receiver: verified {digest} -> {transcripts[0]}")


if __name__ == "__main__":
    unittest.main(verbosity=2)
