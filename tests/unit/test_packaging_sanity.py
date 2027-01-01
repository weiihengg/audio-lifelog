"""Static packaging sanity tests enforcing #98, #99, #100, and ADR 0012 invariants."""

from __future__ import annotations

import json
import struct
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TAURI_DIR = ROOT / "desktop" / "src-tauri"
TAURI_CONF = TAURI_DIR / "tauri.conf.json"
TAURI_CARGO = TAURI_DIR / "Cargo.toml"
TAURI_SRC = TAURI_DIR / "src"
ICONS_DIR = TAURI_DIR / "icons"
PACKAGE_JSON = ROOT / "desktop" / "package.json"
RELEASE_YML = ROOT / ".github" / "workflows" / "release.yml"
TEST_GATE_YML = ROOT / ".github" / "workflows" / "test-gate.yml"


def _strip_test_modules(source: str) -> str:
    marker = "#[cfg(test)]"
    return source.split(marker, 1)[0] if marker in source else source


class TestDesktopPackagingSanity(unittest.TestCase):
    def test_icons_are_real_and_registered(self) -> None:
        conf = json.loads(TAURI_CONF.read_text(encoding="utf-8"))
        configured = set(conf["bundle"].get("icon", []))
        for name in ("icons/icon.png", "icons/icon.ico", "icons/icon.icns"):
            self.assertIn(name, configured)

        png = (ICONS_DIR / "icon.png").read_bytes()
        self.assertEqual(png[:8], b"\x89PNG\r\n\x1a\n")
        width, height = struct.unpack(">II", png[16:24])
        self.assertGreaterEqual(width, 256)
        self.assertGreaterEqual(height, 256)

        ico = (ICONS_DIR / "icon.ico").read_bytes()
        self.assertEqual(ico[:4], b"\x00\x00\x01\x00")
        ico_count = struct.unpack_from("<H", ico, 4)[0]
        self.assertGreaterEqual(ico_count, 3)

        icns = (ICONS_DIR / "icon.icns").read_bytes()
        self.assertEqual(icns[:4], b"icns")
        icns_len = struct.unpack_from(">I", icns, 4)[0]
        self.assertEqual(icns_len, len(icns))
        self.assertGreater(icns_len, 10_000)

    def test_verify_audio_script_is_bundled_and_no_dev_paths_remain(self) -> None:
        conf = json.loads(TAURI_CONF.read_text(encoding="utf-8"))
        resources = conf["bundle"].get("resources", {})
        self.assertIn("verify_audio.py", resources.values())
        self.assertTrue((ROOT / "backend" / "verify_audio.py").is_file())

        for rs_file in list(TAURI_SRC.glob("*.rs")) + list(
            (ROOT / "desktop" / "crates" / "workstation-core" / "src").glob("*.rs")
        ):
            prod = _strip_test_modules(rs_file.read_text(encoding="utf-8"))
            self.assertNotIn("CARGO_MANIFEST_DIR", prod, rs_file.name)
            self.assertNotIn("../../", prod, rs_file.name)
            self.assertNotIn(".unwrap()", prod, rs_file.name)

    def test_unused_updater_plugin_and_placeholder_pubkey_removed(self) -> None:
        conf = json.loads(TAURI_CONF.read_text(encoding="utf-8"))
        self.assertNotIn("updater", conf.get("plugins", {}))
        self.assertNotIn("tauri-plugin-updater", TAURI_CARGO.read_text(encoding="utf-8"))
        pkg = json.loads(PACKAGE_JSON.read_text(encoding="utf-8"))
        self.assertNotIn("@tauri-apps/plugin-updater", pkg.get("dependencies", {}))

    def test_homebrew_casks_exist_for_stable_and_beta(self) -> None:
        stable = ROOT / "Casks" / "audio-lifelog.rb"
        beta = ROOT / "Casks" / "audio-lifelog@beta.rb"
        self.assertTrue(stable.is_file())
        self.assertTrue(beta.is_file())
        self.assertIn("aarch64.dmg", stable.read_text(encoding="utf-8"))
        self.assertIn("aarch64.dmg", beta.read_text(encoding="utf-8"))

    def test_ci_checks_clippy_and_bundled_verify_audio(self) -> None:
        release_text = RELEASE_YML.read_text(encoding="utf-8")
        self.assertIn("Contents/Resources/verify_audio.py", release_text)
        self.assertIn("lipo -archs", release_text)
        gate_text = TEST_GATE_YML.read_text(encoding="utf-8")
        self.assertIn(
            "cargo clippy --manifest-path desktop/Cargo.toml --all-targets -- -D warnings",
            gate_text,
        )

    def test_proprietary_glyph_sdk_aar_never_committed(self) -> None:
        aar = ROOT / "android" / "app" / "libs" / "GlyphMatrixSDK.aar"
        self.assertFalse(
            aar.exists(),
            "Proprietary GlyphMatrixSDK.aar must stay gitignored and never be committed",
        )
        gitignore = (ROOT / ".gitignore").read_text(encoding="utf-8")
        self.assertIn("*.aar", gitignore)


if __name__ == "__main__":
    unittest.main()
