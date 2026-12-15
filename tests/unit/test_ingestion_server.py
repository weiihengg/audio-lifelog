#!/usr/bin/env python3
"""AUD-002-05 / AUD-003-10 tests for the workstation ingestion receiver.

Public seams under test (real production logic; no private methods mocked):
  1. The HTTP upload contract (token, audio and companion digests, session
     headers, status, body) observed through Starlette's TestClient.
  2. Staging as a filesystem effect: only doubly-verified bytes reach the
     structured <staging>/<session_id>/ directory; a rejection leaves none.
  3. Dispatch through the injectable VerificationRunner, with a separate test
     of the real subprocess adapter through an injected process callable.
  4. mDNS registration through the injectable ServiceRegistrar at startup, and
     through an injected zeroconf module inside the production registrar.
  5. The module-level atomic-write boundary (`ingestion_server._write_atomic`)
     is substituted with a failing callable for the documented partial-stage
     audit; the request still flows through the real app and real filesystem.

Run with:  /usr/bin/python3 -m unittest discover -s tests -v
"""

from __future__ import annotations

import hashlib
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

from fastapi.testclient import TestClient  # noqa: E402

import backend.ingestion_server as ing  # noqa: E402

TOKEN = "local-shared-secret"
AUDIO = b"opaque-opus-bytes-for-the-test"
DIGEST = hashlib.sha256(AUDIO).hexdigest()
METADATA = json.dumps({"session_id": "session-1", "part": "part01.opus"}).encode("utf-8")
METADATA_DIGEST = hashlib.sha256(METADATA).hexdigest()
UPLOAD_PATH = "/api/v1/sessions/upload"


class FakeRunner:
    """Test double for the dispatch seam; writes a transcript artifact."""

    def __init__(self):
        self.calls = []

    def run(self, session_id, audio_path, digest):
        self.calls.append((session_id, Path(audio_path), digest))
        return Path(audio_path).parent / "transcript.json"


class FakeRegistrar:
    """Test double for the startup advertisement seam."""

    def __init__(self):
        self.registered = 0
        self.closed = 0

    def register(self):
        self.registered += 1

    def close(self):
        self.closed += 1


class ReceiverTestCase(unittest.TestCase):
    """Shared fixture: a temp staging tree and an app with fake dispatch/advertisement."""
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.base = Path(self.tmp.name)
        self.config = ing.ReceiverConfig(
            token=TOKEN,
            staging_dir=self.base / "staging",
            transcripts_dir=self.base / "transcripts",
        )
        self.runner = FakeRunner()
        self.registrar = FakeRegistrar()
        self.app = ing.create_app(self.config, runner=self.runner, registrar=self.registrar)

    def upload(self, *, token=TOKEN, digest=DIGEST, session="session-1",
               audio=AUDIO, metadata=METADATA, include_metadata=True,
               metadata_digest=METADATA_DIGEST, include_metadata_digest=True,
               raise_server_exceptions=True):
        headers = {"X-Lifelog-SHA256": digest, "X-Lifelog-Session-ID": session}
        if token is not None:
            headers["X-Lifelog-Token"] = token
        if include_metadata_digest:
            headers["X-Lifelog-Metadata-SHA256"] = metadata_digest
        files = {"audio": ("part01.opus", audio, "audio/ogg")}
        if include_metadata:
            files["metadata"] = ("part01.json", metadata, "application/json")
        with TestClient(self.app, raise_server_exceptions=raise_server_exceptions) as client:
            return client.post(UPLOAD_PATH, headers=headers, files=files)

    def assert_no_staged_session(self):
        """A rejected upload leaves no staged artifact and never dispatches."""
        staging_root = self.base / "staging"
        self.assertEqual(list(staging_root.glob(".incoming-*")), [])
        staging = staging_root / "session-1"
        if staging.exists():
            self.assertEqual(list(staging.rglob("*.opus")), [])
            self.assertEqual(list(staging.rglob("*.m4a")), [])
            self.assertEqual(list(staging.rglob("*.json")), [])
        self.assertEqual(self.runner.calls, [])


