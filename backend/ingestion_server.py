#!/usr/bin/env python3
"""AUD-002-05 / AUD-003-10 -- local workstation ingestion receiver.

A standalone FastAPI/Uvicorn daemon that accepts a multipart session upload,
checks a local pre-shared token and the SHA-256 digests of BOTH received parts
(audio and companion JSON), stages only doubly-verified bytes under
``<staging>/<session_id>/``, hands the audio to the existing ``verify_audio.py``,
and advertises itself on the LAN with mDNS.

No cloud account, analytics, telemetry, API key or external service is used.
The token is local pre-shared configuration (``LIFELOG_TOKEN``) and the only
outbound network behaviour is the local service advertisement.

Public seams (see .docs/adr/0002-ingestion-receiver-seams.md):
  * ``create_app(config, runner=..., registrar=...)`` -- the HTTP seam, tested
    with Starlette's TestClient; ``runner`` and ``registrar`` are injectable.
  * ``VerificationRunner.run(session_id, audio_path, digest)`` -- the dispatch
    seam; ``SubprocessVerificationRunner`` is the one real adapter and calls
    ``verify_audio.py --json``.
  * ``ServiceRegistrar.register()/close()`` -- the advertisement seam;
    ``ZeroconfRegistrar`` is the one real adapter and skips cleanly when the
    optional ``zeroconf`` package is absent.
"""

from __future__ import annotations

import argparse
import hashlib
import hmac
import json
import os
import re
import socket
import subprocess
import sys
import tempfile
from contextlib import asynccontextmanager, contextmanager
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, AsyncIterator, Callable, Iterator, Optional, Protocol, cast

import uvicorn
from fastapi import FastAPI, HTTPException, Request
from starlette.datastructures import UploadFile

SERVICE_TYPE = "_lifelog._tcp.local."
UPLOAD_PATH = "/api/v1/sessions/upload"
DEFAULT_PORT = 8765
DEFAULT_STAGING = Path.home() / "Lifelog" / "Ingestion" / "Staging"
DEFAULT_TRANSCRIPTS = Path.home() / "Lifelog" / "Transcripts"
VERIFIER_PATH = Path(__file__).resolve().parent / "verify_audio.py"


@dataclass(frozen=True)
class Contract:
    """Sole owner of the wire names: request headers and response fields.

    A future rename is one edit here. Tests rebind ``CONTRACT`` to prove that
    the handler reads every name from this object, not from a literal branch.
    """

    token_header: str = "X-Lifelog-Token"
    digest_header: str = "X-Lifelog-SHA256"
    metadata_digest_header: str = "X-Lifelog-Metadata-SHA256"
    session_header: str = "X-Lifelog-Session-ID"
    status_field: str = "status"
    digest_field: str = "sha256"
    metadata_digest_field: str = "metadata_sha256"


CONTRACT = Contract()

_SESSION_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
_AUDIO_SUFFIXES = {".opus", ".m4a"}
_CHUNK_SIZE = 1024 * 1024


class DispatchError(Exception):
    """The verifier could not be started or did not produce a usable report."""


class VerificationRunner(Protocol):
    """Public dispatch seam: hand verified audio to the transcription verifier."""

    def run(self, session_id: str, audio_path: Path, digest: str) -> Path:
        """Return the path of the timestamped transcript document."""
        ...


class ServiceRegistrar(Protocol):
    """Public advertisement seam: publish and withdraw the local service."""

    def register(self) -> None: ...

    def close(self) -> None: ...


@dataclass(frozen=True)
class ReceiverConfig:
    """All local configuration. The token is required; nothing is discovered remotely."""

    token: str
    staging_dir: Path = DEFAULT_STAGING
    transcripts_dir: Path = DEFAULT_TRANSCRIPTS
    host: str = "0.0.0.0"
    port: int = DEFAULT_PORT
    service_type: str = SERVICE_TYPE
    advertise: bool = True
    model: str = "base"
    verifier_path: Path = VERIFIER_PATH

    def __post_init__(self) -> None:
        if not self.token:
            raise ValueError("a local pre-shared token is required (LIFELOG_TOKEN)")
        if not 1 <= self.port <= 65535:
            raise ValueError("port must be between 1 and 65535")
        for name in ("staging_dir", "transcripts_dir", "verifier_path"):
            object.__setattr__(self, name, Path(getattr(self, name)))

    @classmethod
    def from_env(cls, env: Optional[dict] = None) -> "ReceiverConfig":
        """Build the daemon's configuration from local environment variables."""
        source = os.environ if env is None else env
        advertise = source.get("LIFELOG_ADVERTISE", "1").strip().lower()
        return cls(
            token=source.get("LIFELOG_TOKEN", ""),
            staging_dir=Path(source.get("LIFELOG_STAGING_DIR", str(DEFAULT_STAGING))),
            transcripts_dir=Path(source.get("LIFELOG_TRANSCRIPTS_DIR", str(DEFAULT_TRANSCRIPTS))),
            host=source.get("LIFELOG_HOST", "0.0.0.0"),
            port=int(source.get("LIFELOG_PORT", str(DEFAULT_PORT))),
            advertise=advertise not in {"0", "false", "no", "off"},
            model=source.get("LIFELOG_MODEL", "base"),
        )


