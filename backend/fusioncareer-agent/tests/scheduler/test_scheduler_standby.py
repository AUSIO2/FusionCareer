"""Blue/green standby instances remain healthy without starting schedules."""

from __future__ import annotations

from pathlib import Path
from unittest.mock import patch

import pytest

pytest.importorskip("fastapi")
from fastapi.testclient import TestClient

from app.config import settings
from app.main import app
from app.scheduler.service import SchedulerService


def test_scheduler_disabled_keeps_health_available(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
):
    monkeypatch.setattr(settings, "agent_runtime_dir", str(tmp_path / "runtime"))
    monkeypatch.setattr(settings, "scheduler_enabled", False)
    monkeypatch.setattr(settings, "ocr_preload", False)

    with patch.object(SchedulerService, "start") as start, TestClient(app) as client:
        response = client.get("/api/health")
        assert response.status_code == 200
        assert response.json()["status"] == "ok"
        assert client.app.state.scheduler_service is not None

    start.assert_not_called()