class UploadContractTest(ReceiverTestCase):
    def test_wrong_token_is_rejected_with_401_and_stages_nothing(self):
        response = self.upload(token="not-the-token")
        self.assertEqual(response.status_code, 401)
        self.assertEqual(list((self.base / "staging").rglob("part01.opus")), [])

    def test_missing_token_is_rejected_with_401(self):
        self.assertEqual(self.upload(token=None).status_code, 401)

    def test_digest_mismatch_is_rejected_with_400_and_stages_nothing(self):
        response = self.upload(digest="0" * 64)
        self.assertEqual(response.status_code, 400)
        self.assertEqual(list((self.base / "staging").rglob("part01.opus")), [])

    def test_valid_upload_is_staged_and_verified_before_acknowledgement(self):
        response = self.upload()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json(), {
            "status": "verified", "sha256": DIGEST, "metadata_sha256": METADATA_DIGEST,
        })
        staged = self.base / "staging" / "session-1"
        self.assertEqual((staged / "part01.opus").read_bytes(), AUDIO)
        self.assertEqual((staged / "part01.json").read_bytes(), METADATA)

    def test_unsafe_session_id_is_rejected_with_400(self):
        self.assertEqual(self.upload(session="../escape").status_code, 400)
        self.assertFalse((self.base / "staging" / "escape").exists())

    def test_missing_metadata_part_is_rejected_with_400(self):
        self.assertEqual(self.upload(include_metadata=False).status_code, 400)


class DualDigestContractTest(ReceiverTestCase):
    """Both digests are verified over the received bytes before anything is staged."""

    def test_metadata_digest_mismatch_is_rejected_with_400_and_stages_nothing(self):
        response = self.upload(metadata_digest="0" * 64)
        self.assertEqual(response.status_code, 400)
        self.assertIn("metadata", response.json()["detail"].lower())
        self.assert_no_staged_session()
        self.assertFalse((self.base / "staging" / "session-1").exists())

    def test_missing_metadata_digest_is_rejected_with_400_and_stages_nothing(self):
        response = self.upload(include_metadata_digest=False)
        self.assertEqual(response.status_code, 400)
        self.assertIn("X-Lifelog-Metadata-SHA256", response.json()["detail"])
        self.assert_no_staged_session()
        self.assertFalse((self.base / "staging" / "session-1").exists())

    def test_malformed_metadata_digest_is_rejected_with_400_and_stages_nothing(self):
        response = self.upload(metadata_digest="not-a-digest")
        self.assertEqual(response.status_code, 400)
        self.assert_no_staged_session()

    def test_audio_mismatch_is_rejected_even_when_metadata_digest_matches(self):
        response = self.upload(digest="1" * 64)
        self.assertEqual(response.status_code, 400)
        self.assert_no_staged_session()
        self.assertFalse((self.base / "staging" / "session-1").exists())

    def test_valid_upload_echoes_both_verified_digests(self):
        response = self.upload()
        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(body["sha256"], DIGEST)
        self.assertEqual(body["metadata_sha256"], METADATA_DIGEST)
        self.assertEqual(len(self.runner.calls), 1)

    def test_metadata_digest_covers_the_received_bytes_not_a_declared_filename(self):
        response = self.upload(metadata=METADATA + b"\n", metadata_digest=METADATA_DIGEST)
        self.assertEqual(response.status_code, 400)
        self.assert_no_staged_session()

    def test_uppercase_hex_digests_verify_and_echo_as_lowercase(self):
        response = self.upload(digest=DIGEST.upper(), metadata_digest=METADATA_DIGEST.upper())
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["sha256"], DIGEST)
        self.assertEqual(response.json()["metadata_sha256"], METADATA_DIGEST)


class DispatchSeamTest(ReceiverTestCase):
    """The app must hand verified bytes to the injected runner, not merely stage them."""

    def test_valid_upload_dispatches_the_staged_audio_with_its_digest(self):
        response = self.upload()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(self.runner.calls, [
            ("session-1", self.base / "staging" / "session-1" / "part01.opus", DIGEST)
        ])

    def test_rejected_upload_never_dispatches(self):
        self.assertEqual(self.upload(digest="1" * 64).status_code, 400)
        self.assertEqual(self.upload(token="wrong").status_code, 401)
        self.assertEqual(self.runner.calls, [])

    def test_malformed_metadata_leaves_no_staged_audio(self):
        response = self.upload(metadata=b"not json")
        self.assertEqual(response.status_code, 400)
        self.assertEqual(list((self.base / "staging" / "session-1").glob("part01.opus")), [])
        self.assertEqual(self.runner.calls, [])

    def test_dispatch_failure_does_not_fail_a_verified_upload(self):
        class FailingRunner:
            def run(self, session_id, audio_path, digest):
                raise ing.DispatchError("no model available")

        self.app = ing.create_app(self.config, runner=FailingRunner(), registrar=self.registrar)
        self.assertEqual(self.upload().status_code, 200)


