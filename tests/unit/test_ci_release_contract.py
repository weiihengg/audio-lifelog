#!/usr/bin/env python3
"""Contract tests for the unified automatic release pipeline.

Observed seams (no internals mocked):
  1. `.github/workflows/release.yml`, `ci.yml` and `test-gate.yml` as parsed YAML.
  2. `release/release-contract.json` and its bundled Android copy.
  3. `release/release_contract.py` version + manifest helpers.
  4. `release/set_version.py` and `release/notes.py` as real, executed code.
  5. `git ls-files` for the no-committed-keystore guarantee.

Run with:  python3 -m unittest discover -s tests -v
"""

from __future__ import annotations

import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

from release import notes, set_version  # noqa: E402
from release import release_contract as rc  # noqa: E402

RELEASE_WORKFLOW = ROOT / ".github" / "workflows" / "release.yml"
CI_WORKFLOW = ROOT / ".github" / "workflows" / "ci.yml"
GATE_WORKFLOW = ROOT / ".github" / "workflows" / "test-gate.yml"
GRADLE_PATH = ROOT / "android" / "app" / "build.gradle"
CONTRACT_JSON_PATH = ROOT / "release" / "release-contract.json"
ANDROID_CONTRACT_PATH = (
    ROOT / "android" / "app" / "src" / "main" / "assets" / "release-contract.json"
)
ADR_PATH = ROOT / ".docs" / "adr" / "0011-unified-auto-release.md"

SECRET_NAMES = {
    "LIFELOG_KEYSTORE_BASE64",
    "LIFELOG_KEYSTORE_PASSWORD",
    "LIFELOG_KEY_ALIAS",
    "LIFELOG_KEY_PASSWORD",
}


def load_yaml(path: Path) -> dict:
    with path.open("r", encoding="utf-8") as handle:
        return yaml.safe_load(handle)


def triggers_of(doc: dict) -> dict:
    return doc.get("on") or doc.get(True) or {}


def all_steps(doc: dict) -> list:
    steps = []
    for job in (doc.get("jobs") or {}).values():
        if isinstance(job, dict) and isinstance(job.get("steps"), list):
            steps.extend(step for step in job["steps"] if isinstance(step, dict))
    return steps


def run_commands(doc: dict) -> list:
    return [str(step.get("run", "")) for step in all_steps(doc)]


class ReleaseTriggerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.raw = RELEASE_WORKFLOW.read_text(encoding="utf-8")
        cls.doc = load_yaml(RELEASE_WORKFLOW)
        cls.jobs = cls.doc.get("jobs") or {}

    def test_releases_on_push_to_main_and_manual_dispatch(self):
        triggers = triggers_of(self.doc)
        push = triggers.get("push") or {}
        branches = push.get("branches") or []
        self.assertIn("main", branches)
        self.assertIn("beta", branches)
        self.assertIn("workflow_dispatch", triggers)

    def test_gate_is_a_required_dependency_of_every_build(self):
        gate = self.jobs.get("gate") or {}
        self.assertEqual(gate.get("uses"), "./.github/workflows/test-gate.yml")

    def test_version_job_derives_semver_from_run_number(self):
        version = self.jobs.get("version") or {}
        needs = version.get("needs")
        if isinstance(needs, str):
            needs = [needs]
        self.assertIn("gate", needs or [])
        step = next(s for s in version["steps"] if s.get("id") == "version")
        run = str(step.get("run", ""))
        for token in ("build_version", "build_version_code", "build_tag", "GITHUB_OUTPUT"):
            self.assertIn(token, run)
        self.assertIn("::error::", run)
        self.assertIn("file=sys.stderr", run)
        outputs = version.get("outputs") or {}
        self.assertIn("version", outputs)
        self.assertIn("version_code", outputs)
        self.assertIn("tag", outputs)

    def test_build_jobs_inject_version_and_need_it(self):
        for name in ("build-android", "build-desktop"):
            job = self.jobs[name]
            needs = job.get("needs")
            if isinstance(needs, str):
                needs = [needs]
            self.assertIn("version", needs or [], "%s does not need version" % name)
        android_commands = "\n".join(
            str(s.get("run", "")) for s in self.jobs["build-android"]["steps"]
        )
        self.assertIn("-PlifelogVersionCode=", android_commands)
        self.assertIn("-PlifelogVersionName=", android_commands)
        desktop_commands = "\n".join(
            str(s.get("run", "")) for s in self.jobs["build-desktop"]["steps"]
        )
        self.assertIn("release/set_version.py", desktop_commands)

    def test_publish_is_one_latest_release_with_generated_body(self):
        publish = self.jobs.get("publish") or {}
        needs = publish.get("needs")
        if isinstance(needs, str):
            needs = [needs]
        for dependency in ("version", "build-android", "build-desktop"):
            self.assertIn(dependency, needs or [])
        self.assertEqual((publish.get("permissions") or {}).get("contents"), "write")
        publishes = [s for s in publish["steps"]
                     if "softprops/action-gh-release@" in str(s.get("uses", ""))]
        self.assertEqual(len(publishes), 1, "expected exactly one publish step")
        with_block = publishes[0].get("with") or {}
        self.assertEqual(with_block.get("tag_name"), "${{ needs.version.outputs.tag }}")
        self.assertEqual(with_block.get("body_path"), "release-notes.md")
        self.assertEqual(
            with_block.get("prerelease"), "${{ needs.version.outputs.prerelease == 'true' }}"
        )
        self.assertEqual(with_block.get("make_latest"), "${{ needs.version.outputs.make_latest }}")
        self.assertTrue(with_block.get("overwrite_files") is True)
        self.assertIn("dist/*", str(with_block.get("files", "")))
        self.assertNotIn("generate_release_notes", self.raw)

    def test_notes_are_generated_from_conventional_commits(self):
        cliff_steps = [s for s in all_steps(self.doc)
                       if str(s.get("uses", "")).startswith("orhun/git-cliff-action")]
        self.assertTrue(cliff_steps, "no git-cliff step found")
        self.assertTrue((ROOT / "cliff.toml").is_file())
        with_block = cliff_steps[0].get("with") or {}
        args = str(with_block.get("args", ""))
        self.assertIn("release-notes.md", args,
                      "git-cliff must write release-notes.md via -o/--output args")
        self.assertNotIn("output", with_block,
                         "git-cliff-action has no 'output' input")

    def test_uploads_do_not_weaken_the_gate(self):
        for step in all_steps(self.doc):
            self.assertIsNot(step.get("continue-on-error"), True)
        uploads = [s for s in all_steps(self.doc)
                   if str(s.get("uses", "")).startswith("actions/upload-artifact@")]
        self.assertGreaterEqual(len(uploads), 2)


class GateWorkflowTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.doc = load_yaml(GATE_WORKFLOW)
        cls.commands = "\n".join(run_commands(cls.doc))

    def test_is_reusable_and_runs_every_gate(self):
        self.assertIn("workflow_call", triggers_of(self.doc))
        self.assertIn("./gradlew clean testDebugUnitTest assembleDebug", self.commands)
        self.assertIn("python3 -m unittest discover -s tests -v", self.commands)
        self.assertIn("cargo test --manifest-path desktop/Cargo.toml -p workstation-core",
                      self.commands)
        self.assertIn("node --test desktop/tests/*.test.mjs", self.commands)

    def test_ci_calls_the_shared_gate_on_every_pull_request(self):
        doc = load_yaml(CI_WORKFLOW)
        self.assertIn("pull_request", triggers_of(doc))
        gate = (doc.get("jobs") or {}).get("gate") or {}
        self.assertEqual(gate.get("uses"), "./.github/workflows/test-gate.yml")
        guard = (doc.get("jobs") or {}).get("enforce-beta-promotion") or {}
        self.assertEqual(guard.get("if"), "github.base_ref == 'main' && github.head_ref != 'beta'")


class SecretHygieneTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.raw = RELEASE_WORKFLOW.read_text(encoding="utf-8")

    def test_secret_references_are_exactly_the_four_named_secrets(self):
        found = set(re.findall(r"\$\{\{\s*secrets\.([A-Za-z0-9_]+)\s*\}\}", self.raw))
        self.assertEqual(found, SECRET_NAMES)
        remainder = re.sub(r"\$\{\{\s*secrets\.[A-Za-z0-9_]+\s*\}\}", "", self.raw)
        self.assertNotIn("secrets.", remainder)

    def test_no_tracked_keystore_and_signing_values_come_from_environment(self):
        gradle = GRADLE_PATH.read_text(encoding="utf-8")
        for literal in ("storePassword '", 'storePassword "',
                        "keyPassword '", 'keyPassword "',
                        "keyAlias '", 'keyAlias "'):
            self.assertNotIn(literal, gradle)
        tracked = subprocess.run(
            ["git", "ls-files"], cwd=str(ROOT), capture_output=True, text=True, check=True
        ).stdout.splitlines()
        self.assertEqual([p for p in tracked if re.search(r"\.(jks|keystore|p12|pfx)$", p, re.I)], [])

    def test_missing_secret_path_fails_loudly(self):
        self.assertIn("Missing required repository Secrets", self.raw)
        self.assertIn("::error::", self.raw)
        self.assertIn("base64 --decode", self.raw)
        self.assertIn("RUNNER_TEMP", self.raw)


