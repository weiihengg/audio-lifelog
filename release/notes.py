#!/usr/bin/env python3
"""Build the platform download table appended to a unified release body.

Every merge publishes one release containing both the Android APK and the
desktop installers. This module turns the uploaded asset names into a small
table so a visitor can pick the file for their platform without hunting through
the raw asset list.

Usage: ``python3 -m release.notes <assets-dir> <owner/repo> <tag> <notes-file>``
"""

from __future__ import annotations

import sys
from pathlib import Path
from urllib.parse import quote

_PLATFORM_BY_SUFFIX = (
    (".apk", "Android"),
    (".dmg", "macOS"),
    (".exe", "Windows"),
)


def _github_asset_name(name: str) -> str:
    # GitHub Releases sanitizes spaces in uploaded asset filenames to dots.
    return quote(name.replace(" ", "."), safe=".-_")


def downloads_section(asset_names, repo: str, tag: str) -> str:
    if not repo or any(ch.isspace() for ch in repo) or "/" not in repo:
        raise ValueError("repo must be a non-empty 'owner/repo' slug, got %r" % repo)
    if not tag or any(ch.isspace() for ch in tag):
        raise ValueError("tag must be a non-empty string without whitespace, got %r" % tag)
    rows = []
    for name in sorted(asset_names):
        lower = name.lower()
        for suffix, platform in _PLATFORM_BY_SUFFIX:
            if lower.endswith(suffix):
                url = "https://github.com/%s/releases/download/%s/%s" % (
                    repo,
                    quote(tag),
                    _github_asset_name(name),
                )
                rows.append("| %s | [%s](%s) |" % (platform, name, url))
                break
    if not rows:
        return ""
    return (
        "\n## Downloads\n\n"
        "| Platform | File |\n"
        "| --- | --- |\n"
        + "\n".join(rows)
        + "\n"
    )


def append_to_notes(assets_dir: Path, repo: str, tag: str, notes_file: Path) -> None:
    if not assets_dir.is_dir():
        raise FileNotFoundError("assets directory does not exist: %s" % assets_dir)
    names = [entry.name for entry in assets_dir.iterdir() if entry.is_file()]
    section = downloads_section(names, repo, tag)
    with notes_file.open("a", encoding="utf-8") as handle:
        handle.write(section)


def main(argv: list[str]) -> int:
    if len(argv) != 5:
        print(
            "usage: python3 -m release.notes <assets-dir> <owner/repo> <tag> <notes-file>",
            file=sys.stderr,
        )
        return 2
    try:
        append_to_notes(Path(argv[1]), argv[2], argv[3], Path(argv[4]))
    except (OSError, ValueError) as exc:
        print("::error::%s" % exc, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