def _valid_session_id(value: str) -> bool:
    return bool(value and _SESSION_ID.fullmatch(value) and value not in {".", ".."})


def _upload_part(form: Any, name: str) -> UploadFile:
    part = form.get(name)
    if not isinstance(part, UploadFile) or not part.filename:
        raise HTTPException(status_code=400, detail=f"missing multipart part: {name}")
    return part


def _safe_filename(filename: str, suffixes: set[str]) -> str:
    name = Path(filename).name
    if not name or name in {".", ".."} or Path(name).suffix.lower() not in suffixes:
        raise HTTPException(status_code=400, detail=f"unsupported file name: {filename}")
    return name


@contextmanager
def _temporary_in(directory: Path, prefix: str) -> Iterator[tuple[int, str]]:
    """One temp-file lifecycle for both byte writes and streamed uploads.

    A successful ``os.replace`` moves the file away; the cleanup then finds no
    leftover. Any failure leaves no partial artifact in the session directory.
    """
    directory.mkdir(parents=True, exist_ok=True)
    descriptor, path = tempfile.mkstemp(prefix=prefix, dir=directory)
    try:
        yield descriptor, path
    finally:
        if os.path.exists(path):
            os.unlink(path)


def _write_atomic(target: Path, payload: bytes) -> None:
    with _temporary_in(target.parent, ".staging-") as (descriptor, temporary):
        with os.fdopen(descriptor, "wb") as output:
            output.write(payload)
        os.replace(temporary, target)


async def _hash_upload(descriptor: int, upload: UploadFile) -> str:
    """Stream one upload into an open temporary file and return its SHA-256."""
    digest = hashlib.sha256()
    with os.fdopen(descriptor, "wb") as output:
        while True:
            chunk = await upload.read(_CHUNK_SIZE)
            if not chunk:
                break
            output.write(chunk)
            digest.update(chunk)
    return digest.hexdigest()


class SubprocessVerificationRunner:
    """The one real dispatch adapter: run ``verify_audio.py --json`` locally.

    ``process`` is the public process boundary (it defaults to
    ``subprocess.run``), so the argv and the transcript write are testable
    without faster-whisper or a real audio file.
    """

    def __init__(
        self,
        config: ReceiverConfig,
        process: Optional[Callable[..., subprocess.CompletedProcess]] = None,
    ) -> None:
        self.config = config
        self.process = subprocess.run if process is None else process

    def run(self, session_id: str, audio_path: Path, digest: str) -> Path:
        argv = [
            sys.executable, str(self.config.verifier_path), str(audio_path),
            "--model", self.config.model, "--json",
        ]
        completed = self.process(argv, capture_output=True, text=True, check=False)
        if completed.returncode != 0:
            raise DispatchError(
                f"verify_audio.py exited {completed.returncode}: {completed.stderr.strip()}"
            )
        try:
            report = json.loads(completed.stdout)
        except (TypeError, json.JSONDecodeError) as exc:
            raise DispatchError(f"verify_audio.py returned invalid JSON: {exc}") from exc
        if not isinstance(report, dict):
            raise DispatchError("verify_audio.py returned a non-object report")

        now = datetime.now(timezone.utc)
        stamp = now.strftime("%Y%m%dT%H%M%S.%fZ")
        target = self.config.transcripts_dir / f"{session_id}-{stamp}.json"
        document = {
            "session_id": session_id,
            "sha256": digest,
            "dispatched_at_utc": now.isoformat(),
            "report": report,
        }
        _write_atomic(target, json.dumps(document, ensure_ascii=False, indent=2).encode("utf-8"))
        return target


def _local_ipv4() -> str:
    """Best-effort LAN address for the advertisement; loopback if unresolvable."""
    try:
        return socket.gethostbyname(socket.gethostname())
    except OSError:
        return "127.0.0.1"


