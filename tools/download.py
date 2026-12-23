#!/usr/bin/env python3
"""Download the public CMS files HTRE needs into data/raw/.

    python tools/download.py                       fetch every file that needs no license click-through
    python tools/download.py --accept-ama-license  also fetch the NCCI PTP files (read the license first)
    python tools/download.py --check               list what is present or missing; downloads nothing

The PTP files contain AMA CPT content, so CMS puts them behind a license page. The script never
accepts that license for you: you either pass --accept-ama-license after reading it, or download
the files in a browser and save them at the printed paths.
"""

from __future__ import annotations

import argparse
import hashlib
import sys
import time
import zipfile
from dataclasses import dataclass
from datetime import date
from pathlib import Path
from urllib.parse import urlsplit

import requests

ROOT = Path(__file__).resolve().parent.parent
RAW = ROOT / "data" / "raw"
SOURCES = ROOT / "data" / "SOURCES.md"

CMS_ZIP = "https://www.cms.gov/files/zip/"
AMA_LICENSE_PAGE = "https://www.cms.gov/license/ama?file=/files/zip/"
SYNPUF_CMS = (
    "https://www.cms.gov/research-statistics-data-and-systems/"
    "downloadable-public-use-files/synpufs/downloads/"
)
SYNPUF_DOWNLOADS = "https://downloads.cms.gov/files/"

PAUSE_SECONDS = 2.0
TIMEOUT_SECONDS = 120
USER_AGENT = "htre-download/0.1"


@dataclass(frozen=True)
class Source:
    """One file to fetch. `path` is relative to data/raw/."""

    group: str
    path: str
    url: str
    ama_license: bool = False

    @property
    def target(self) -> Path:
        return RAW / self.path

    @property
    def page_url(self) -> str:
        """The address a person should open in a browser."""
        return self.url.replace(CMS_ZIP, AMA_LICENSE_PAGE) if self.ama_license else self.url


def _ptp(quarter: str, claim_type: str, names: list[str]) -> list[Source]:
    return [
        Source(f"PTP-{claim_type}-{quarter}", f"ptp/{claim_type}/{quarter}/{n}", CMS_ZIP + n, True)
        for n in names
    ]


def _mue(quarter: str, claim_type: str, name: str) -> Source:
    return Source(f"MUE-{claim_type}-{quarter}", f"mue/{claim_type}/{quarter}/{name}", CMS_ZIP + name)


def catalogue() -> list[Source]:
    """Every required file. URLs are copied from the CMS pages listed in docs/DATA.md."""
    files: list[Source] = []

    # The CMS page links only 2026Q4 and 2027Q1. The 2026Q1-Q3 files are still served at the same
    # address pattern, checked on 2026-12-23.
    for q, version in ((1, "v320r0"), (2, "v321r0"), (3, "v322r0"), (4, "v323r0")):
        for claim_type, kind, table in (("PRA", "practitioner", "ccipra"), ("OPH", "hospital", "ccioph")):
            names = [f"medicare-ncci-2026q{q}-{kind}-ptp-edits-{table}-{version}-f{i}.zip" for i in range(1, 5)]
            if (q, claim_type) == (4, "OPH"):
                names[0] = names[0].replace("2026q4", "2026-q4")  # CMS named this one file differently
            files += _ptp(f"2026Q{q}", claim_type, names)
    files += _ptp("2027Q1", "PRA", [
        f"medicare-ncci-q1-2027-practitioner-ptp-edits-ccipra-v330r0-f{i}.zip" for i in range(1, 5)])
    files += _ptp("2027Q1", "OPH", [
        f"medicare-ncci-q1-2027-hospital-ptp-edits-ccioph-v330r0-f{i}.zip" for i in range(1, 5)])

    for q in (1, 2, 3, 4):
        files.append(_mue(f"2026Q{q}", "PRA", f"medicare-ncci-2026-q{q}-practitioner-services-mue-table.zip"))
        files.append(_mue(f"2026Q{q}", "OPH",
                          f"medicare-ncci-2026-q{q}-facility-outpatient-hospital-services-mue-table.zip"))
    files.append(_mue("2027Q1", "PRA", "medicare-ncci-q1-2027-practitioner-services-mue-table.zip"))
    files.append(_mue("2027Q1", "OPH", "medicare-ncci-q1-2027-facility-outpatient-hospital-services-mue-table.zip"))

    # Official change lists, used to cross-check the release analyzer.
    for kind in ("practitioner-ptp", "hospital-outpatient-ptp", "practitioner-mue", "oph-mue"):
        name = f"medicare-ncci-q1-2027-{kind}-quarterly-additions-deletions-revisions.zip"
        files.append(Source("CHANGES-2027Q1", f"changes/2027Q1/{name}", CMS_ZIP + name))

    for part in ("1A", "1B"):
        name = f"DE1_0_2008_to_2010_Carrier_Claims_Sample_{part}.zip"
        files.append(Source("SYNPUF-CARRIER", f"synpuf/{name}", SYNPUF_DOWNLOADS + name))
    name = "de1_0_2008_to_2010_outpatient_claims_sample_1.zip"
    files.append(Source("SYNPUF-OUTPATIENT", f"synpuf/{name}", SYNPUF_CMS + name))
    return files


