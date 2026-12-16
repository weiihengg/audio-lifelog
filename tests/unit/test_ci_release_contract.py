#!/usr/bin/env python3
"""v0.0.3 ticket 14 fix loop: committed, runtime-checkable CI release contract.

Public seams observed (no internals mocked):
  1. The workflow YAML at ``LIFELOG_WORKFLOW_YAML`` (default: the checked-in
     ``.github/workflows/ci-release.yml``). The env override is a test-only
     seam used to prove the suite goes RED on a deliberately broken copy.
  2. ``app/build.gradle`` as an on-disk text file (the versionCode baseline and
     signing-config declarations the workflow depends on).
  3. ``release_contract`` -- the single owner of version.json field names, the
     release tag and the asset name, imported exactly as the workflow imports it.
  4. The workflow's *embedded* manifest heredoc, executed against a generated
     APK fixture in a temp directory to verify the real digest + schema step.
  5. ``git ls-files`` for the no-committed-keystore guarantee.

No PyYAML is imported: a small indentation parser handles the workflow subset,
so the suite runs on a clean runner with only the standard library.

Run with:  python3 -m unittest discover -s tests -v
"""

from __future__ import annotations

import hashlib
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))

WORKFLOW_PATH = Path(
    os.environ.get(
        "LIFELOG_WORKFLOW_YAML",
        str(ROOT / ".github" / "workflows" / "ci-release.yml"),
    )
)
GRADLE_PATH = ROOT / "android" / "app" / "build.gradle"
ADR_PATH = ROOT / "docs" / "adr" / "0007-ci-release-contract.md"
CONTRACT_JSON_PATH = ROOT / "release" / "release-contract.json"

SECRET_NAMES = {
    "LIFELOG_KEYSTORE_BASE64",
    "LIFELOG_KEYSTORE_PASSWORD",
    "LIFELOG_KEY_ALIAS",
    "LIFELOG_KEY_PASSWORD",
}


# ---------------------------------------------------------------------------
# Standard-library parser for the YAML subset used by ci-release.yml.
# ---------------------------------------------------------------------------

def parse_workflow(text: str) -> dict:
    """Parse mappings, sequences, null values and literal block scalars.

    Full YAML is deliberately out of scope; the workflow uses only these four
    constructs. Keeping the parser here avoids a PyYAML dependency on a clean
    CI runner while still observing the workflow as a parsed structure rather
    than as a regex over lines.
    """
    raw = text.splitlines()
    tokens = []
    for idx, line in enumerate(raw):
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        indent = len(line) - len(line.lstrip(" "))
        tokens.append((idx, indent, stripped))
    pos = 0

    def scalar(value: str):
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in ("'", '"'):
            return value[1:-1]
        if value in ("true", "True"):
            return True
        if value in ("false", "False"):
            return False
        if value in ("null", "~", ""):
            return None
        return value

    def block(start_idx: int, parent_indent: int, indicator: str) -> str:
        nonlocal pos
        probe = start_idx + 1
        while probe < len(raw) and not raw[probe].strip():
            probe += 1
        if probe >= len(raw):
            return ""
        content_indent = len(raw[probe]) - len(raw[probe].lstrip(" "))
        if content_indent <= parent_indent:
            return ""
        collected = []
        cursor = probe
        while cursor < len(raw):
            line = raw[cursor]
            if not line.strip():
                collected.append("")
                cursor += 1
                continue
            indent = len(line) - len(line.lstrip(" "))
            if indent < content_indent:
                break
            collected.append(line[content_indent:])
            cursor += 1
        if collected and not indicator.endswith("+"):
            while collected and collected[-1] == "":
                collected.pop()
        while pos < len(tokens) and tokens[pos][0] < cursor:
            pos += 1
        return "\n".join(collected) + ("\n" if collected else "")

    def node(indent: int):
        if pos >= len(tokens) or tokens[pos][1] < indent:
            return None
        if tokens[pos][2].startswith("- "):
            return sequence(indent)
        return mapping(indent)

    def value_of(value: str, idx: int, indent: int):
        nonlocal pos
        stripped = value.strip()
        if stripped in ("|", "|-", "|+", ">", ">-", ">+"):
            return block(idx, indent, stripped)
        if stripped == "":
            if pos < len(tokens) and tokens[pos][1] > indent:
                return node(tokens[pos][1])
            return None
        return scalar(stripped)

    def mapping(indent: int) -> dict:
        nonlocal pos
        result = {}
        while pos < len(tokens):
            idx, cur, content = tokens[pos]
            if cur < indent:
                break
            if cur > indent:
                raise ValueError("unexpected indentation at line %d" % (idx + 1))
            if content.startswith("- "):
                break
            key, sep, value = content.partition(":")
            if not sep:
                raise ValueError("expected 'key: value' at line %d" % (idx + 1))
            pos += 1
            result[key.strip()] = value_of(value, idx, indent)
        return result

    def sequence(indent: int) -> list:
        nonlocal pos
        items = []
        while pos < len(tokens):
            idx, cur, content = tokens[pos]
            if cur != indent or not content.startswith("- "):
                break
            item_text = content[2:].strip()
            pos += 1
            if ":" in item_text:
                key, _sep, value = item_text.partition(":")
                item = {key.strip(): value_of(value, idx, indent)}
                while pos < len(tokens) and tokens[pos][1] > indent:
                    item.update(mapping(tokens[pos][1]))
                items.append(item)
            else:
                items.append(scalar(item_text))
        return items

    result = mapping(0)
    if not isinstance(result, dict):
        raise ValueError("workflow root is not a mapping")
    return result


