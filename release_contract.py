#!/usr/bin/env python3
"""Python view of the checked-in, language-neutral release contract.

``release-contract.json`` at the repository root is the single owner of the
version.json field names, the release tag and the asset name. The workflow
reads them through this module; ticket 15's Android updater can read the same
JSON (org.json / generated constants) without importing Python. Standard
library only, so a clean CI runner needs no extra dependency.

Downgrade guardrail (documented in docs/adr/0007-ci-release-contract.md): the
versionCode is ``baseline + github.run_number`` and the release tag rolls, so a
stale re-run can republish a lower versionCode. Ticket 15's updater must reject
a manifest whose versionCode is <= the installed app's versionCode.
"""

from __future__ import annotations

import hashlib
import json
import os
import re
from typing import Any, Dict, Tuple

CONTRACT_PATH = os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "release-contract.json"
)
with open(CONTRACT_PATH, "r", encoding="utf-8") as _handle:
    _CONTRACT = json.load(_handle)

VERSION_CODE_FIELD = _CONTRACT["versionCodeField"]
APK_SHA256_FIELD = _CONTRACT["apkSha256Field"]
APK_NAME_FIELD = _CONTRACT["apkNameField"]

MANIFEST_FILENAME = _CONTRACT["manifestFileName"]
RELEASE_TAG = _CONTRACT["releaseTag"]
APK_ASSET_NAME = _CONTRACT["apkAssetName"]

for _name, _value in (
    ("versionCodeField", VERSION_CODE_FIELD),
    ("apkSha256Field", APK_SHA256_FIELD),
    ("apkNameField", APK_NAME_FIELD),
    ("manifestFileName", MANIFEST_FILENAME),
    ("releaseTag", RELEASE_TAG),
    ("apkAssetName", APK_ASSET_NAME),
):
    if not isinstance(_value, str) or not _value:
        raise ValueError("release-contract.json: %s must be a non-empty string" % _name)

BASELINE_NAME = "defaultVersionCode"

_BASELINE_RE = re.compile(
    r"(?m)^[ \t]*def[ \t]+" + re.escape(BASELINE_NAME)
    + r"[ \t]*=[ \t]*([0-9]+)[ \t]*(?://[^\n]*)?[ \t]*$"
)


class ReleaseContractError(ValueError):
    """A release input does not satisfy the checked-in contract."""


def version_json_fields() -> Tuple[str, str, str]:
    """The version.json schema, in its canonical order."""
    return VERSION_CODE_FIELD, APK_SHA256_FIELD, APK_NAME_FIELD


def _require_positive_int(value: Any, label: str) -> int:
    if isinstance(value, bool) or not isinstance(value, int) or value < 1:
        raise ReleaseContractError(
            "%s must be a positive integer; got %r" % (label, value)
        )
    return value


def read_baseline_version_code(gradle_source: str) -> int:
    """Parse the checked-in baseline, tolerant of spacing and a trailing comment.

    Rejects zero, multiple or malformed declarations with one explicit error
    instead of silently producing an empty versionCode.
    """
    matches = _BASELINE_RE.findall(gradle_source)
    if len(matches) != 1:
        raise ReleaseContractError(
            "expected exactly one 'def %s = <positive integer>' declaration; "
            "found %d" % (BASELINE_NAME, len(matches))
        )
    return _require_positive_int(int(matches[0]), "versionCode baseline")


def compute_release_version_code(baseline: int, run_number: int) -> int:
    """Derive the deterministic, strictly-increasing published versionCode."""
    _require_positive_int(baseline, "versionCode baseline")
    _require_positive_int(run_number, "github.run_number")
    # Both inputs are positive integers, so the sum is strictly above baseline.
    return baseline + run_number


def build_manifest(apk_path: str, version_code: int) -> Dict[str, Any]:
    """Build the digest manifest from the actual APK bytes on disk."""
    _require_positive_int(version_code, "versionCode")
    with open(apk_path, "rb") as handle:
        digest = hashlib.sha256(handle.read()).hexdigest()
    return {
        VERSION_CODE_FIELD: version_code,
        APK_SHA256_FIELD: digest,
        APK_NAME_FIELD: APK_ASSET_NAME,
    }


def write_manifest(out_dir: str, version_code: int) -> Dict[str, Any]:
    """Stage version.json beside the signed APK and return its contents."""
    manifest = build_manifest(os.path.join(out_dir, APK_ASSET_NAME), version_code)
    with open(os.path.join(out_dir, MANIFEST_FILENAME), "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, indent=2)
        handle.write("\n")
    return manifest
