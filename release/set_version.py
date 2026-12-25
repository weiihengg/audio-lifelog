#!/usr/bin/env python3
"""Write the release version into every desktop build file.

The unified release pipeline derives one version per merge and injects it here
instead of committing a version bump. The tag is the single source of truth;
this script keeps ``tauri.conf.json`` (bundler + updater), ``src-tauri/Cargo.toml``
(``env!("CARGO_PKG_VERSION")`` shown in the UI) and ``package.json`` in sync.

Usage: ``python3 release/set_version.py 0.0.42``
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TAURI_CONF = ROOT / "desktop" / "src-tauri" / "tauri.conf.json"
TAURI_CARGO = ROOT / "desktop" / "src-tauri" / "Cargo.toml"
DESKTOP_PACKAGE = ROOT / "desktop" / "package.json"

_VERSION_RE = re.compile(r"^\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?$")


def _validate(version: str) -> str:
    if not _VERSION_RE.match(version):
        raise ValueError("version must look like X.Y.Z or X.Y.Z-prerelease, got %r" % version)
    return version


def set_json_version(path: Path, version: str) -> None:
    data = json.loads(path.read_text(encoding="utf-8"))
    data["version"] = version
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def set_cargo_version(text: str, version: str) -> str:
    lines = text.splitlines(keepends=True)
    in_package = False
    for index, line in enumerate(lines):
        stripped = line.strip()
        if stripped.startswith("["):
            in_package = stripped == "[package]"
            continue
        if in_package and re.match(r"^version\s*=", stripped):
            indent = line[: len(line) - len(line.lstrip())]
            lines[index] = '%sversion = "%s"\n' % (indent, version)
            return "".join(lines)
    raise ValueError("no version field found in [package] section")


def apply(version: str, root: Path = ROOT) -> None:
    version = _validate(version)
    set_json_version(root / "desktop" / "src-tauri" / "tauri.conf.json", version)
    set_json_version(root / "desktop" / "package.json", version)
    cargo = root / "desktop" / "src-tauri" / "Cargo.toml"
    cargo.write_text(
        set_cargo_version(cargo.read_text(encoding="utf-8"), version),
        encoding="utf-8",
    )


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        print("usage: release/set_version.py X.Y.Z", file=sys.stderr)
        return 2
    try:
        apply(argv[1])
    except (OSError, ValueError) as exc:
        print("::error::%s" % exc, file=sys.stderr)
        return 1
    print("Injected desktop version %s" % argv[1])
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