# ---------------------------------------------------------------------------
# Shared fixture helpers.
# ---------------------------------------------------------------------------

class ReleaseWorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.raw = WORKFLOW_PATH.read_text(encoding="utf-8")
        cls.doc = parse_workflow(cls.raw)
        cls.jobs = cls.doc.get("jobs") or {}
        cls.all_steps = []
        for job in cls.jobs.values():
            if isinstance(job, dict) and isinstance(job.get("steps"), list):
                cls.all_steps.extend(s for s in job["steps"] if isinstance(s, dict))

    def steps(self, job_name: str) -> list:
        job = self.jobs.get(job_name) or {}
        return [s for s in (job.get("steps") or []) if isinstance(s, dict)]

    def step_named(self, name: str, job_name: str | None = None) -> dict:
        pool = self.steps(job_name) if job_name else self.all_steps
        matches = [s for s in pool if s.get("name") == name]
        self.assertEqual(len(matches), 1, "expected exactly one step named %r" % name)
        return matches[0]

    def run_commands(self) -> list:
        return [str(s.get("run", "")) for s in self.all_steps]

    def import_contract(self):
        try:
            from release import release_contract as rc
        except ImportError as exc:  # RED phase: module not written yet.
            self.fail("release_contract module is missing: %s" % exc)
        return rc


class GateAndTriggerTests(ReleaseWorkflowTest):
    def test_triggers_include_push_to_main_and_every_pull_request(self):
        triggers = self.doc.get("on")
        self.assertIsInstance(triggers, dict, "workflow has no 'on:' mapping")
        push = triggers.get("push")
        self.assertIsInstance(push, dict)
        self.assertIn("main", push.get("branches") or [])
        self.assertIn("pull_request", triggers)

    def test_both_test_gate_commands_are_declared(self):
        commands = self.run_commands()
        self.assertTrue(
            any("./gradlew clean testDebugUnitTest assembleDebug" in c for c in commands),
            "full Gradle gate command missing",
        )
        self.assertTrue(
            any("python3 -m unittest discover -s tests -v" in c for c in commands),
            "Python unittest gate command missing",
        )

    def test_gate_is_not_weakened_and_debug_upload_is_success_gated(self):
        for step in self.all_steps:
            self.assertIsNot(
                step.get("continue-on-error"), True,
                "step %r weakens the gate" % step.get("name"),
            )
        uploads = [s for s in self.all_steps
                   if str(s.get("uses", "")).startswith("actions/upload-artifact@")]
        self.assertGreaterEqual(len(uploads), 1)
        for step in uploads:
            self.assertEqual(step.get("if"), "success()")
            self.assertIn("if-no-files-found", step.get("with") or {})


class SecretHygieneTests(ReleaseWorkflowTest):
    def test_secret_references_are_exactly_the_four_named_secrets(self):
        found = set(re.findall(r"\$\{\{\s*secrets\.([A-Za-z0-9_]+)\s*\}\}", self.raw))
        self.assertEqual(found, SECRET_NAMES)
        remainder = re.sub(r"\$\{\{\s*secrets\.[A-Za-z0-9_]+\s*\}\}", "", self.raw)
        self.assertNotIn("secrets.", remainder, "unrecognised secrets.* reference")

    def test_no_literal_signing_values_or_tracked_keystore(self):
        gradle = GRADLE_PATH.read_text(encoding="utf-8")
        for literal in ("storePassword '", 'storePassword "',
                        "keyPassword '", 'keyPassword "',
                        "keyAlias '", 'keyAlias "'):
            self.assertNotIn(literal, gradle, "literal signing value: %s" % literal)
        tracked = subprocess.run(
            ["git", "ls-files"], cwd=str(ROOT),
            capture_output=True, text=True, check=True,
        ).stdout.splitlines()
        binaries = [p for p in tracked
                    if re.search(r"\.(jks|keystore|p12|pfx)$", p, re.I)]
        self.assertEqual(binaries, [], "keystore binary tracked in git")

    def test_gradle_reads_signing_inputs_from_environment(self):
        gradle = GRADLE_PATH.read_text(encoding="utf-8")
        for name in sorted(SECRET_NAMES - {"LIFELOG_KEYSTORE_BASE64"}):
            self.assertIn("System.getenv('%s')" % name, gradle)
        self.assertIn("signingConfig signingConfigs.release", gradle)

    def test_missing_secret_path_fails_loudly_with_an_instruction(self):
        commands = self.run_commands()
        self.assertTrue(any("Missing required repository Secrets" in c
                            and "::error::" in c and "exit 1" in c
                            for c in commands))
        self.assertTrue(any("base64 --decode" in c and "RUNNER_TEMP" in c
                            for c in commands),
                        "keystore is not decoded to runner temp outside the repo")


