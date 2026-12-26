#!/usr/bin/env python3
"""AUD-001-09 tests for the workstation transcription verifier.

Public seams under test (no internals mocked):
  1. FasterWhisperBackend's injected model loader -- captures the kwargs that
     actually reach faster-whisper (vad_filter / word_timestamps).
  2. The canonical report serializer and the text renderer that formats it.
  3. Container probing through an injected ffprobe data source (no binary
     needed) and the pure dropped-frame detector / packet extraction.
  4. The CLI as a subprocess against a generated 16 kHz mono Opus fixture,
     optionally with the real faster-whisper backend.

Run with:  python3 -m unittest discover -s tests -v
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import types
import unittest
from pathlib import Path
from typing import cast
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

import backend.verify_audio as va  # noqa: E402

# ---------------------------------------------------------------------------
# Test doubles -- they implement the same public seams as the production ones.
# ---------------------------------------------------------------------------

class FakeWordModel:
    def transcribe(self, path, **kwargs):
        self.path = path
        self.kwargs = kwargs
        words = (
            types.SimpleNamespace(word=" The", start=0.0, end=0.2, probability=0.9),
            types.SimpleNamespace(word="quick", start=0.2, end=0.5, probability=0.7),
        )
        seg = types.SimpleNamespace(
            start=0.0, end=0.5, text=" The quick", words=words
        )
        return iter([seg]), types.SimpleNamespace(language="en", duration=2.5)


class FakeModelWithWordlessSegment:
    def transcribe(self, path, **kwargs):
        self.kwargs = kwargs
        seg = types.SimpleNamespace(
            start=0.5, end=1.0, text="(music)", words=[]
        )
        return iter([seg]), types.SimpleNamespace(language="en", duration=1.0)


class RecordingLoader:
    def __init__(self, model):
        self.model = model
        self.args = None
        self.kwargs = None

    def __call__(self, *args, **kwargs):
        self.args = args
        self.kwargs = kwargs
        return self.model


def sample_segments():
    """Two segments with an unequal word count: mean must weight words, not segments."""
    return (
        va.Segment(0.0, 1.0, "one two", (
            va.Word("one", 0.0, 0.5, 0.8),
            va.Word("two", 0.5, 1.0, 0.4),
        )),
        va.Segment(1.0, 1.5, "three", (
            va.Word("three", 1.0, 1.5, 0.6),
        )),
    )


def sample_media():
    return va.MediaInfo(
        path=Path("sample.opus"), codec="opus", container="ogg",
        stream_rate_hz=48000, input_rate_hz=16000, channels=1,
        duration_seconds=2.9715,
    )


def sample_transcription(segments=None):
    return va.Transcription(
        segments=sample_segments() if segments is None else segments,
        language="en", backend="faster-whisper", model="tiny", vad_filter=True,
    )


def opus_head_hexdump():
    """A minimal, well-formed OpusHead hex dump with a 16 kHz input rate."""
    return (
        "\n00000000: 4f70 7573 4865 6164 0101 3801 803e 0000  OpusHead..8..>..\n"
        "00000010: 0000 00                                  ...\n"
    )


# ---------------------------------------------------------------------------
# Seam 1: the exact call made to faster-whisper.
# ---------------------------------------------------------------------------

class FasterWhisperBackendTest(unittest.TestCase):
    def test_transcribe_enables_vad_and_word_timestamps(self):
        model = FakeWordModel()
        backend = va.FasterWhisperBackend(model="tiny", model_factory=lambda *a, **k: model)
        backend.transcribe(Path("sample.opus"))
        self.assertIs(model.kwargs.get("vad_filter"), True)
        self.assertIs(model.kwargs.get("word_timestamps"), True)
        self.assertEqual(model.path, "sample.opus")

    def test_reported_vad_filter_matches_value_passed_to_call(self):
        # The reported field must be derived from the one value handed to the
        # backend, never a second independent literal.
        model = FakeWordModel()
        backend = va.FasterWhisperBackend(model_factory=lambda *a, **k: model)
        result = backend.transcribe(Path("sample.opus"))
        self.assertIs(result.vad_filter, model.kwargs["vad_filter"])

    def test_model_loader_receives_model_device_and_compute_type(self):
        loader = RecordingLoader(FakeWordModel())
        backend = va.FasterWhisperBackend(
            model="tiny", device="cpu", compute_type="int8", model_factory=loader
        )
        backend.transcribe(Path("sample.opus"))
        self.assertEqual(loader.args, ("tiny",))
        self.assertEqual(loader.kwargs, {"device": "cpu", "compute_type": "int8"})

    def test_backend_maps_model_output_into_domain_types(self):
        backend = va.FasterWhisperBackend(model_factory=lambda *a, **k: FakeWordModel())
        result = backend.transcribe(Path("sample.opus"))
        self.assertEqual(result.language, "en")
        self.assertEqual(result.backend, "faster-whisper")
        self.assertIs(result.vad_filter, True)
        self.assertEqual(len(result.segments), 1)
        seg = result.segments[0]
        self.assertEqual((seg.start, seg.end, seg.text), (0.0, 0.5, " The quick"))
        self.assertEqual([w.text for w in seg.words], [" The", "quick"])
        self.assertEqual([w.probability for w in seg.words], [0.9, 0.7])

    def test_segment_without_words_is_kept(self):
        backend = va.FasterWhisperBackend(
            model_factory=lambda *a, **k: FakeModelWithWordlessSegment()
        )
        result = backend.transcribe(Path("sample.opus"))
        self.assertEqual(len(result.segments), 1)
        self.assertEqual(result.segments[0].words, ())


# ---------------------------------------------------------------------------
# Seam 2: canonical report serialization, orchestration and confidence math.
# ---------------------------------------------------------------------------

class ReportTest(unittest.TestCase):
    def test_average_confidence_weights_words_not_segments(self):
        # (0.8 + 0.4 + 0.6) / 3 = 0.6; averaging segments would give 0.6333.
        self.assertAlmostEqual(va.average_word_confidence(sample_segments()), 0.6)

    def test_average_confidence_is_none_without_words(self):
        seg = va.Segment(0.0, 1.0, "silence", ())
        self.assertIsNone(va.average_word_confidence((seg,)))

    def test_build_report_carries_duration_drops_and_confidence(self):
        drops = (va.DroppedGap(0.5, 0.7, 0.2),)
        report = va.build_report(sample_media(), drops, sample_transcription())
        self.assertAlmostEqual(report.media.duration_seconds, 2.9715)
        self.assertEqual(report.dropped_frames, drops)
        self.assertAlmostEqual(float(report.average_word_confidence), 0.6)
        self.assertTrue(report.transcription.vad_filter)

    def test_run_verification_wires_probe_and_backend(self):
        packets = (
            va.PacketTiming(0.0, 0.02), va.PacketTiming(0.02, 0.02),
            va.PacketTiming(0.16, 0.02),
        )

        def probe(path):
            return va.AudioProbe(sample_media(), packets)

        class FakeBackend:
            def transcribe(self, path):
                return sample_transcription()

        report = va.run_verification(Path("sample.opus"), FakeBackend(), probe)
        self.assertEqual(len(report.dropped_frames), 1)
        self.assertAlmostEqual(report.dropped_frames[0].missing_seconds, 0.12)
        self.assertAlmostEqual(cast(float, report.average_word_confidence), 0.6)

    def test_text_output_contains_all_four_required_sections(self):
        report = va.build_report(
            sample_media(), (va.DroppedGap(0.5, 0.7, 0.2),), sample_transcription()
        )
        text = va.render_text(report)
        for label in ("audio_duration_s", "dropped_frames", "segments",
                      "average_word_confidence", "vad_filter"):
            self.assertIn(label, text)
        self.assertIn("0.000", text)  # timestamped segment
        self.assertIn("0.6000", text)  # the 0.6 confidence

    def test_text_output_marks_missing_confidence_as_na(self):
        seg = va.Segment(0.0, 1.0, "silence", ())
        report = va.build_report(sample_media(), (), sample_transcription((seg,)))
        self.assertIn("average_word_confidence: n/a", va.render_text(report))

    def test_json_report_roundtrips(self):
        report = va.build_report(
            sample_media(), (va.DroppedGap(0.5, 0.7, 0.2),), sample_transcription()
        )
        data = json.loads(json.dumps(va.report_as_dict(report)))
        self.assertAlmostEqual(data["audio_duration_s"], 2.9715)
        self.assertEqual(data["dropped_frame_count"], 1)
        self.assertEqual(data["codec"], "opus")
        self.assertIs(data["vad_filter"], True)
        self.assertAlmostEqual(cast(float, data["average_word_confidence"]), 0.6)

    def test_render_text_formats_the_canonical_dict(self):
        # Text is an adapter over the one canonical serializer: changing the
        # contract once must change both renderers, with no second field list.
        report = va.build_report(sample_media(), (), sample_transcription())
        canonical = va.report_as_dict(report)
        canonical["codec"] = "aac"
        with mock.patch.object(va, "report_as_dict", return_value=canonical):
            text = va.render_text(report)
        self.assertIn("codec: aac", text)


# ---------------------------------------------------------------------------
# Seam 3: container inspection through the ffprobe data source, and
#         dropped-frame detection / packet extraction co-located with it.
# ---------------------------------------------------------------------------

class DroppedFrameTest(unittest.TestCase):
    def test_no_gap_for_contiguous_packets(self):
        packets = (
            va.PacketTiming(0.0, 0.02), va.PacketTiming(0.02, 0.02),
            va.PacketTiming(0.04, 0.02),
        )
        self.assertEqual(va.detect_dropped_frames(packets), ())

    def test_gap_between_packets_is_reported_with_timestamps(self):
        packets = (
            va.PacketTiming(0.0, 0.02), va.PacketTiming(0.02, 0.02),
            va.PacketTiming(0.16, 0.02),
        )
        gaps = va.detect_dropped_frames(packets)
        self.assertEqual(len(gaps), 1)
        self.assertAlmostEqual(gaps[0].start, 0.04)
        self.assertAlmostEqual(gaps[0].end, 0.16)
        self.assertAlmostEqual(gaps[0].missing_seconds, 0.12)

    def test_small_jitter_within_tolerance_is_not_a_drop(self):
        packets = (va.PacketTiming(0.0, 0.02), va.PacketTiming(0.023, 0.02))
        self.assertEqual(va.detect_dropped_frames(packets), ())

    def test_packets_are_considered_in_pts_order(self):
        packets = (
            va.PacketTiming(0.04, 0.02), va.PacketTiming(0.0, 0.02),
            va.PacketTiming(0.02, 0.02),
        )
        self.assertEqual(va.detect_dropped_frames(packets), ())

    def test_opus_head_input_rate_parsed_from_hexdump(self):
        self.assertEqual(va.parse_opus_input_rate(opus_head_hexdump()), 16000)

    def test_unknown_opus_head_layout_raises_instead_of_returning_zero(self):
        with self.assertRaises(va.AudioProbeError):
            va.parse_opus_input_rate("garbage: ff\n")

    def test_unspecified_opus_head_rate_is_data_not_an_unknown_layout(self):
        # RFC 7845 allows a valid OpusHead with rate 0 ("unspecified"). Only an
        # unrecognisable layout raises; a known layout reporting 0 is data.
        hexdump = (
            "\n00000000: 4f70 7573 4865 6164 0101 3801 0000 0000  OpusHead..8....\n"
        )
        self.assertEqual(va.parse_opus_input_rate(hexdump), 0)

    def test_packet_without_positive_duration_is_excluded(self):
        # A defaulted 0.0 duration would manufacture a gap at 0.02; the
        # extraction next to the detector must uphold the positive invariant.
        doc = {"packets": [
            {"pts_time": "0.000000", "duration_time": "0.020000"},
            {"pts_time": "0.100000"},  # no duration_time -> excluded
            {"pts_time": "0.020000", "duration_time": "0.020000"},
        ]}
        packets = va.packets_from_ffprobe(doc)
        self.assertEqual(len(packets), 2)
        self.assertEqual(va.detect_dropped_frames(packets), ())


class ProbeSourceTest(unittest.TestCase):
    """The ffprobe seam sits at the data source, so no binary is needed."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.path = Path(self.tmp.name) / "part.opus"
        # The bytes are opaque: evidence comes only from the injected source.
        self.path.write_bytes(b"not-ffprobe-input")

    @staticmethod
    def _source(stream_doc, packet_doc):
        class Source:
            def stream_document(self, path):
                return stream_doc

            def packet_document(self, path):
                return packet_doc

        return Source()

    @staticmethod
    def _opus_stream(extradata):
        return {
            "streams": [{
                "codec_type": "audio", "codec_name": "opus",
                "sample_rate": "48000", "channels": 1, "extradata": extradata,
            }],
            "format": {"format_name": "ogg", "duration": "2.971500"},
        }

    def test_probe_uses_injected_ffprobe_documents(self):
        packets = {"packets": [
            {"pts_time": "0.000000", "duration_time": "0.020000"},
            {"pts_time": "0.140000", "duration_time": "0.020000"},
        ]}
        probe = va.probe_audio(
            self.path, self._source(self._opus_stream(opus_head_hexdump()), packets)
        )
        self.assertEqual(probe.media.codec, "opus")
        self.assertEqual(probe.media.input_rate_hz, 16000)
        gaps = va.detect_dropped_frames(probe.packets)
        self.assertEqual(len(gaps), 1)
        self.assertAlmostEqual(gaps[0].missing_seconds, 0.12)

    def test_unknown_opus_head_layout_fails_loudly_at_the_probe(self):
        source = self._source(self._opus_stream("garbage: ff"), {"packets": []})
        with self.assertRaises(va.AudioProbeError):
            va.probe_audio(self.path, source)

    def test_missing_opus_head_extradata_fails_loudly_at_the_probe(self):
        source = self._source(self._opus_stream(None), {"packets": []})
        with self.assertRaises(va.AudioProbeError):
            va.probe_audio(self.path, source)

    def test_probe_rejects_non_positive_channel_count(self):
        for bad_channels in (0, -1, None):
            doc = self._opus_stream(opus_head_hexdump())
            doc["streams"][0]["channels"] = bad_channels
            with self.assertRaises(va.AudioProbeError):
                va.probe_audio(self.path, self._source(doc, {"packets": []}))

    def test_probe_handles_na_sample_rate_and_rejects_non_numeric(self):
        na_doc = self._opus_stream(opus_head_hexdump())
        na_doc["streams"][0]["sample_rate"] = "N/A"
        probe = va.probe_audio(self.path, self._source(na_doc, {"packets": []}))
        self.assertEqual(probe.media.stream_rate_hz, 0)
        self.assertEqual(probe.media.input_rate_hz, 16000)

        bad_doc = self._opus_stream(opus_head_hexdump())
        bad_doc["streams"][0]["sample_rate"] = "invalid"
        with self.assertRaises(va.AudioProbeError):
            va.probe_audio(self.path, self._source(bad_doc, {"packets": []}))


@unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"),
                     "ffmpeg/ffprobe not installed")
class ContainerProbeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)

    def test_probe_reads_codec_from_bytes_not_the_filename(self):
        # A real AAC/MPEG-4 stream deliberately named .opus (the ticket-05
        # fallback case). A consumer that trusts the suffix gets this wrong.
        aac_named_opus = self.dir / "fallback.opus"
        subprocess.run(
            ["ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
             "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=16000",
             "-t", "1", "-ac", "1", "-c:a", "aac", "-f", "mp4",
             str(aac_named_opus)],
            check=True,
        )
        probe = va.probe_audio(aac_named_opus)
        self.assertEqual(probe.media.codec, "aac")
        self.assertIn("mp4", probe.media.container)
        self.assertEqual(probe.media.channels, 1)

    def test_probe_generated_opus_reports_input_rate_and_packets(self):
        opus = self.dir / "sample.opus"
        subprocess.run(
            ["ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
             "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=16000",
             "-t", "1", "-ac", "1", "-c:a", "libopus", "-b:a", "32k",
             "-ar", "16000", "-f", "ogg", str(opus)],
            check=True,
        )
        probe = va.probe_audio(opus)
        self.assertEqual(probe.media.codec, "opus")
        self.assertEqual(probe.media.container, "ogg")
        self.assertEqual(probe.media.input_rate_hz, 16000)
        self.assertTrue(probe.packets)
        self.assertEqual(va.detect_dropped_frames(probe.packets), ())