class ZeroconfRegistrar:
    """The one real mDNS adapter; the optional dependency is imported lazily.

    Without ``zeroconf`` installed the daemon still serves uploads: registration
    is skipped with one explicit warning. ``zeroconf_module`` and ``importer``
    are the seams used to prove registration without a live LAN.
    """

    def __init__(
        self,
        config: ReceiverConfig,
        *,
        zeroconf_module: Optional[Any] = None,
        importer: Optional[Callable[[], Any]] = None,
    ) -> None:
        self.config = config
        self.module = zeroconf_module
        self.importer = importer if importer is not None else self._import_zeroconf
        self.instance: Optional[Any] = None

    @staticmethod
    def _import_zeroconf() -> Any:
        import zeroconf  # pyright: ignore[reportMissingImports]  # optional; requirements-ingestion.txt

        return zeroconf

    def is_advertising(self) -> bool:
        return self.instance is not None

    def register(self) -> None:
        if not self.config.advertise:
            return
        module = self.module
        if module is None:
            try:
                module = self.importer()
            except ImportError as exc:
                print(
                    f"ingestion: zeroconf unavailable ({exc}); mDNS advertisement "
                    "skipped. Install requirements-ingestion.txt to enable it.",
                    file=sys.stderr,
                )
                return
        info = module.ServiceInfo(
            self.config.service_type,
            f"lifelog-ingestion.{self.config.service_type}",
            port=self.config.port,
            server=f"{socket.getfqdn()}.",
            properties={"model": self.config.model},
            addresses=[socket.inet_aton(_local_ipv4())],
        )
        instance = module.Zeroconf()
        instance.register_service(info)
        self.instance = instance

    def close(self) -> None:
        if self.instance is not None:
            self.instance.close()
            self.instance = None


def _check_token(request: Request, config: ReceiverConfig) -> None:
    received = request.headers.get(CONTRACT.token_header, "")
    if not received or not hmac.compare_digest(received, config.token):
        raise HTTPException(status_code=401, detail="invalid pre-shared token")


class DigestHeader:
    """One declared digest: validate wire hex, normalise it, compare in constant time.

    Both the audio and the companion header pass through this single helper, so a
    third digest needs no duplicated hex-format check or comparison logic.
    """

    _HEX = re.compile(r"^[0-9a-fA-F]{64}$")

    def __init__(self, value: str, *, missing_detail: str, invalid_detail: str) -> None:
        if not value:
            raise HTTPException(status_code=400, detail=missing_detail)
        if not self._HEX.fullmatch(value):
            raise HTTPException(status_code=400, detail=invalid_detail)
        # hexdigest() emits lowercase; normalise uppercase wire hex once here.
        self.value = value.lower()

    def matches(self, actual_hexdigest: str) -> bool:
        return hmac.compare_digest(actual_hexdigest, self.value)


def _upload_headers(request: Request) -> tuple[str, DigestHeader, DigestHeader]:
    session_id = request.headers.get(CONTRACT.session_header, "")
    if not _valid_session_id(session_id):
        raise HTTPException(status_code=400, detail="invalid session id")
    # A missing audio digest keeps v0.0.2's single "invalid SHA-256 digest" 400;
    # a missing companion digest keeps its own explicit header-name 400.
    audio_digest = DigestHeader(
        request.headers.get(CONTRACT.digest_header, ""),
        missing_detail="invalid SHA-256 digest",
        invalid_detail="invalid SHA-256 digest",
    )
    metadata_digest = DigestHeader(
        request.headers.get(CONTRACT.metadata_digest_header, ""),
        missing_detail=f"missing {CONTRACT.metadata_digest_header} header",
        invalid_detail="invalid metadata SHA-256 digest",
    )
    return session_id, audio_digest, metadata_digest


def _validated_parts(form: Any) -> tuple[UploadFile, UploadFile, str, str]:
    audio = _upload_part(form, "audio")
    metadata = _upload_part(form, "metadata")
    audio_name = _safe_filename(cast(str, audio.filename), _AUDIO_SUFFIXES)
    metadata_name = _safe_filename(cast(str, metadata.filename), {".json"})
    return audio, metadata, audio_name, metadata_name


def _validate_metadata(payload: bytes) -> None:
    try:
        if not isinstance(json.loads(payload), dict):
            raise ValueError("metadata must be a JSON object")
    except (UnicodeDecodeError, json.JSONDecodeError, ValueError) as exc:
        raise HTTPException(status_code=400, detail="invalid session metadata") from exc


