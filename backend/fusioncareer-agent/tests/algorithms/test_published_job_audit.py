"""Regression contract for the read-only audit of published job posts.

These fixtures deliberately model the two known production misses without
depending on a database snapshot.  False-positive guards are kept in this
file as a single reviewable contract: an audit that finds fewer duplicates by
joining incompatible jobs is worse than one that conservatively leaves a
candidate unclustered.
"""

from __future__ import annotations

from copy import deepcopy
from itertools import cycle

import pytest

from app.algorithms.published_job_audit import (
    auditPublishedJobs,
    legalCompanyBaseNames,
    sanitizeApplicationUrl,
)

SCIENCENET_APPLY = "https://zhaopin.sciencenet.cn/#/Post?typeId=13"
DALIAN_APPLY_VARIANTS = (
    "https://bankofdl.zhaopin.com/",
    "http://bankofdl.zhaopin.com在线投递",
    "https://bankofdl.zhaopin.com/在线投递",
    "https://dlbank.hotjob.cn/",
    "http://dlbank.hotjob.cn/在线投递",
)


def _job(
    identifier: str,
    *,
    company: str = "示例银行",
    position: str = "通才计划-法律合规方向",
    apply_url: str = "https://tenant.zhiye.com/Campus",
    status: str = "PUBLISHED",
    source_url: str | None = None,
    city: str | None = "大连",
    department: str | None = "法律合规部",
    salary: str | None = None,
    major: str | None = "法学等相关专业",
    education: str | None = "ACADEMIC_MASTER",
    year: str | None = "2027届",
    deadline: str = "2026-10-30",
    created_at: str = "2026-09-30T08:00:00",
    job_desc: str = "",
    req_other: str | None = None,
) -> dict:
    job = {
        "id": identifier,
        "status": status,
        "companyName": company,
        "positionName": position,
        "sourceUrl": source_url or f"https://university.example/jobs/{identifier}",
        "workCity": city,
        "department": department,
        "salaryDisplay": salary,
        "reqMajor": major,
        "reqEduLevel": education,
        "reqGradYear": year,
        "recruitType": "CAMPUS_RECRUITMENT",
        "applicationDeadline": deadline,
        "createdAt": created_at,
        "jobDesc": job_desc,
        "reqOther": req_other if req_other is not None else f"在线投递：{apply_url}",
    }
    return job


def _member_groups(report: dict) -> set[frozenset[str]]:
    return {frozenset(str(identifier) for identifier in cluster["memberIds"]) for cluster in report["clusters"]}


def _all_member_ids(report: dict) -> set[str]:
    return set().union(*_member_groups(report)) if report["clusters"] else set()


def test_application_url_sanitizer_removes_rendered_action_suffix():
    expected = sanitizeApplicationUrl("https://bankofdl.zhaopin.com/")

    assert expected
    assert sanitizeApplicationUrl("bankofdl.zhaopin.com在线投递") == expected
    assert sanitizeApplicationUrl("https://bankofdl.zhaopin.com/在线投递") == expected
    assert "在线投递" not in expected


def test_legal_company_name_and_short_name_share_a_controlled_base():
    short = legalCompanyBaseNames("大连银行")
    legal = legalCompanyBaseNames("大连银行股份有限公司")

    assert short & legal
    assert not legalCompanyBaseNames("大连银行") & legalCompanyBaseNames("大连农商银行")


def test_province_suffix_variants_do_not_split_the_same_job():
    first = _job("province-a")
    second = _job("province-b")
    first["workProvince"] = "辽宁"
    second["workProvince"] = "辽宁省"

    assert _member_groups(auditPublishedJobs([first, second])) == {
        frozenset({"province-a", "province-b"}),
    }


