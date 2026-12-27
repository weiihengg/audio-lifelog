#!/usr/bin/env python3
# AUD-001-09 -- workstation transcription verifier.
#
# Standalone, offline CLI: no API key, no network call from the verifier itself.
# It probes the bytes of an audio file (never its filename extension), runs
# faster-whisper with Silero VAD (vad_filter=True), and reports duration,
# dropped-frame gaps, timestamped segments and average word confidence.
#
# The faster-whisper dependency is imported lazily, so orchestration and
# output-format tests run on a bare Python with only the standard library.
# A model_factory seam lets tests observe the exact constructor and transcribe
# arguments without mocking a private method. The ffprobe seam is at the data
# source (an Adapter returning ffprobe JSON), so malformed evidence is
# testable without a binary. See .docs/adr/0001-transcription-verifier-seams.md.

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Iterable, Optional, Protocol, Sequence

EXIT_OK = 0
EXIT_INPUT = 2
EXIT_MEDIA = 3
EXIT_BACKEND = 4


class AudioProbeError(Exception):
    """ffprobe could not describe the audio file, or described it implausibly."""


class BackendError(Exception):
    """The transcription backend could not be loaded or run."""


# ---------------------------------------------------------------------------
# Domain types. These are the public data shapes of the verifier.
# ---------------------------------------------------------------------------

@dataclass(frozen=True)
class PacketTiming:
    pts: float
    # Positive for gap math to mean anything; see packets_from_ffprobe.
    duration: float


@dataclass(frozen=True)
class DroppedGap:
    start: float
    end: float
    missing_seconds: float


@dataclass(frozen=True)
class Word:
    text: str
    start: float
    end: float
    probability: float


@dataclass(frozen=True)
class Segment:
    start: float
    end: float
    text: str
    words: tuple[Word, ...] = ()


@dataclass(frozen=True)
class MediaInfo:
    path: Path
    codec: str
    container: str
    stream_rate_hz: int
    input_rate_hz: int
    channels: int
    duration_seconds: float


@dataclass(frozen=True)
class AudioProbe:
    media: MediaInfo
    packets: tuple[PacketTiming, ...] = ()


@dataclass(frozen=True)
class Transcription:
    segments: tuple[Segment, ...]
    language: Optional[str]
    backend: str
    model: str
    vad_filter: bool


@dataclass(frozen=True)
class VerificationReport:
    media: MediaInfo
    dropped_frames: tuple[DroppedGap, ...]
    transcription: Transcription
    average_word_confidence: Optional[float] = None


# ---------------------------------------------------------------------------
# Pure logic -- no I/O, no third-party imports.
# ---------------------------------------------------------------------------

def detect_dropped_frames(
    packets: Iterable[PacketTiming], tolerance_seconds: float = 0.005
) -> tuple[DroppedGap, ...]:
    """Find timeline holes between consecutive container packets.

    Opus streams carry ~20 ms packets. A gap larger than the tolerance between
    the end of one packet and the start of the next is a missing frame range,
    reported with the absolute timestamp where the hole starts and ends.

    Invariant: every PacketTiming.duration must be positive. A missing or
    non-positive duration is not a zero-length packet -- it is unusable
    evidence and packets_from_ffprobe (co-located below) excludes it. Feeding
    a 0.0 duration here would manufacture bogus gaps.
    """
    ordered = sorted(packets, key=lambda p: p.pts)
    gaps: list[DroppedGap] = []
    for previous, current in zip(ordered, ordered[1:], strict=False):
        previous_end = previous.pts + previous.duration
        missing = current.pts - previous_end
        if missing > tolerance_seconds:
            gaps.append(DroppedGap(previous_end, current.pts, missing))
    return tuple(gaps)


def packets_from_ffprobe(packet_doc: dict) -> tuple[PacketTiming, ...]:
    """Extract packet timings from ffprobe's -show_packets JSON.

    Co-located with detect_dropped_frames so the positive-duration invariant is
    upheld at the point evidence enters the pipeline. Packets without a
    numeric, positive duration_time are excluded rather than defaulted to 0.0,
    which would fabricate gaps in an otherwise contiguous stream.
    """
    packets: list[PacketTiming] = []
    for entry in packet_doc.get("packets") or []:
        if "pts_time" not in entry or "duration_time" not in entry:
            continue
        try:
            pts = float(entry["pts_time"])
            duration = float(entry["duration_time"])
        except (TypeError, ValueError):
            continue
        if duration <= 0.0:
            continue
        packets.append(PacketTiming(pts, duration))
    return tuple(packets)