# ---------------------------------------------------------------------------
# Seam 4: the CLI surface and the CLI as a subprocess against a generated
# fixture, with genuine inference when faster-whisper is available. No API key
# is read or required anywhere.
# ---------------------------------------------------------------------------

class CliSurfaceTest(unittest.TestCase):
    def test_json_flag_kept_and_unrequested_tuning_flags_removed(self):
        parser = va.build_arg_parser()
        self.assertTrue(parser.parse_args(["part.opus", "--json"]).json)
        for dropped in ("--device", "--compute-type"):
            with self.assertRaises(SystemExit):
                parser.parse_args(["part.opus", dropped, "value"])


@unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"),
                     "ffmpeg/ffprobe not installed")
class FixtureEndToEndTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        try:
            import faster_whisper  # noqa: F401
        except ImportError:
            raise unittest.SkipTest(
                "faster-whisper not installed; install with: "
                "/usr/bin/python3 -m pip install --user faster-whisper"
            )
        cls.tmp = tempfile.TemporaryDirectory()
        cls.dir = Path(cls.tmp.name)
        cls.fixture = cls.dir / "LIFELOG_fixture_part01.opus"
        fixture_script = ROOT / "scripts" / "fixtures" / "make-verification-fixture.sh"
        subprocess.run(
            ["bash", str(fixture_script), str(cls.fixture)],
            check=True, capture_output=True, text=True,
        )

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def _run_cli(self, extra=()):
        env = dict(os.environ)
        for key in ("OPENAI_API_KEY", "ANTHROPIC_API_KEY", "HF_TOKEN"):
            env.pop(key, None)
        return subprocess.run(
            [sys.executable, str(ROOT / "backend" / "verify_audio.py"), str(self.fixture),
             "--model", "tiny", *extra],
            capture_output=True, text=True, env=env, timeout=900,
        )

    def test_cli_runs_generated_opus_fixture_without_api_key(self):
        proc = self._run_cli()
        self.assertEqual(proc.returncode, 0, proc.stderr[-3000:])
        for label in ("audio_duration_s", "dropped_frames", "segments",
                      "average_word_confidence", "vad_filter: True"):
            self.assertIn(label, proc.stdout)
        self.assertIn("codec: opus", proc.stdout)
        self.assertIn("container: ogg", proc.stdout)

    def test_cli_json_reports_timestamped_segments_and_confidence(self):
        proc = self._run_cli(extra=("--json",))
        self.assertEqual(proc.returncode, 0, proc.stderr[-3000:])
        data = json.loads(proc.stdout)
        self.assertIs(data["vad_filter"], True)
        self.assertEqual(data["codec"], "opus")
        self.assertGreater(data["audio_duration_s"], 2.0)
        self.assertEqual(data["dropped_frame_count"], 0)
        self.assertGreaterEqual(len(data["segments"]), 1)
        first = data["segments"][0]
        self.assertGreaterEqual(first["end"], first["start"])
        self.assertTrue(0.0 <= data["average_word_confidence"] <= 1.0)

    def test_real_faster_whisper_transcribes_the_spoken_fixture(self):
        proc = self._run_cli(extra=("--json",))
        self.assertEqual(proc.returncode, 0, proc.stderr[-3000:])
        data = json.loads(proc.stdout)
        text = " ".join(s["text"] for s in data["segments"]).lower()
        for keyword in ("quick", "brown", "fox", "lazy", "dog"):
            self.assertIn(keyword, text)
        self.assertGreater(len(data["segments"]), 0)


if __name__ == "__main__":
    unittest.main()
