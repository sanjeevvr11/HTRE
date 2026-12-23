import subprocess
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import prepare_data  # noqa: E402


@pytest.fixture
def steps(monkeypatch, tmp_path):
    ran = []
    engine = tmp_path / "htre"
    engine.touch()
    monkeypatch.setattr(prepare_data.accuracy, "HTRE", engine)
    monkeypatch.setattr(prepare_data.subprocess, "run",
                        lambda command, cwd: ran.append(command) or subprocess.CompletedProcess(command, 0))
    return ran


def test_runs_every_step_in_order(steps, monkeypatch):
    monkeypatch.setattr(prepare_data.download, "main", lambda args: 0)
    assert prepare_data.main(["--accept-ama-license"]) == 0
    assert [Path(command[1]).name for command in steps] == ["tables", "prep_claims.py", "gen_claims.py"]


def test_stops_if_files_are_missing(steps, monkeypatch):
    monkeypatch.setattr(prepare_data.download, "main", lambda args: 1)
    assert prepare_data.main([]) == 1
    assert steps == []