def is_present(source: Source) -> bool:
    """A file counts only if it is a readable zip; a saved license page or a cut-off download does not."""
    return source.target.is_file() and zipfile.is_zipfile(source.target)


def sha256(path: Path) -> str:
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def fetch(session: requests.Session, source: Source) -> None:
    source.target.parent.mkdir(parents=True, exist_ok=True)
    part = source.target.with_name(source.target.name + ".part")
    try:
        with session.get(source.url, stream=True, timeout=TIMEOUT_SECONDS) as response:
            response.raise_for_status()
            with part.open("wb") as out:
                for chunk in response.iter_content(1 << 20):
                    out.write(chunk)
        if not zipfile.is_zipfile(part):
            raise ValueError("the server did not return a zip file")
        part.replace(source.target)
    finally:
        part.unlink(missing_ok=True)


def write_sources(files: list[Source]) -> None:
    """Rewrite data/SOURCES.md from what is on disk. The .md is committed; the data is not."""
    lines = [
        "# Data sources",
        "",
        "Written by `tools/download.py`. The files themselves are never committed.",
        f"Last updated: {date.today().isoformat()}",
        "",
        "| Group | File (under data/raw/) | Size (bytes) | SHA-256 | URL |",
        "|---|---|---:|---|---|",
    ]
    for s in files:
        size, digest = ("missing", "") if not is_present(s) else (str(s.target.stat().st_size), sha256(s.target))
        lines.append(f"| {s.group} | {s.path} | {size} | {digest} | {s.page_url} |")
    SOURCES.write_text("\n".join(lines) + "\n", encoding="utf-8")


def print_manual_steps(missing: list[Source]) -> None:
    print("\nTo add the missing files by hand:")
    print("  1. Open the link in a browser. For PTP files, read and accept the AMA license.")
    print("  2. Save the zip, without unpacking or renaming it, at the path shown.\n")
    for s in missing:
        print(f"  {s.page_url}\n    -> {s.target.relative_to(ROOT)}")
    if any(s.ama_license for s in missing):
        print("\nOr, once you have read and accepted the AMA license on one of those pages, run:")
        print("  python tools/download.py --accept-ama-license")


def check(files: list[Source]) -> int:
    missing = [s for s in files if not is_present(s)]
    for s in files:
        print(f"{'MISSING' if s in missing else 'present'}  {s.group:<18} {s.path}")
    print(f"\n{len(files) - len(missing)} of {len(files)} files present")
    if missing:
        print_manual_steps(missing)
    return 1 if missing else 0


def download(files: list[Source], accept_ama_license: bool) -> int:
    session = requests.Session()
    session.headers["User-Agent"] = USER_AGENT
    refused: set[str] = set()
    for s in files:
        host = urlsplit(s.url).hostname
        if is_present(s) or host in refused:
            continue
        if s.ama_license and not accept_ama_license:
            print(f"license  {s.path}")
            continue
        try:
            fetch(session, s)
            print(f"fetched  {s.path}")
        except (requests.RequestException, OSError, ValueError) as e:
            print(f"FAILED   {s.path}: {e}")
            if isinstance(e, requests.HTTPError) and e.response.status_code == 403:
                # A missing file is a 404. A 403 is about who asks, so asking for the rest would not help.
                refused.add(host)
                print(f"{host} refuses downloads from this network, so its other files are skipped.\n"
                      "Open a link below in a browser: if that is refused too, CMS does not serve this location.\n"
                      "Speed can be measured without these files: htre bench --made-up")
        time.sleep(PAUSE_SECONDS)
    if all(is_present(s) for s in files):
        write_sources(files)  # the committed list stays complete
    print()
    return check(files)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Download the public CMS files HTRE needs.")
    parser.add_argument("--check", action="store_true", help="only list which files are present or missing")
    parser.add_argument("--accept-ama-license", action="store_true",
                        help="I have read and accept the AMA CPT license shown on the CMS download pages")
    args = parser.parse_args(argv)
    files = catalogue()
    return check(files) if args.check else download(files, args.accept_ama_license)


if __name__ == "__main__":
    sys.exit(main())
