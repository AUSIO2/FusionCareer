"""ScheduleBody 支持 loop 字段序列化。"""

from __future__ import annotations

from unittest.mock import MagicMock

from app.config import Settings
from app.scheduler.models import ScheduleBody, ScheduleTrigger
from app.scheduler.service import SchedulerService


def test_schedule_body_with_loop():
    body = ScheduleBody(
        id="wechat-daily",
        workflow="wechat_daily_body",
        trigger=ScheduleTrigger(type="cron", cron="0 17 * * *"),
        loop={
            "judge_skill": "wechat_judge_accounts",
            "max_iterations": 100,
            "finalize_skill": "wechat_finalize_daily",
            "finalize_inputs": {"paths": {"config_root": "/data/wechat"}},
        },
    )
    disk = body.to_disk()
    restored = ScheduleBody.from_disk(disk)
    assert restored.loop is not None
    assert restored.loop["judge_skill"] == "wechat_judge_accounts"


def test_cron_uses_configured_timezone():
    trigger = SchedulerService._build_trigger(
        ScheduleTrigger(type="cron", cron="30 18 * * *"),
        "Asia/Shanghai",
    )
    assert str(trigger.timezone) == "Asia/Shanghai"


def test_scheduler_enabled_defaults_true():
    assert Settings(_env_file=None).scheduler_enabled is True


def test_reload_starts_scheduler_when_candidate_instance_is_not_running():
    service = object.__new__(SchedulerService)
    service._scheduler = MagicMock()
    service._scheduler.running = False
    service._scheduler.get_jobs.return_value = []
    service._store = MagicMock()
    service._store.list_all.return_value = []

    service.reload_all()

    service._store.load_all.assert_called_once_with()
    service._scheduler.start.assert_called_once_with()


def test_reload_does_not_restart_running_scheduler():
    service = object.__new__(SchedulerService)
    service._scheduler = MagicMock()
    service._scheduler.running = True
    service._scheduler.get_jobs.return_value = []
    service._store = MagicMock()
    service._store.list_all.return_value = []

    service.reload_all()

    service._scheduler.start.assert_not_called()