def parse_opus_input_rate(extradata: Optional[str]) -> int:
    """Read the 16 kHz input rate from an ffprobe OpusHead hex dump.

    RFC 7845 reports Opus streams at 48 kHz; the original capture rate lives at
    bytes 12-15 of OpusHead, little endian (0x3e80 == 16000).

    This Module depends on ffprobe's two-space hex-dump layout. An absent or
    unrecognisable OpusHead is an unknown layout, not a zero rate: it raises
    AudioProbeError so the report fails loudly rather than looking clean but
    wrong. See .docs/adr/0001-transcription-verifier-seams.md.
    """
    if not extradata:
        raise AudioProbeError("OpusHead extradata missing from ffprobe output")
    raw: list[int] = []
    for line in extradata.splitlines():
        if ":" not in line:
            continue
        # The dump is "offset: hex groups  ascii column"; only the hex groups
        # before the double space are safe to parse (ASCII has hex-looking letters).
        hex_part = line.split(":", 1)[1].split("  ", 1)[0]
        raw.extend(int(token, 16) for token in re.findall(r"[0-9A-Fa-f]{2}", hex_part))
    if len(raw) < 16 or bytes(raw[:8]) != b"OpusHead":
        raise AudioProbeError("unrecognized OpusHead layout in ffprobe extradata")
    # A well-formed OpusHead may legitimately carry rate 0 ("unspecified" in
    # RFC 7845). That is known data, not an unknown layout, so it is returned
    # as-is; only unrecognisable layouts raise above.
    return int.from_bytes(bytes(raw[12:16]), byteorder="little")


def average_word_confidence(segments: Sequence[Segment]) -> Optional[float]:
    """Mean word probability across all words in all segments (None if silent)."""
    probabilities = [
        word.probability for segment in segments for word in segment.words
    ]
    if not probabilities:
        return None
    return sum(probabilities) / len(probabilities)


def reported_input_rate_hz(media: MediaInfo) -> Optional[int]:
    """The capture rate is meaningful for Opus only; its stream rate is 48 kHz."""
    return media.input_rate_hz if media.codec == "opus" else None


def build_report(
    media: MediaInfo,
    drops: Sequence[DroppedGap],
    transcription: Transcription,
) -> VerificationReport:
    return VerificationReport(
        media=media,
        dropped_frames=tuple(drops),
        transcription=transcription,
        average_word_confidence=average_word_confidence(transcription.segments),
    )


# ---------------------------------------------------------------------------
# Report contract: report_as_dict is the ONE canonical serialization of a
# VerificationReport. render_text is an Adapter that formats that dict. Add a
# field once here and both text and JSON carry it; no second field list.
# ---------------------------------------------------------------------------

def report_as_dict(report: VerificationReport) -> dict:
    media = report.media
    return {
        "audio_file": str(media.path),
        "codec": media.codec,
        "container": media.container,
        "sample_rate_hz": media.stream_rate_hz,
        "opus_input_rate_hz": reported_input_rate_hz(media),
        "channels": media.channels,
        "audio_duration_s": media.duration_seconds,
        "dropped_frame_count": len(report.dropped_frames),
        "dropped_frames": [
            {"start": g.start, "end": g.end, "missing_seconds": g.missing_seconds}
            for g in report.dropped_frames
        ],
        "backend": report.transcription.backend,
        "model": report.transcription.model,
        "vad_filter": report.transcription.vad_filter,
        "language": report.transcription.language,
        "segments": [
            {
                "start": s.start,
                "end": s.end,
                "text": s.text,
                "words": [
                    {"text": w.text, "start": w.start, "end": w.end,
                     "probability": w.probability}
                    for w in s.words
                ],
            }
            for s in report.transcription.segments
        ],
        "average_word_confidence": report.average_word_confidence,
    }


def render_text(report: VerificationReport) -> str:
    data = report_as_dict(report)
    input_rate = data["opus_input_rate_hz"]
    rate = f"hz (opus input rate: {input_rate} hz)" if input_rate is not None else "hz"
    lines = [
        f"audio_file: {data['audio_file']}",
        f"codec: {data['codec']}",
        f"container: {data['container']}",
        f"sample_rate: {data['sample_rate_hz']} {rate}",
        f"channels: {data['channels']}",
        f"audio_duration_s: {data['audio_duration_s']:.4f}",
        f"dropped_frames: {data['dropped_frame_count']}",
    ]
    for gap in data["dropped_frames"]:
        lines.append(
            f"  gap {gap['start']:.3f}-{gap['end']:.3f} "
            f"(missing {gap['missing_seconds']:.3f} s)"
        )
    lines += [
        f"backend: {data['backend']}",
        f"model: {data['model']}",
        f"vad_filter: {data['vad_filter']}",
        f"language: {data['language'] or 'unknown'}",
        "segments:",
    ]
    for segment in data["segments"]:
        lines.append(
            f"  [{segment['start']:.3f} -> {segment['end']:.3f}] "
            f"{segment['text'].strip()}"
        )
    confidence = data["average_word_confidence"]
    lines.append(
        "average_word_confidence: n/a"
        if confidence is None
        else f"average_word_confidence: {confidence:.4f}"
    )
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# Container adapter. Codec/container come from ffprobe reading the bytes: an
# AAC-LC fallback kept a .opus name by ticket 05 must still report aac/mp4.
# The seam is at the data source: a FfprobeSource returns ffprobe's JSON, so
# malformed or corrupted evidence is injectable without a real binary.
# ---------------------------------------------------------------------------