class SubprocessRunnerTest(unittest.TestCase):
    """The production dispatch adapter calls verify_audio.py and writes a transcript."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.base = Path(self.tmp.name)
        self.config = ing.ReceiverConfig(
            token=TOKEN,
            staging_dir=self.base / "staging",
            transcripts_dir=self.base / "transcripts",
            model="tiny",
        )
        self.audio = self.base / "part01.opus"
        self.audio.write_bytes(AUDIO)
        self.argv_seen = []

    def process(self, argv, **kwargs):
        self.argv_seen.append((argv, kwargs))
        report = {
            "codec": "opus",
            "segments": [{"start": 0.0, "end": 0.5, "text": "hello lifelog"}],
        }
        return subprocess.CompletedProcess(argv, 0, stdout=json.dumps(report), stderr="")

    def test_runner_invokes_verify_audio_with_json_and_writes_timestamped_transcript(self):
        runner = ing.SubprocessVerificationRunner(self.config, process=self.process)
        result = runner.run("session-2", self.audio, DIGEST)

        argv, kwargs = self.argv_seen[0]
        self.assertEqual(argv, [
            sys.executable, str(ing.VERIFIER_PATH), str(self.audio),
            "--model", "tiny", "--json",
        ])
        self.assertIs(kwargs["check"], False)
        self.assertTrue(result.exists())
        self.assertEqual(result.parent, self.base / "transcripts")
        self.assertRegex(result.name, r"^session-2-\d{8}T\d{6}\.\d{6}Z\.json$")
        document = json.loads(result.read_text(encoding="utf-8"))
        self.assertEqual(document["session_id"], "session-2")
        self.assertEqual(document["sha256"], DIGEST)
        self.assertIn("dispatched_at_utc", document)
        self.assertEqual(document["report"]["segments"][0]["text"], "hello lifelog")

    def test_failed_verifier_raises_dispatch_error_and_writes_no_transcript(self):
        def failing(argv, **kwargs):
            return subprocess.CompletedProcess(argv, 3, stdout="", stderr="bad media")

        runner = ing.SubprocessVerificationRunner(self.config, process=failing)
        with self.assertRaises(ing.DispatchError):
            runner.run("session-3", self.audio, DIGEST)
        self.assertEqual(list((self.base / "transcripts").rglob("*.json")), [])

    def test_app_wires_the_real_runner_when_none_is_injected(self):
        with mock.patch.object(ing.subprocess, "run", side_effect=self.process):
            app = ing.create_app(self.config, registrar=FakeRegistrar())
            with TestClient(app) as client:
                response = client.post(
                    UPLOAD_PATH,
                    headers={
                        "X-Lifelog-Token": TOKEN,
                        "X-Lifelog-SHA256": DIGEST,
                        "X-Lifelog-Metadata-SHA256": METADATA_DIGEST,
                        "X-Lifelog-Session-ID": "session-4",
                    },
                    files={
                        "audio": ("part01.opus", AUDIO, "audio/ogg"),
                        "metadata": ("part01.json", METADATA, "application/json"),
                    },
                )
        self.assertEqual(response.status_code, 200)
        self.assertEqual(len(self.argv_seen), 1)
        transcripts = list((self.base / "transcripts").glob("session-4-*.json"))
        self.assertEqual(len(transcripts), 1)


class AdvertisementSeamTest(ReceiverTestCase):
    """Startup must register the service through the injected registrar."""

    def test_startup_registers_and_shutdown_closes_once(self):
        with TestClient(self.app) as client:
            self.assertEqual(self.registrar.registered, 1)
            self.assertEqual(self.registrar.closed, 0)
            self.assertEqual(client.get("/openapi.json").status_code, 200)
        self.assertEqual(self.registrar.registered, 1)
        self.assertEqual(self.registrar.closed, 1)

    def test_advertisement_disabled_never_registers(self):
        self.config = ing.ReceiverConfig(
            token=TOKEN,
            staging_dir=self.base / "staging",
            transcripts_dir=self.base / "transcripts",
            advertise=False,
        )
        app = ing.create_app(self.config, runner=self.runner, registrar=self.registrar)
        with TestClient(app):
            pass
        self.assertEqual(self.registrar.registered, 0)
        self.assertEqual(self.registrar.closed, 0)

    def test_app_uses_the_production_registrar_by_default(self):
        with mock.patch.object(ing.ZeroconfRegistrar, "register", autospec=True) as registered:
            with mock.patch.object(ing.ZeroconfRegistrar, "close", autospec=True) as closed:
                app = ing.create_app(self.config, runner=self.runner)
                with TestClient(app):
                    pass
        self.assertEqual(registered.call_count, 1)
        self.assertEqual(closed.call_count, 1)


class FakeZeroconfModule:
    """A module-shaped fake for the optional zeroconf dependency."""

    def __init__(self):
        self.services = []
        self.closed = 0

    class ServiceInfo:
        def __init__(self, type_, name, port=None, server=None, properties=None, addresses=None):
            self.type = type_
            self.name = name
            self.addresses = addresses
            self.port = port
            self.server = server
            self.properties = properties

    def Zeroconf(self):
        module = self

        class Instance:
            def register_service(self, info):
                module.services.append(info)

            def close(self):
                module.closed += 1

        return Instance()


class ZeroconfRegistrarTest(unittest.TestCase):
    """The production registrar must really register the agreed service type and port."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.config = ing.ReceiverConfig(
            token=TOKEN,
            staging_dir=Path(self.tmp.name) / "staging",
            transcripts_dir=Path(self.tmp.name) / "transcripts",
            port=9876,
        )

    def test_registers_the_agreed_service_type_and_port(self):
        module = FakeZeroconfModule()
        registrar = ing.ZeroconfRegistrar(self.config, zeroconf_module=module)
        registrar.register()
        self.assertEqual(len(module.services), 1)
        info = module.services[0]
        self.assertEqual(info.type, "_lifelog._tcp.local.")
        self.assertEqual(info.port, 9876)
        self.assertEqual(info.name, "lifelog-ingestion._lifelog._tcp.local.")
        self.assertTrue(info.server.endswith("."))
        self.assertEqual(len(info.addresses[0]), 4)
        self.assertTrue(registrar.is_advertising())
        registrar.close()
        self.assertEqual(module.closed, 1)
        self.assertFalse(registrar.is_advertising())

    def test_missing_zeroconf_is_a_documented_graceful_skip(self):
        def absent():
            raise ImportError("No module named 'zeroconf'")

        registrar = ing.ZeroconfRegistrar(self.config, importer=absent)
        registrar.register()  # no exception: the daemon still serves uploads
        registrar.close()
        self.assertFalse(registrar.is_advertising())


class ConfigurationTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def test_from_env_reads_local_configuration_only(self):
        config = ing.ReceiverConfig.from_env({
            "LIFELOG_TOKEN": TOKEN,
            "LIFELOG_PORT": "9123",
            "LIFELOG_HOST": "127.0.0.1",
            "LIFELOG_STAGING_DIR": str(Path(self.tmp.name) / "in"),
            "LIFELOG_TRANSCRIPTS_DIR": str(Path(self.tmp.name) / "out"),
            "LIFELOG_ADVERTISE": "0",
            "LIFELOG_MODEL": "tiny",
        })
        self.assertEqual(config.token, TOKEN)
        self.assertEqual(config.port, 9123)
        self.assertEqual(config.host, "127.0.0.1")
        self.assertEqual(config.staging_dir, Path(self.tmp.name) / "in")
        self.assertEqual(config.transcripts_dir, Path(self.tmp.name) / "out")
        self.assertFalse(config.advertise)
        self.assertEqual(config.model, "tiny")
        self.assertEqual(config.service_type, "_lifelog._tcp.local.")

    def test_missing_token_fails_closed(self):
        with self.assertRaises(ValueError):
            ing.ReceiverConfig.from_env({"LIFELOG_TOKEN": ""})


class CliTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.environment = {
            "LIFELOG_TOKEN": TOKEN,
            "LIFELOG_STAGING_DIR": str(Path(self.tmp.name) / "in"),
            "LIFELOG_TRANSCRIPTS_DIR": str(Path(self.tmp.name) / "out"),
        }

    def test_main_starts_uvicorn_on_the_configured_local_port(self):
        app = object()
        with mock.patch.dict(os.environ, self.environment, clear=True):
            with mock.patch.object(ing, "create_app", return_value=app) as factory:
                with mock.patch.object(ing.uvicorn, "run") as run:
                    code = ing.main(["--host", "127.0.0.1", "--port", "9123",
                                     "--no-advertise", "--model", "tiny"])
        self.assertEqual(code, 0)
        config = factory.call_args.args[0]
        self.assertEqual(config.host, "127.0.0.1")
        self.assertEqual(config.port, 9123)
        self.assertFalse(config.advertise)
        self.assertEqual(config.model, "tiny")
        run.assert_called_once_with(app, host="127.0.0.1", port=9123)

    def test_main_refuses_to_start_without_a_token(self):
        with mock.patch.dict(os.environ, {}, clear=True):
            with mock.patch.object(ing.uvicorn, "run") as run:
                code = ing.main([])
        self.assertNotEqual(code, 0)
        run.assert_not_called()