def test_audit_is_read_only_deterministic_and_scoped_to_published_rows():
    jobs = [
        _job("pub-1"),
        _job("pub-2", source_url="https://other.example/pub-2"),
        _job("offline", status="OFFLINE"),
        _job("recycled", status="RECYCLED"),
    ]
    original = deepcopy(jobs)

    first = auditPublishedJobs(jobs, generatedAt="2026-10-16T12:00:00+08:00")
    second = auditPublishedJobs(
        list(reversed(jobs)),
        generatedAt="2026-10-16T12:00:00+08:00",
    )

    assert jobs == original
    assert first["scope"]["inputCount"] == 4
    assert first["scope"]["publishedCount"] == 2
    assert _member_groups(first) == {frozenset({"pub-1", "pub-2"})}
    assert _member_groups(second) == _member_groups(first)
    assert {cluster["clusterId"] for cluster in second["clusters"]} == {
        cluster["clusterId"] for cluster in first["clusters"]
    }
    assert "offline" not in _all_member_ids(first)
    assert "recycled" not in _all_member_ids(first)


def test_keeper_selection_preserves_real_application_count():
    referenced = _job("referenced")
    referenced["applicationCount"] = 2
    richer = _job("richer", job_desc="更长的镜像正文" * 30)

    report = auditPublishedJobs([richer, referenced])

    assert report["clusters"][0]["keeperId"] == "referenced"
    assert report["clusters"][0]["keeperReason"]["referenceCount"] == 2


def _science_reporter_jobs() -> list[dict]:
    return [
        _job(
            "2105272031346470914",
            company="中国科学报社",
            position="图文记者",
            apply_url=SCIENCENET_APPLY,
            source_url=("https://jy.cuc.edu.cn/f/recruitmentinfo/show?recruitmentId=eb5129f2551e451c93c8ec4b8fe59b4d"),
            city="北京市",
            department=None,
            major="理学、工学、新闻传播学、科学技术哲学、戏剧与影视学类、美术学类、广播影视类等专业",
            deadline="2026-10-30",
            created_at="2026-09-30T08:00:00",
        ),
        _job(
            "2105272313354694658",
            company="中国科学报社",
            position="图文记者",
            apply_url="zhaopin.sciencenet.cn/#/Post?typeId=13",
            source_url=(
                "https://job.xjtu.edu.cn/f/recruitmentinfo/show?recruitmentId=6200c98640c845cbb3e0d3370e7a02f0"
            ),
            city="北京",
            department=None,
            major="理学、工学、新闻传播学、科学技术哲学、戏剧与影视学类、美术学类、广播影视类等专业",
            deadline="2026-10-30",
            created_at="2026-09-30T08:00:00",
        ),
        _job(
            "2107807146739941377",
            company="中国科学报社",
            position="图文记者",
            apply_url="https://zhaopin.sciencenet.cn/#/Post?typeId=13在线投递",
            source_url="https://career.sysu.edu.cn/campus/view/id/997457",
            city=None,
            department=None,
            major="理学、工学、新闻传播学、科学技术哲学、戏剧与影视学类、美术学类、广播影视类等专业",
            deadline="2026-11-08",
            created_at="2026-10-08T08:00:00",
        ),
    ]


def test_science_reporter_rule_forms_one_cluster_when_all_three_are_published():
    jobs = _science_reporter_jobs()

    report = auditPublishedJobs(jobs, generatedAt="2026-10-16T12:00:00+08:00")

    assert _member_groups(report) == {
        frozenset({"2105272031346470914", "2105272313354694658", "2107807146739941377"}),
    }
    assert report["clusters"][0]["confidence"] == "REVIEW"
    assert report["summary"]["duplicateClusterCount"] == 1
    assert report["summary"]["duplicateJobCount"] == 3
    assert report["summary"]["suggestedRemovalCount"] == 2


def test_science_reporter_production_scope_excludes_the_offline_third_mirror():
    jobs = _science_reporter_jobs()
    jobs[2]["status"] = "OFFLINE"

    report = auditPublishedJobs(jobs, generatedAt="2026-10-16T12:00:00+08:00")

    assert report["scope"]["inputCount"] == 3
    assert report["scope"]["publishedCount"] == 2
    assert _member_groups(report) == {
        frozenset({"2105272031346470914", "2105272313354694658"}),
    }
    assert "2107807146739941377" not in _all_member_ids(report)