def _ffprobe_json(tool: str, arguments: Sequence[str]) -> dict:
    try:
        completed = subprocess.run(
            [tool, "-v", "error", *arguments],
            capture_output=True, text=True, check=False,
        )
    except OSError as exc:
        raise AudioProbeError(f"cannot run {tool}: {exc}") from exc
    if completed.returncode != 0:
        raise AudioProbeError(f"{tool} failed: {completed.stderr.strip()}")
    try:
        return json.loads(completed.stdout)
    except json.JSONDecodeError as exc:
        raise AudioProbeError(f"{tool} returned invalid JSON: {exc}") from exc


class FfprobeSource(Protocol):
    """Data-source seam: the two ffprobe JSON documents for one audio file."""

    def stream_document(self, path: Path) -> dict: ...

    def packet_document(self, path: Path) -> dict: ...


class SubprocessFfprobe:
    """Real Adapter: run the ffprobe binary and return its JSON documents."""

    def __init__(self, tool: Optional[str] = None) -> None:
        self.tool = tool or os.environ.get("FFPROBE", "ffprobe")

    def _run(self, arguments: Sequence[str], path: Path) -> dict:
        return _ffprobe_json(self.tool, [*arguments, str(path)])

    def stream_document(self, path: Path) -> dict:
        return self._run(
            ["-show_streams", "-show_format", "-show_data", "-of", "json"], path
        )

    def packet_document(self, path: Path) -> dict:
        return self._run(
            ["-select_streams", "a:0", "-show_packets",
             "-show_entries", "packet=pts_time,duration_time",
             "-of", "json"],
            path,
        )


def _parse_float_field(value: object, name: str, path: Path) -> float:
    try:
        return float(value)  # type: ignore[arg-type]
    except (TypeError, ValueError) as exc:
        raise AudioProbeError(f"invalid {name} value {value!r} in {path}") from exc


def _parse_int_field(value: object, name: str, path: Path) -> int:
    try:
        return int(float(value))  # type: ignore[arg-type]
    except (TypeError, ValueError) as exc:
        raise AudioProbeError(f"invalid {name} value {value!r} in {path}") from exc


def probe_audio(path: Path, source: Optional[FfprobeSource] = None) -> AudioProbe:
    audio_file = Path(path)
    if not audio_file.is_file():
        raise AudioProbeError(f"audio file not found: {audio_file}")
    ffprobe = source if source is not None else SubprocessFfprobe()
    stream_doc = ffprobe.stream_document(audio_file)
    packet_doc = ffprobe.packet_document(audio_file)
    streams = stream_doc.get("streams", [])
    audio_streams = [s for s in streams if s.get("codec_type") == "audio"]
    if not audio_streams:
        raise AudioProbeError(f"no audio stream in {audio_file}")
    stream = audio_streams[0]
    fmt = stream_doc.get("format", {})
    raw_duration = (
        fmt.get("duration")
        if fmt.get("duration") not in (None, "", "N/A")
        else stream.get("duration")
    )
    duration = _parse_float_field(
        raw_duration if raw_duration is not None else 0.0, "duration", audio_file
    )
    if duration <= 0.0:
        raise AudioProbeError(f"could not read duration of {audio_file}")
    codec = stream.get("codec_name", "unknown")
    raw_rate = stream.get("sample_rate")
    sample_rate = _parse_int_field(
        raw_rate if raw_rate not in (None, "", "N/A") else 0, "sample_rate", audio_file
    )
    channels = _parse_int_field(stream.get("channels", 0) or 0, "channels", audio_file)
    if channels < 1:
        raise AudioProbeError(f"invalid channel count {channels} in {audio_file}")
    input_rate = (
        parse_opus_input_rate(stream.get("extradata"))
        if codec == "opus"
        else sample_rate
    )
    media = MediaInfo(
        path=audio_file,
        codec=codec,
        container=fmt.get("format_name", "unknown"),
        stream_rate_hz=sample_rate,
        input_rate_hz=input_rate,
        channels=channels,
        duration_seconds=duration,
    )
    return AudioProbe(media=media, packets=packets_from_ffprobe(packet_doc))


