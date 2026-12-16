"""Contract tests for the desktop half of the unified release pipeline."""

import json
import os
import unittest

import yaml

REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RELEASE_WORKFLOW = os.path.join(REPO_ROOT, ".github", "workflows", "release.yml")
TAURI_CONF_PATH = os.path.join(REPO_ROOT, "desktop", "src-tauri", "tauri.conf.json")
UPDATER_JS_PATH = os.path.join(REPO_ROOT, "desktop", "src", "updater.js")


class TestDesktopReleaseWorkflow(unittest.TestCase):
    def setUp(self):
        with open(RELEASE_WORKFLOW, "r", encoding="utf-8") as handle:
            self.raw_workflow = handle.read()
            self.workflow = yaml.safe_load(self.raw_workflow)
        with open(TAURI_CONF_PATH, "r", encoding="utf-8") as handle:
            self.tauri_conf = json.load(handle)
        with open(UPDATER_JS_PATH, "r", encoding="utf-8") as handle:
            self.updater_js = handle.read()

    def test_unsigned_first_disables_updater_artifacts(self):
        self.assertFalse(self.tauri_conf["bundle"].get("createUpdaterArtifacts", False))
        self.assertNotIn("TAURI_SIGNING_PRIVATE_KEY", self.raw_workflow)

    def test_desktop_build_matrix_keeps_macos_dmg_and_windows_exe(self):
        build_job = self.workflow["jobs"]["build-desktop"]
        matrix = build_job["strategy"]["matrix"]["include"]
        targets = {(entry["platform"], entry["target"], entry["bundles"]) for entry in matrix}
        self.assertEqual(
            targets,
            {
                ("macos-latest", "aarch64-apple-darwin", "dmg"),
                ("windows-latest", "x86_64-pc-windows-msvc", "nsis"),
            },
        )

    def test_desktop_build_injects_the_release_version(self):
        steps_text = "\n".join(
            str(step.get("run", "")) for step in self.workflow["jobs"]["build-desktop"]["steps"]
        )
        self.assertIn("release/set_version.py", steps_text)
        self.assertIn("--target ${{ matrix.target }}", steps_text)

    def test_workflow_uses_unified_tags_not_legacy_rolling_tags(self):
        self.assertNotIn("latest-main", self.raw_workflow)
        self.assertNotIn("desktop-v", self.raw_workflow)

    def test_updater_filters_unified_v_tags(self):
        self.assertIn("/^v\\d/", self.updater_js)
        self.assertNotIn('startsWith("desktop-v")', self.updater_js)

    def test_windows_icon_exists_and_is_configured(self):
        icons = self.tauri_conf["bundle"].get("icon", [])
        self.assertIn("icons/icon.ico", icons)
        self.assertTrue(
            os.path.isfile(os.path.join(REPO_ROOT, "desktop", "src-tauri", "icons", "icon.ico"))
        )


if __name__ == "__main__":
    unittest.main()