class ContractTests(unittest.TestCase):
    def test_language_neutral_json_is_the_single_owner(self):
        contract = json.loads(CONTRACT_JSON_PATH.read_text(encoding="utf-8"))
        android = json.loads(ANDROID_CONTRACT_PATH.read_text(encoding="utf-8"))
        self.assertEqual(contract, android, "bundled Android contract drifted from the root")
        self.assertEqual(contract["versionCodeField"], "versionCode")
        self.assertEqual(contract["apkSha256Field"], "apkSha256")
        self.assertEqual(contract["apkNameField"], "apkName")
        self.assertEqual(contract["manifestFileName"], "version.json")
        self.assertEqual(contract["latestReleasePath"], "releases/latest")
        self.assertEqual(contract["apkAssetName"], "lifelog-release.apk")
        self.assertEqual(rc.version_json_fields(), ("versionCode", "apkSha256", "apkName"))

    def test_version_mapping_is_monotonic_and_validated(self):
        self.assertEqual(rc.build_version(42), "0.0.42")
        self.assertEqual(rc.build_tag(42), "v0.0.42")
        self.assertEqual(rc.build_version(42, channel="beta"), "0.0.42-beta.1")
        self.assertEqual(rc.build_version(12, channel="beta", beta_number=2), "0.0.12-beta.2")
        self.assertEqual(rc.build_tag(12, channel="beta", beta_number=2), "v0.0.12-beta.2")
        self.assertEqual(rc.build_version_code(42), 100042)
        self.assertGreater(rc.build_version_code(2), rc.build_version_code(1))
        for bad in (0, -1, "42", None, True):
            with self.assertRaises(rc.ReleaseContractError):
                rc.build_version(bad)
        for bad in (0, -1, "2", None, True):
            with self.assertRaises(rc.ReleaseContractError):
                rc.build_version(12, channel="beta", beta_number=bad)
        with self.assertRaises(rc.ReleaseContractError):
            rc.build_version(42, channel="nightly")

    def test_derive_beta_release_autoincrements_within_current_beta_line(self):
        tags = ["v0.0.9", "v0.0.10-beta.1", "v0.0.11", "v0.0.12-beta.1"]
        self.assertEqual(rc.derive_beta_release(13, tags), (12, 2))
        self.assertEqual(
            rc.derive_beta_release(14, [*tags, "v0.0.12-beta.2"]),
            (12, 3),
        )
        # After v0.0.12 is promoted to stable, the next beta starts a fresh line at beta.1.
        self.assertEqual(
            rc.derive_beta_release(15, [*tags, "v0.0.12-beta.2", "v0.0.12"]),
            (15, 1),
        )
        # With no tags at all, fall back to (run_number, 1).
        self.assertEqual(rc.derive_beta_release(7, []), (7, 1))
        # Ignores non-matching tags safely.
        self.assertEqual(
            rc.derive_beta_release(13, ["latest-main", "v0.0.11", "v0.0.12-beta.1"]),
            (12, 2),
        )

    def test_manifest_is_generated_from_real_apk_bytes(self):
        payload = b"unified-release deterministic digest fixture"
        digest = hashlib.sha256(payload).hexdigest()
        with tempfile.TemporaryDirectory() as tmp:
            apk = os.path.join(tmp, rc.APK_ASSET_NAME)
            with open(apk, "wb") as handle:
                handle.write(payload)
            manifest = rc.write_manifest(tmp, 100042)
            written = json.loads(Path(tmp, rc.MANIFEST_FILENAME).read_text())
        self.assertEqual(
            written,
            {rc.VERSION_CODE_FIELD: 100042,
             rc.APK_SHA256_FIELD: digest,
             rc.APK_NAME_FIELD: rc.APK_ASSET_NAME},
        )
        self.assertEqual(list(written), list(rc.version_json_fields()))
        self.assertEqual(manifest, written)


