import re
import sys
import zipfile
from pathlib import Path

import pytest
import requests

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import download  # noqa: E402


@pytest.fixture
def raw(tmp_path, monkeypatch):
    monkeypatch.setattr(download, "ROOT", tmp_path)
    monkeypatch.setattr(download, "RAW", tmp_path / "raw")
    monkeypatch.setattr(download, "SOURCES", tmp_path / "SOURCES.md")
    monkeypatch.setattr(download, "PAUSE_SECONDS", 0)
    return tmp_path / "raw"


def make_zip(path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as z:
        z.writestr("a.txt", "x")


def test_targets_and_urls_are_unique():
    files = download.catalogue()
    assert len({f.path for f in files}) == len(files)
    assert len({f.url for f in files}) == len(files)


@pytest.mark.parametrize("table", ["PTP", "MUE"])
@pytest.mark.parametrize("claim_type", ["PRA", "OPH"])
def test_at_least_three_consecutive_quarters(table, claim_type):
    quarters = sorted({
        int(m[1]) * 4 + int(m[2]) - 1
        for f in download.catalogue()
        if (m := re.fullmatch(rf"{table}-{claim_type}-(\d{{4}})Q(\d)", f.group))
    })
    assert len(quarters) >= 3
    assert quarters == list(range(quarters[0], quarters[0] + len(quarters)))


def test_only_ptp_edit_files_need_the_license():
    for f in download.catalogue():
        assert f.ama_license == f.group.startswith("PTP-")
        assert ("license/ama" in f.page_url) == f.ama_license


def test_saved_html_page_does_not_count_as_present(raw):
    source = download.catalogue()[0]
    source.target.parent.mkdir(parents=True)
    source.target.write_text("<html>license</html>")
    assert not download.is_present(source)
    make_zip(source.target)
    assert download.is_present(source)


def test_check_fails_with_manual_steps_then_passes(raw, capsys):
    files = download.catalogue()
    assert download.main(["--check"]) == 1
    out = capsys.readouterr().out
    assert all(f.page_url in out for f in files)
    for f in files:
        make_zip(f.target)
    assert download.main(["--check"]) == 0


def test_licensed_files_are_never_requested_without_the_flag(raw, monkeypatch):
    requested = []
    monkeypatch.setattr(download, "fetch", lambda session, s: (requested.append(s), make_zip(s.target)))
    download.main([])
    assert requested and not any(s.ama_license for s in requested)
    download.main(["--accept-ama-license"])
    assert sum(s.ama_license for s in requested) == 40


def test_a_refusal_stops_further_requests_to_that_host(raw, monkeypatch, capsys):
    requested = []

    def refuse(session, source):
        requested.append(source.url)
        response = requests.Response()
        response.status_code = 403
        raise requests.HTTPError("403", response=response)

    monkeypatch.setattr(download, "fetch", refuse)
    assert download.main([]) == 1
    assert [url.split("/")[2] for url in requested] == ["www.cms.gov", "downloads.cms.gov"]
    assert "www.cms.gov refuses downloads from this network" in capsys.readouterr().out
    assert not download.SOURCES.exists()