def create_app(
    config: ReceiverConfig,
    *,
    runner: Optional[VerificationRunner] = None,
    registrar: Optional[ServiceRegistrar] = None,
) -> FastAPI:
    """Build the HTTP application over the injected dispatch and advertisement seams."""

    dispatch = runner if runner is not None else SubprocessVerificationRunner(config)
    if not config.advertise:
        active_registrar: Optional[ServiceRegistrar] = None
    elif registrar is not None:
        active_registrar = registrar
    else:
        active_registrar = ZeroconfRegistrar(config)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        if active_registrar is not None:
            active_registrar.register()
        try:
            yield
        finally:
            if active_registrar is not None:
                active_registrar.close()

    app = FastAPI(title="Audio Lifelog ingestion receiver", lifespan=lifespan)

    @app.post(UPLOAD_PATH)
    async def upload_session(request: Request) -> dict:
        _check_token(request, config)
        session_id, declared_digest, declared_metadata_digest = _upload_headers(request)
        form = await request.form()
        audio, metadata, audio_name, metadata_name = _validated_parts(form)
        metadata_bytes = await metadata.read()
        _validate_metadata(metadata_bytes)
        actual_metadata_digest = hashlib.sha256(metadata_bytes).hexdigest()
        if not declared_metadata_digest.matches(actual_metadata_digest):
            raise HTTPException(status_code=400, detail="metadata SHA-256 digest mismatch")

        # Stream the audio into a same-filesystem temporary file in the staging
        # root. The session directory is created only after BOTH digests verify,
        # so no rejection can leave a staged session for the sender to read as
        # success. The temporary file is removed by _temporary_in on mismatch.
        with _temporary_in(config.staging_dir, ".incoming-") as (descriptor, temporary):
            actual_digest = await _hash_upload(descriptor, audio)
            if not declared_digest.matches(actual_digest):
                raise HTTPException(status_code=400, detail="SHA-256 digest mismatch")
            session_dir = config.staging_dir / session_id
            session_dir.mkdir(parents=True, exist_ok=True)
            os.replace(temporary, session_dir / audio_name)
        _write_atomic(session_dir / metadata_name, metadata_bytes)

        try:
            transcript = dispatch.run(session_id, session_dir / audio_name, actual_digest)
            print(f"ingestion: transcript ready at {transcript}", file=sys.stderr)
        except Exception as exc:  # a verified upload is not rolled back by a backend failure
            print(f"ingestion: transcription dispatch failed: {exc}", file=sys.stderr)

        return {
            CONTRACT.status_field: "verified",
            CONTRACT.digest_field: actual_digest,
            CONTRACT.metadata_digest_field: actual_metadata_digest,
        }

    return app


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description=(
            "Local Audio Lifelog ingestion receiver: token-checked, SHA-256 verified "
            "session uploads dispatched to the workstation verifier."
        )
    )
    parser.add_argument("--host", help="bind address (default: LIFELOG_HOST or 0.0.0.0)")
    parser.add_argument("--port", type=int, help="local port (default: LIFELOG_PORT or 8765)")
    parser.add_argument("--staging-dir", help="staging root (default: LIFELOG_STAGING_DIR)")
    parser.add_argument("--transcripts-dir", help="transcript root (default: LIFELOG_TRANSCRIPTS_DIR)")
    parser.add_argument("--model", help="faster-whisper model (default: LIFELOG_MODEL or base)")
    parser.add_argument("--no-advertise", action="store_true", help="disable mDNS advertisement")
    return parser


def config_from_args(args: argparse.Namespace) -> ReceiverConfig:
    """Layer explicit local flags over the environment; the token stays in the environment."""
    values = dict(os.environ)
    overrides = {
        "LIFELOG_HOST": args.host,
        "LIFELOG_PORT": None if args.port is None else str(args.port),
        "LIFELOG_STAGING_DIR": args.staging_dir,
        "LIFELOG_TRANSCRIPTS_DIR": args.transcripts_dir,
        "LIFELOG_MODEL": args.model,
    }
    for key, value in overrides.items():
        if value:
            values[key] = value
    if args.no_advertise:
        values["LIFELOG_ADVERTISE"] = "0"
    return ReceiverConfig.from_env(values)


def main(argv: Optional[list[str]] = None) -> int:
    args = build_arg_parser().parse_args(argv)
    try:
        config = config_from_args(args)
    except (ValueError, TypeError) as exc:
        print(f"ingestion: configuration error: {exc}", file=sys.stderr)
        return 2
    app = create_app(config)
    print(f"ingestion: listening on {config.host}:{config.port}", file=sys.stderr)
    uvicorn.run(app, host=config.host, port=config.port)
    return 0


if __name__ == "__main__":
    sys.exit(main())