# ---------------------------------------------------------------------------
# Transcription adapter. faster-whisper is imported only when actually used.
# ---------------------------------------------------------------------------

def default_model_factory(model: str, device: str, compute_type: str):
    try:
        from faster_whisper import WhisperModel
    except ImportError as exc:
        raise BackendError(
            "faster-whisper is not installed; install with: "
            "python3 -m pip install faster-whisper"
        ) from exc
    return WhisperModel(model, device=device, compute_type=compute_type)


class ModelFactory(Protocol):
    """WhisperModel's constructor shape, as consumed by FasterWhisperBackend."""

    def __call__(self, model: str, *, device: str, compute_type: str) -> object:
        ...


class TranscriptionBackend(Protocol):
    """The behavior `run_verification` needs, independent of any library."""

    def transcribe(self, audio_path: Path) -> Transcription:
        ...


class FasterWhisperBackend:
    """Injectable adapter around faster-whisper's WhisperModel.

    model_factory has WhisperModel's constructor signature, so a test can
    substitute the constructor and record both construction and transcribe
    arguments through the public seam.
    """

    def __init__(
        self,
        model: str = "base",
        device: str = "cpu",
        compute_type: str = "int8",
        model_factory: ModelFactory = default_model_factory,
    ) -> None:
        self.model = model
        self.device = device
        self.compute_type = compute_type
        self._model_factory = model_factory
        self._cached_model: object | None = None

    def transcribe(self, audio_path: Path) -> Transcription:
        if self._cached_model is None:
            try:
                self._cached_model = self._model_factory(
                    self.model, device=self.device, compute_type=self.compute_type
                )
            except BackendError:
                raise
            except Exception as exc:
                raise BackendError(f"failed to load model '{self.model}': {exc}") from exc
        model = self._cached_model
        # One binding feeds both the call and the report: they cannot diverge.
        vad_filter = True
        try:
            raw_segments, info = model.transcribe(  # type: ignore[attr-defined]
                str(audio_path),
                vad_filter=vad_filter,
                word_timestamps=True,
            )
            segments = tuple(
                Segment(
                    start=float(s.start),
                    end=float(s.end),
                    text=s.text,
                    words=tuple(
                        Word(
                            text=w.word,
                            start=float(w.start),
                            end=float(w.end),
                            probability=float(w.probability),
                        )
                        for w in (s.words or [])
                    ),
                )
                for s in raw_segments
            )
        except BackendError:
            raise
        except Exception as exc:
            raise BackendError(f"transcription failed: {exc}") from exc
        return Transcription(
            segments=segments,
            language=getattr(info, "language", None),
            backend="faster-whisper",
            model=self.model,
            vad_filter=vad_filter,
        )


# ---------------------------------------------------------------------------
# Orchestration
# ---------------------------------------------------------------------------

def run_verification(
    path: Path,
    backend: TranscriptionBackend,
    probe: Callable[[Path], AudioProbe] = probe_audio,
) -> VerificationReport:
    audio_file = Path(path)
    audio_probe = probe(audio_file)
    transcription = backend.transcribe(audio_file)
    return build_report(
        audio_probe.media,
        detect_dropped_frames(audio_probe.packets),
        transcription,
    )


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description=(
            "Verify a captured audio part with faster-whisper + Silero VAD. "
            "Codec and container are read from the file bytes, never the name."
        )
    )
    parser.add_argument("audio", help="path to a 16 kHz mono Opus (or AAC fallback) part")
    parser.add_argument("--model", default="base",
                        help="faster-whisper model size or local path (default: base)")
    parser.add_argument("--json", action="store_true",
                        help="emit a machine-readable JSON report instead of text")
    return parser


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = build_arg_parser().parse_args(argv)
    audio_file = Path(args.audio)
    if not audio_file.is_file():
        print(f"verify_audio.py: no such audio file: {audio_file}", file=sys.stderr)
        return EXIT_INPUT
    backend = FasterWhisperBackend(model=args.model)
    try:
        report = run_verification(audio_file, backend)
    except AudioProbeError as exc:
        print(f"verify_audio.py: media probe failed: {exc}", file=sys.stderr)
        return EXIT_MEDIA
    except BackendError as exc:
        print(f"verify_audio.py: backend failed: {exc}", file=sys.stderr)
        return EXIT_BACKEND
    if args.json:
        print(json.dumps(report_as_dict(report), ensure_ascii=False, indent=2))
    else:
        print(render_text(report))
    return EXIT_OK


if __name__ == "__main__":
    sys.exit(main())