class StagingFailurePathTest(ReceiverTestCase):
    """The documented non-atomic staging residual is observable and is never a 200."""

    def test_metadata_write_failure_after_audio_rename_is_not_200_and_leaves_partial_state(self):
        # Simulate the known filesystem-error window: the companion write fails
        # after the audio has already been renamed into the session directory.
        with mock.patch.object(ing, "_write_atomic", side_effect=OSError("disk full")):
            response = self.upload(raise_server_exceptions=False)

        self.assertNotEqual(response.status_code, 200)
        self.assertEqual(response.status_code, 500)
        staged = self.base / "staging" / "session-1"
        self.assertEqual((staged / "part01.opus").read_bytes(), AUDIO)
        self.assertFalse((staged / "part01.json").exists())
        self.assertEqual(list((self.base / "staging").glob(".incoming-*")), [])
        self.assertEqual(self.runner.calls, [])


class WireContractOwnerTest(ReceiverTestCase):
    """Response field names and request header names live in one owner."""

    def test_response_keys_come_from_the_contract_owner(self):
        renamed = ing.Contract(
            status_field="state",
            digest_field="audio_sha",
            metadata_digest_field="companion_sha",
        )
        with mock.patch.object(ing, "CONTRACT", renamed):
            response = self.upload()
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json(), {
            "state": "verified",
            "audio_sha": DIGEST,
            "companion_sha": METADATA_DIGEST,
        })
        self.assertNotIn("metadata_sha256", response.json())

    def test_request_header_names_come_from_the_contract_owner(self):
        renamed = ing.Contract(
            token_header="X-Renamed-Token",
            digest_header="X-Renamed-Audio-Digest",
            metadata_digest_header="X-Renamed-Metadata-Digest",
            session_header="X-Renamed-Session",
        )
        headers = {
            renamed.token_header: TOKEN,
            renamed.digest_header: DIGEST,
            renamed.metadata_digest_header: METADATA_DIGEST,
            renamed.session_header: "session-1",
        }
        files = {
            "audio": ("part01.opus", AUDIO, "audio/ogg"),
            "metadata": ("part01.json", METADATA, "application/json"),
        }
        with mock.patch.object(ing, "CONTRACT", renamed):
            with TestClient(self.app) as client:
                response = client.post(UPLOAD_PATH, headers=headers, files=files)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["sha256"], DIGEST)
        self.assertEqual(response.json()["metadata_sha256"], METADATA_DIGEST)


class DigestHeaderHelperTest(ReceiverTestCase):
    """Both digest checks in the handler pass through the shared helper."""

    def test_both_digests_use_the_helper_comparison_through_the_handler(self):
        real_matches = ing.DigestHeader.matches
        observed = []

        def spy(self, actual):
            # Observe the public helper while the real comparison still runs.
            observed.append((self.value, actual))
            return real_matches(self, actual)

        with mock.patch.object(ing.DigestHeader, "matches", spy):
            response = self.upload()
        self.assertEqual(response.status_code, 200)
        self.assertCountEqual(observed, [
            (METADATA_DIGEST, METADATA_DIGEST),
            (DIGEST, DIGEST),
        ])

    def test_helper_constructs_both_digests_and_normalises_uppercase_hex(self):
        real_init = ing.DigestHeader.__init__
        constructed = []

        def recording_init(self, value, **kwargs):
            # Observe the hex-validating constructor while it still runs for real.
            constructed.append(value)
            real_init(self, value, **kwargs)

        with mock.patch.object(ing.DigestHeader, "__init__", recording_init):
            response = self.upload(
                digest=DIGEST.upper(), metadata_digest=METADATA_DIGEST.upper()
            )
        self.assertEqual(response.status_code, 200)
        self.assertCountEqual(constructed, [DIGEST.upper(), METADATA_DIGEST.upper()])
        # The 200 proves the handler compared against lowercase hexdigests, so
        # the normalisation came from the helper, not from the handler.
        self.assertEqual(response.json()["sha256"], DIGEST)
        self.assertEqual(response.json()["metadata_sha256"], METADATA_DIGEST)


if __name__ == "__main__":
    unittest.main()