class VersionInjectionTests(unittest.TestCase):
    def setUp(self):
        self.set_version = set_version

    def test_cargo_version_replacement_is_scoped_to_package(self):
        text = '[package]\nname = "x"\nversion = "0.0.8"\n\n[dependencies]\nserde = { version = "1" }\n'
        updated = self.set_version.set_cargo_version(text, "0.0.42")
        self.assertIn('version = "0.0.42"', updated)
        self.assertIn('serde = { version = "1" }', updated)

    def test_apply_writes_three_desktop_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "desktop" / "src-tauri").mkdir(parents=True)
            (root / "desktop" / "src-tauri" / "tauri.conf.json").write_text(
                json.dumps({"version": "0.0.8"}), encoding="utf-8"
            )
            (root / "desktop" / "package.json").write_text(
                json.dumps({"version": "0.0.8"}), encoding="utf-8"
            )
            (root / "desktop" / "src-tauri" / "Cargo.toml").write_text(
                '[package]\nname = "x"\nversion = "0.0.8"\n', encoding="utf-8"
            )
            self.set_version.apply("0.0.42", root)
            self.assertEqual(
                json.loads((root / "desktop" / "src-tauri" / "tauri.conf.json").read_text())["version"],
                "0.0.42",
            )
            self.assertEqual(
                json.loads((root / "desktop" / "package.json").read_text())["version"],
                "0.0.42",
            )
            self.assertIn(
                'version = "0.0.42"',
                (root / "desktop" / "src-tauri" / "Cargo.toml").read_text(),
            )

    def test_apply_accepts_beta_prerelease_versions_and_rejects_invalid(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "desktop" / "src-tauri").mkdir(parents=True)
            (root / "desktop" / "src-tauri" / "tauri.conf.json").write_text(
                json.dumps({"version": "0.0.8"}), encoding="utf-8"
            )
            (root / "desktop" / "package.json").write_text(
                json.dumps({"version": "0.0.8"}), encoding="utf-8"
            )
            (root / "desktop" / "src-tauri" / "Cargo.toml").write_text(
                '[package]\nname = "x"\nversion = "0.0.8"\n', encoding="utf-8"
            )
            self.set_version.apply("0.0.42-beta.1", root)
            self.assertEqual(
                json.loads((root / "desktop" / "src-tauri" / "tauri.conf.json").read_text())["version"],
                "0.0.42-beta.1",
            )
            with self.assertRaises(ValueError):
                self.set_version.apply("bad-version", root)


class NotesTests(unittest.TestCase):
    def test_download_table_maps_platforms_and_links(self):
        section = notes.downloads_section(
            ["lifelog-release.apk", "Audio-Lifelog Workstation_0.0.42_aarch64.dmg",
             "App_0.0.42_x64-setup.exe", "version.json"],
            "weiihengg/audio-lifelog",
            "v0.0.42",
        )
        self.assertIn("| Android |", section)
        self.assertIn("| macOS |", section)
        self.assertIn("| Windows |", section)
        self.assertIn("releases/download/v0.0.42/lifelog-release.apk", section)
        self.assertIn(
            "Audio-Lifelog.Workstation_0.0.42_aarch64.dmg", section,
            "GitHub Releases sanitizes spaces in asset filenames to dots",
        )
        self.assertNotIn("version.json", section)

    def test_invalid_inputs_fail_loudly(self):
        with self.assertRaises(ValueError):
            notes.downloads_section(["a.apk"], "", "v0.0.1")
        with self.assertRaises(ValueError):
            notes.downloads_section(["a.apk"], "owner/repo", "bad tag")
        with tempfile.TemporaryDirectory() as tmp:
            rc = notes.main(["notes.py", str(Path(tmp) / "missing"), "owner/repo",
                             "v0.0.1", str(Path(tmp) / "notes.md")])
            self.assertEqual(rc, 1)


class DocumentationTests(unittest.TestCase):
    def test_adr_records_the_unified_release_model(self):
        adr = ADR_PATH.read_text(encoding="utf-8")
        for token in ("0.0.<github.run_number>", "releases/latest", "make_latest",
                      "100000", "One unified GitHub Release"):
            self.assertIn(token, adr, "ADR does not record %s" % token)


if __name__ == "__main__":
    unittest.main()
