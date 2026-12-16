"""Contract tests for the split Desktop CI & Release workflow."""

import json
import os
import unittest
import yaml

REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
WORKFLOW_PATH = os.path.join(REPO_ROOT, ".github", "workflows", "desktop-release.yml")
TAURI_CONF_PATH = os.path.join(REPO_ROOT, "desktop", "src-tauri", "tauri.conf.json")


class TestDesktopReleaseWorkflow(unittest.TestCase):
    def setUp(self):
        with open(WORKFLOW_PATH, "r", encoding="utf-8") as f:
            self.raw_workflow = f.read()
            self.workflow = yaml.safe_load(self.raw_workflow)
        with open(TAURI_CONF_PATH, "r", encoding="utf-8") as f:
            self.tauri_conf = json.load(f)

    def test_unsigned_first_disables_tauri_updater_artifacts(self):
        self.assertFalse(
            self.tauri_conf["bundle"].get("createUpdaterArtifacts", False),
            "createUpdaterArtifacts must be false for unsigned-first builds",
        )
        self.assertNotIn("TAURI_SIGNING_PRIVATE_KEY", self.raw_workflow)

    def test_triggers_on_push_to_main_and_runs_test_gate(self):
        on_cfg = self.workflow.get("on") or self.workflow.get(True)
        self.assertIn("main", on_cfg["push"]["branches"])
        test_job = self.workflow["jobs"]["test-core"]
        steps_text = "\n".join(s.get("run", "") for s in test_job["steps"])
        self.assertIn("cargo test --manifest-path desktop/Cargo.toml -p workstation-core", steps_text)
        self.assertIn("node --test", steps_text)

    def test_build_desktop_targets_macos_dmg_and_windows_exe_on_main(self):
        build_job = self.workflow["jobs"]["build-desktop"]
        self.assertEqual(build_job["needs"], "test-core")
        self.assertIn("refs/heads/main", build_job["if"])
        self.assertNotIn("refs/tags/v", build_job["if"])

        matrix = build_job["strategy"]["matrix"]["include"]
        targets = {(entry["platform"], entry["target"], entry["bundles"]) for entry in matrix}
        self.assertEqual(
            targets,
            {
                ("macos-latest", "aarch64-apple-darwin", "dmg"),
                ("windows-latest", "x86_64-pc-windows-msvc", "nsis"),
            },
        )

    def test_publish_release_uses_versioned_desktop_tag_not_latest_main(self):
        pub_job = self.workflow["jobs"]["publish-release"]
        self.assertEqual(pub_job["needs"], "build-desktop")
        self.assertNotIn("latest-main", self.raw_workflow)
        self.assertIn("desktop-v", self.raw_workflow)
        self.assertIn("github.run_number", self.raw_workflow)
        uses_list = [s.get("uses", "") for s in pub_job["steps"]]
        self.assertTrue(any(u.startswith("softprops/action-gh-release") for u in uses_list))


if __name__ == "__main__":
    unittest.main()