def _dalian_legal_jobs(count: int = 17) -> list[dict]:
    urls = cycle(DALIAN_APPLY_VARIANTS)
    jobs = []
    for index in range(count):
        legal_name = "大连银行股份有限公司" if index % 3 == 0 else "大连银行"
        created_day = 29 + index % 2
        deadline_day = 29 + index % 2
        jobs.append(
            _job(
                f"legal-{index:02d}",
                company=legal_name,
                position="通才计划-法律合规方向",
                apply_url=next(urls),
                source_url=f"https://university-{index}.example/recruitment/{index}",
                city=None if index % 5 == 0 else "大连",
                department="总行公司银行部（投资银行部）、特殊资产经营部、资产保全部、法律合规部",
                major="法学等相关专业",
                deadline=f"2026-10-{deadline_day:02d}",
                created_at=f"2026-09-{created_day:02d}T08:00:00",
            )
        )
    return jobs


def test_dalian_bank_legal_track_seventeen_mirrors_form_one_cluster():
    report = auditPublishedJobs(
        _dalian_legal_jobs(),
        generatedAt="2026-10-16T12:00:00+08:00",
    )

    assert _member_groups(report) == {
        frozenset(f"legal-{index:02d}" for index in range(17)),
    }
    assert report["summary"]["duplicateClusterCount"] == 1
    assert report["summary"]["duplicateJobCount"] == 17
    assert report["summary"]["suggestedRemovalCount"] == 16
    assert report["clusters"][0]["confidence"] == "HIGH"


@pytest.mark.parametrize("missing_field", ["department", "reqMajor"])
def test_structured_cross_platform_mirror_requires_department_and_major(missing_field: str):
    first = _job(
        "structured-a",
        company="大连银行股份有限公司",
        apply_url="https://bankofdl.zhaopin.com/",
        source_url="https://university-a.example/recruitment/a",
    )
    second = _job(
        "structured-b",
        company="大连银行",
        apply_url="https://dlbank.hotjob.cn/",
        source_url="https://university-b.example/recruitment/b",
    )
    second[missing_field] = None

    assert auditPublishedJobs([first, second])["clusters"] == []


def test_generic_url_does_not_count_recruit_family_or_deadline_as_substantive_fields():
    jobs = [
        _job(
            identifier,
            source_url=f"https://university-{identifier}.example/recruitment",
            city=None,
            department="法律合规部",
            major=None,
            education=None,
        )
        for identifier in ("thin-a", "thin-b")
    ]

    assert auditPublishedJobs(jobs)["clusters"] == []


def test_generic_url_requires_an_explicit_shared_year_or_season():
    jobs = [
        _job(
            identifier,
            source_url=f"https://university-{identifier}.example/recruitment",
            year=None,
        )
        for identifier in ("cycle-a", "cycle-b")
    ]

    assert auditPublishedJobs(jobs)["clusters"] == []


@pytest.mark.parametrize(
    ("first_position", "second_position"),
    [
        ("图文记者", "文字记者"),
        ("C++开发工程师", "C#开发工程师"),
    ],
)
def test_same_application_type_id_does_not_merge_different_positions(
    first_position: str,
    second_position: str,
):
    jobs = [
        _job(
            "role-a",
            company="中国科学报社",
            position=first_position,
            apply_url=SCIENCENET_APPLY,
        ),
        _job(
            "role-b",
            company="中国科学报社",
            position=second_position,
            apply_url=SCIENCENET_APPLY,
        ),
    ]

    assert auditPublishedJobs(jobs)["clusters"] == []


