#!/usr/bin/env python3
"""Prepare all CMS data with one command: download, table snapshots and claim files.

    python tools/prepare_data.py --accept-ama-license

The flag says that you have read and accept the AMA CPT license shown on the CMS download pages. Without it, the PTP files
are not downloaded and the script stops after telling you how to get them. Files that are already there are kept.
Build the engine first: (cd engine && ./gradlew installDist).
"""

from __future__ import annotations

import subprocess
import sys

import accuracy
import download

TOOLS = accuracy.ROOT / "tools"


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    if not accuracy.HTRE.exists():
        print("Build the engine first: cd engine, then ./gradlew installDist", file=sys.stderr)
        return 1
    if download.main(args) != 0:
        return 1
    for command in (
        [str(accuracy.HTRE), "tables", "build"],
        [sys.executable, str(TOOLS / "prep_claims.py")],
        [sys.executable, str(TOOLS / "gen_claims.py")],
    ):
        code = subprocess.run(command, cwd=accuracy.ROOT).returncode
        if code != 0:
            return code
    print("\nReady: tables in data/tables, claims in data/claims")
    return 0


if __name__ == "__main__":
    sys.exit(main())