class PublishGatingTests(ReleaseWorkflowTest):
    def test_release_job_needs_test_gate_and_runs_only_on_push(self):
        self.assertIn("release", self.jobs, "release job missing")
        release = self.jobs["release"]
        needs = release.get("needs")
        if isinstance(needs, str):
            needs = [needs]
        self.assertIn("test-gate", needs or [])
        self.assertIn("success()", str(release.get("if", "")))
        self.assertIn("github.event_name == 'push'", str(release.get("if", "")))
        self.assertEqual((release.get("permissions") or {}).get("contents"), "write")

    def test_every_release_step_is_success_gated(self):
        steps = self.steps("release")
        self.assertTrue(steps, "release job has no steps")
        for step in steps:
            self.assertEqual(step.get("if"), "success()",
                             "step %r is not gated" % step.get("name"))
        publishes = [s for s in steps
                     if "softprops/action-gh-release@" in str(s.get("uses", ""))]
        self.assertEqual(len(publishes), 1, "expected exactly one publish step")
        self.assertEqual(publishes[0].get("if"), "success()")


class SingleOwnerContractTests(ReleaseWorkflowTest):
    def test_contract_module_owns_field_names_tag_and_asset_name(self):
        rc = self.import_contract()
        self.assertEqual(rc.version_json_fields(),
                         ("versionCode", "apkSha256", "apkName"))
        self.assertEqual(rc.RELEASE_TAG, "latest-main")
        self.assertEqual(rc.APK_ASSET_NAME, "lifelog-release.apk")
        self.assertEqual(rc.MANIFEST_FILENAME, "version.json")
        # The workflow must not repeat those string literals itself.
        for field in rc.version_json_fields():
            self.assertNotIn('"%s"' % field, self.raw,
                             "workflow duplicates version.json field %s" % field)
        self.assertNotIn("latest-main", self.raw,
                         "workflow duplicates the release tag literal")

    def test_contract_step_exports_tag_asset_and_manifest_names(self):
        step = self.step_named("Load release contract", "release")
        self.assertEqual(step.get("if"), "success()")
        self.assertTrue(step.get("id"))
        run = str(step.get("run", ""))
        for attr in ("RELEASE_TAG", "APK_ASSET_NAME", "MANIFEST_FILENAME",
                     "GITHUB_OUTPUT"):
            self.assertIn(attr, run, "contract step does not export %s" % attr)

    def test_version_code_step_uses_contract_helpers_not_exact_grep(self):
        step = self.step_named("Compute and validate deterministic versionCode",
                               "release")
        self.assertEqual(step.get("if"), "success()")
        run = str(step.get("run", ""))
        for attr in ("read_baseline_version_code", "compute_release_version_code",
                     "github.run_number", "::error::"):
            self.assertIn(attr, run, "versionCode step does not use %s" % attr)
        self.assertNotIn("grep -m1 -oE", run,
                         "exact-format grep still couples workflow to build.gradle")
        self.assertIn("code=", run)

    def test_version_code_helpers_reject_malformed_inputs(self):
        rc = self.import_contract()
        baseline = rc.read_baseline_version_code(
            GRADLE_PATH.read_text(encoding="utf-8")
        )
        self.assertEqual(baseline, 1)
        self.assertEqual(rc.compute_release_version_code(baseline, 4241), 4242)
        for malformed in ("def defaultVersionCode = \n", "defaultVersionCode = 7",
                          "def defaultVersionCode = 1\ndef defaultVersionCode = 2",
                          "def defaultVersionCode = nope"):
            with self.assertRaises(rc.ReleaseContractError):
                rc.read_baseline_version_code(malformed)
        for bad_run in (0, -1, "4242", None):
            with self.assertRaises(rc.ReleaseContractError):
                rc.compute_release_version_code(baseline, bad_run)

    def test_manifest_step_executes_embedded_heredoc_against_a_real_apk(self):
        rc = self.import_contract()
        step = self.step_named("Generate version.json with APK SHA-256", "release")
        self.assertEqual(step.get("if"), "success()")
        run = str(step.get("run", ""))
        self.assertIn("import release_contract", run)
        self.assertIn("write_manifest(", run)
        self.assertIn("APK_SHA256_FIELD", run)
        self.assertIn("${{ steps.version.outputs.code }}", run)
        match = re.search(r"<<'PY'\n(.*?)\nPY", run, re.S)
        self.assertIsNotNone(match, "manifest heredoc not found in workflow")
        code = match.group(1) + "\n"
        payload = b"ticket-14 deterministic digest fixture"
        digest = hashlib.sha256(payload).hexdigest()
        env = dict(os.environ)
        env["PYTHONPATH"] = str(ROOT)
        with tempfile.TemporaryDirectory() as tmp:
            apk = os.path.join(tmp, rc.APK_ASSET_NAME)
            with open(apk, "wb") as handle:
                handle.write(payload)
            result = subprocess.run(
                [sys.executable, "-c", code, tmp, "4242"],
                cwd=str(ROOT), env=env, capture_output=True, text=True,
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            manifest_path = os.path.join(tmp, rc.MANIFEST_FILENAME)
            with open(manifest_path, "r", encoding="utf-8") as handle:
                import json
                manifest = json.load(handle)
        self.assertEqual(manifest,
                         {rc.VERSION_CODE_FIELD: 4242,
                          rc.APK_SHA256_FIELD: digest,
                          rc.APK_NAME_FIELD: rc.APK_ASSET_NAME})
        self.assertEqual(list(manifest), list(rc.version_json_fields()))

    def test_rolling_publish_uses_contract_outputs(self):
        rc = self.import_contract()
        publishes = [s for s in self.steps("release")
                     if "softprops/action-gh-release@" in str(s.get("uses", ""))]
        self.assertEqual(len(publishes), 1)
        with_block = publishes[0].get("with") or {}
        expected_tag = "${{ steps.contract.outputs.tag }}"
        self.assertEqual(with_block.get("tag_name"), expected_tag)
        self.assertEqual(with_block.get("name"), expected_tag)
        self.assertIn(str(with_block.get("overwrite_files")).lower(), ("true",))
        files = str(with_block.get("files", ""))
        self.assertIn("${{ steps.contract.outputs.apk_name }}", files)
        self.assertIn("${{ steps.contract.outputs.manifest }}", files)
        self.assertEqual(rc.RELEASE_TAG, "latest-main")


class ContractOwnerAndDocumentationTests(unittest.TestCase):
    def test_language_neutral_json_is_the_single_owner(self):
        with open(CONTRACT_JSON_PATH, "r", encoding="utf-8") as handle:
            import json
            contract = json.load(handle)
        self.assertEqual(contract["versionCodeField"], "versionCode")
        self.assertEqual(contract["apkSha256Field"], "apkSha256")
        self.assertEqual(contract["apkNameField"], "apkName")
        self.assertEqual(contract["releaseTag"], "latest-main")
        self.assertEqual(contract["apkAssetName"], "lifelog-release.apk")
        self.assertEqual(contract["manifestFileName"], "version.json")
        from release import release_contract as rc
        self.assertEqual(rc.VERSION_CODE_FIELD, contract["versionCodeField"])
        self.assertEqual(rc.APK_SHA256_FIELD, contract["apkSha256Field"])
        self.assertEqual(rc.APK_NAME_FIELD, contract["apkNameField"])
        self.assertEqual(rc.RELEASE_TAG, contract["releaseTag"])
        self.assertEqual(rc.APK_ASSET_NAME, contract["apkAssetName"])
        self.assertEqual(rc.MANIFEST_FILENAME, contract["manifestFileName"])

    def test_adr_records_decisions_and_the_ticket_15_downgrade_guard(self):
        adr = ADR_PATH.read_text(encoding="utf-8")
        for token in ("versionCode source is `baseline + github.run_number`",
                      "The secret set is closed.", "LIFELOG_KEYSTORE_BASE64",
                      "LIFELOG_KEYSTORE_PASSWORD", "LIFELOG_KEY_ALIAS",
                      "LIFELOG_KEY_PASSWORD", "overwrite_files: true",
                      "additive-only", "apkSha256"):
            self.assertIn(token, adr, "ADR does not record %s" % token)
        normalized = " ".join(adr.replace("**", "").split())
        self.assertIn(
            "Ticket 15 must compare the manifest `versionCode` against the "
            "installed app's versionCode and refuse an update when it is not "
            "strictly greater.",
            normalized,
        )
        self.assertIn("cannot import a Python module at runtime", adr)


if __name__ == "__main__":
    unittest.main()