@pytest.mark.parametrize(
    ("first_other", "second_other"),
    [
        (
            "在线投递：https://tenant.zhiye.com/Campus；职位ID：HC001",
            "在线投递：https://tenant.zhiye.com/Campus；职位ID：HC002",
        ),
        (
            "职位链接：https://careers.example.com/jobs/111111",
            "职位链接：https://careers.example.com/jobs/222222",
        ),
    ],
)
def test_explicit_different_job_ids_are_never_merged(first_other: str, second_other: str):
    jobs = [
        _job("job-id-a", position="软件工程师", req_other=first_other),
        _job("job-id-b", position="软件工程师", req_other=second_other),
    ]

    assert auditPublishedJobs(jobs)["clusters"] == []


def test_spring_and_autumn_campaigns_are_never_merged():
    jobs = [
        _job("spring", job_desc="2027届春招通才计划"),
        _job("autumn", job_desc="2027届秋招通才计划"),
    ]

    assert auditPublishedJobs(jobs)["clusters"] == []


@pytest.mark.parametrize(
    ("field", "first_value", "second_value"),
    [
        ("workCity", "北京", "上海"),
        ("department", "法律合规部", "金融市场部"),
        ("salaryDisplay", "15-20万/年", "30-40万/年"),
        ("reqMajor", "法学", "计算机科学"),
        ("reqEduLevel", "UNDERGRADUATE", "DOCTORAL"),
    ],
)
def test_mutually_exclusive_hard_evidence_is_never_merged(
    field: str,
    first_value: str,
    second_value: str,
):
    first = _job("conflict-a")
    second = _job("conflict-b")
    first[field] = first_value
    second[field] = second_value

    assert auditPublishedJobs([first, second])["clusters"] == []


@pytest.mark.parametrize(
    ("field", "first_value", "second_value"),
    [
        ("workCity", "北京", "上海"),
        ("department", "法律合规部", "金融市场部"),
        ("salaryDisplay", "15-20万/年", "30-40万/年"),
        ("reqMajor", "法学", "计算机科学"),
        ("reqEduLevel", "UNDERGRADUATE", "DOCTORAL"),
    ],
)
def test_missing_hard_evidence_cannot_bridge_conflicting_jobs(
    field: str,
    first_value: str,
    second_value: str,
):
    first = _job("bridge-a")
    missing = _job("bridge-missing")
    second = _job("bridge-b")
    first[field] = first_value
    missing[field] = None
    second[field] = second_value

    for jobs in ([first, missing, second], [second, missing, first]):
        groups = _member_groups(auditPublishedJobs(deepcopy(jobs)))
        assert not any(len(group) == 3 for group in groups)
        assert not any({"bridge-a", "bridge-b"} <= group for group in groups)


def test_four_generalist_tracks_remain_four_separate_duplicate_clusters():
    tracks = (
        ("法律合规方向", "法律合规部", "法学等相关专业"),
        ("科技金融方向", "信息科技部", "计算机、数学等相关专业"),
        ("公司金融/资产管理方向", "公司银行部", "金融学、经济学等相关专业"),
        ("综合职能方向", "总行办公室", "不限专业"),
    )
    jobs = []
    expected_groups = set()
    for track_index, (track, department, major) in enumerate(tracks):
        identifiers = set()
        urls = cycle(DALIAN_APPLY_VARIANTS)
        for mirror_index in range(17):
            identifier = f"track-{track_index}-{mirror_index:02d}"
            identifiers.add(identifier)
            jobs.append(
                _job(
                    identifier,
                    company=("大连银行股份有限公司" if mirror_index % 2 else "大连银行"),
                    position=f"通才计划-{track}",
                    apply_url=next(urls),
                    department=department,
                    major=major,
                    city=None if mirror_index % 5 == 0 else "大连",
                    source_url=(f"https://university-{mirror_index}.example/generalist/{track_index}"),
                )
            )
        expected_groups.add(frozenset(identifiers))

    report = auditPublishedJobs(jobs, generatedAt="2026-10-16T12:00:00+08:00")

    assert _member_groups(report) == expected_groups
    assert report["summary"]["duplicateClusterCount"] == 4
    assert report["summary"]["duplicateJobCount"] == 68
    assert report["summary"]["suggestedRemovalCount"] == 64
