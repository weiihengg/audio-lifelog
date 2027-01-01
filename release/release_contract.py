#!/usr/bin/env python3
"""Python view of the checked-in, language-neutral release contract.

``release/release-contract.json`` is the single owner of the
``version.json`` field names, the asset name and the GitHub API path the mobile
updater reads. The release workflow reads them through this module; the Android
app reads the bundled copy of the same JSON.

Versioning model (ADR 0011): every merge to ``main`` publishes one unified
GitHub Release. The published version is ``0.0.<github.run_number>`` and the
Android ``versionCode`` is ``VERSION_CODE_BASELINE + github.run_number`` so an
installed APK is always replaceable by the next merge. The desktop and mobile
artifacts are attached to the same release, which is marked "latest" so both
updaters resolve it through GitHub's ``releases/latest`` endpoint.

Standard library only, so a clean CI runner needs no extra dependency.
"""

from __future__ import annotations

import hashlib
import json
import os
import re
from typing import Any, Dict, Iterable, Tuple

_STABLE_TAG_RE = re.compile(r"^v0\.0\.(\d+)$")
_BETA_TAG_RE = re.compile(r"^v0\.0\.(\d+)-beta\.(\d+)$")

CONTRACT_PATH = os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "release-contract.json"
)
with open(CONTRACT_PATH, "r", encoding="utf-8") as _handle:
    _CONTRACT = json.load(_handle)

VERSION_CODE_FIELD = _CONTRACT["versionCodeField"]
APK_SHA256_FIELD = _CONTRACT["apkSha256Field"]
APK_NAME_FIELD = _CONTRACT["apkNameField"]

MANIFEST_FILENAME = _CONTRACT["manifestFileName"]
LATEST_RELEASE_PATH = _CONTRACT["latestReleasePath"]
APK_ASSET_NAME = _CONTRACT["apkAssetName"]

for _name, _value in (
    ("versionCodeField", VERSION_CODE_FIELD),
    ("apkSha256Field", APK_SHA256_FIELD),
    ("apkNameField", APK_NAME_FIELD),
    ("manifestFileName", MANIFEST_FILENAME),
    ("latestReleasePath", LATEST_RELEASE_PATH),
    ("apkAssetName", APK_ASSET_NAME),
):
    if not isinstance(_value, str) or not _value:
        raise ValueError("release-contract.json: %s must be a non-empty string" % _name)

# Must stay above every versionCode ever published by the previous
# ``baseline + github.run_number`` scheme so Android accepts the upgrade.
VERSION_CODE_BASELINE = 100000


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


def derive_beta_release(run_number: int, existing_tags: Iterable[str]) -> Tuple[int, int]:
    """Return ``(base_patch, beta_number)`` for the next beta release.

    If beta tags already exist above the latest stable ``v0.0.<N>`` tag, increment
    the ``-beta.<M>`` counter on the highest active beta line (e.g.
    ``v0.0.12-beta.1`` -> ``(12, 2)``). Otherwise start a new beta line at
    ``(max(run_number, latest_stable + 1), 1)``.
    """
    run = _require_positive_int(run_number, "github.run_number")
    latest_stable = 0
    beta_lines: Dict[int, int] = {}
    for raw in existing_tags:
        tag = raw.strip()
        stable_match = _STABLE_TAG_RE.match(tag)
        if stable_match:
            latest_stable = max(latest_stable, int(stable_match.group(1)))
            continue
        beta_match = _BETA_TAG_RE.match(tag)
        if beta_match:
            base = int(beta_match.group(1))
            beta_n = int(beta_match.group(2))
            if beta_n > beta_lines.get(base, 0):
                beta_lines[base] = beta_n
    active_bases = [base for base in beta_lines if base > latest_stable]
    if active_bases:
        target = max(active_bases)
        return target, beta_lines[target] + 1
    return max(run, latest_stable + 1), 1


def build_version(run_number: int, channel: str = "stable", beta_number: int = 1) -> str:
    """The human-facing version published for a given CI run and channel."""
    run = _require_positive_int(run_number, "github.run_number")
    if channel == "stable":
        return "0.0.%d" % run
    if channel == "beta":
        beta_n = _require_positive_int(beta_number, "beta_number")
        return "0.0.%d-beta.%d" % (run, beta_n)
    raise ReleaseContractError("channel must be 'stable' or 'beta'; got %r" % (channel,))


def build_tag(run_number: int, channel: str = "stable", beta_number: int = 1) -> str:
    """The unified GitHub Release tag for a given CI run and channel."""
    return "v%s" % build_version(run_number, channel=channel, beta_number=beta_number)


def build_version_code(run_number: int) -> int:
    """The strictly-increasing Android versionCode for a given CI run."""
    return VERSION_CODE_BASELINE + _require_positive_int(run_number, "github.run_number")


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
