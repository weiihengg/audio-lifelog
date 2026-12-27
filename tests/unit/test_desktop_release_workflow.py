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
                ("macos-15-intel", "aarch64-apple-darwin", "dmg"),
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

    def test_gate_and_ci_enforce_compile_and_dry_run_packaging(self):
        gate_path = os.path.join(REPO_ROOT, ".github", "workflows", "test-gate.yml")
        ci_path = os.path.join(REPO_ROOT, ".github", "workflows", "ci.yml")
        with open(gate_path, "r", encoding="utf-8") as handle:
            gate_raw = handle.read()
        with open(ci_path, "r", encoding="utf-8") as handle:
            ci_doc = yaml.safe_load(handle)

        self.assertIn("cargo check --manifest-path desktop/Cargo.toml", gate_raw)
        self.assertIn("npm run build", gate_raw)
        self.assertIn("./gradlew assembleRelease", gate_raw)
        self.assertIn("desktop-package-dry-run", ci_doc["jobs"])

    def test_release_workflow_runs_post_build_artifact_smoke_tests(self):
        self.assertIn("apksigner", self.raw_workflow)
        self.assertIn("hdiutil attach", self.raw_workflow)
        self.assertIn('header == b"MZ"', self.raw_workflow)

    def test_macos_dmg_retry_classifies_transient_errors_only(self):
        ci_path = os.path.join(REPO_ROOT, ".github", "workflows", "ci.yml")
        with open(ci_path, "r", encoding="utf-8") as handle:
            ci_doc = yaml.safe_load(handle)

        for label, step in (
            (
                "ci.yml",
                next(
                    s
                    for s in ci_doc["jobs"]["desktop-package-dry-run"]["steps"]
                    if s.get("name") == "Dry-run desktop bundle"
                ),
            ),
            (
                "release.yml",
                next(
                    s
                    for s in self.workflow["jobs"]["build-desktop"]["steps"]
                    if s.get("name") == "Build unsigned desktop installer"
                ),
            ),
        ):
            self.assertEqual(step.get("shell"), "bash", label)
            run = str(step.get("run", ""))
            self.assertIn("set -o pipefail", run, label)
            self.assertIn("mdutil -a -i off", run, label)
            self.assertIn("Resource busy", run, label)
            self.assertIn("couldn't eject", run, label)
            self.assertIn("Non-retryable macOS desktop build failure", run, label)

    def test_gradle_cache_and_maven_mirror_are_configured(self):
        gate_path = os.path.join(REPO_ROOT, ".github", "workflows", "test-gate.yml")
        with open(gate_path, "r", encoding="utf-8") as handle:
            gate_doc = yaml.safe_load(handle)

        for label, steps in (
            ("test-gate.yml", gate_doc["jobs"]["test"]["steps"]),
            ("release.yml", self.workflow["jobs"]["build-android"]["steps"]),
        ):
            java_step = next(
                s for s in steps if str(s.get("uses", "")).startswith("actions/setup-java@")
            )
            self.assertEqual((java_step.get("with") or {}).get("cache"), "gradle", label)

        settings_path = os.path.join(REPO_ROOT, "android", "settings.gradle")
        with open(settings_path, "r", encoding="utf-8") as handle:
            settings = handle.read()
        mirror = "https://maven-central.storage-download.googleapis.com/maven2/"
        self.assertEqual(settings.count(mirror), 2)
        plugin_section, dep_section = settings.split("dependencyResolutionManagement", 1)
        for block, section in (
            ("pluginManagement", plugin_section),
            ("dependencyResolutionManagement", dep_section),
        ):
            self.assertLess(section.index(mirror), section.index("mavenCentral()"), block)


if __name__ == "__main__":
    unittest.main()
