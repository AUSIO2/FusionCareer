"""Read-only, high-confidence duplicate audit for published job records.

The online write path deliberately remains in :mod:`job_record_dedup`.  This
module is an offline/read-only reviewer: it accepts already fetched rows,
filters them to ``PUBLISHED`` and emits a JSON-serialisable report.  It never
updates a row or calls the backend.

Clustering mirrors ``JobDuplicateIndex``'s safety model.  A new row needs one
high-confidence anchor inside a cluster, and it must be campaign-compatible
with *every* cluster member (complete-link).  Consequently a sparse row may
join an otherwise consistent cluster, but it cannot bridge two conflicting
jobs.
"""

from __future__ import annotations

import hashlib
import json
import re
from collections.abc import Iterable
from dataclasses import dataclass
from datetime import date, datetime
from pathlib import Path
from typing import Any
from urllib.parse import urlsplit
from zoneinfo import ZoneInfo

from .job_record_dedup import (
    JobIdentity,
    _campaignSpecificAtsUrl,
    _dedupOrderKey,
    _jobSpecificApplicationUrl,
    applicationUrls,
    canonicalUrl,
    companyAliases,
    normalizeText,
    truthyFlag,
)
from .region_codes import provinceIdentityKey

REPORT_SCHEMA_VERSION = "published-job-duplicate-audit/v1"

_LEGAL_FORM_SUFFIXES = (
    "集团股份有限公司",
    "集团有限责任公司",
    "集团有限公司",
    "股份有限公司",
    "有限责任公司",
    "股份公司",
    "有限公司",
    "责任公司",
    "总公司",
    "公司",
)
_WEAK_COMPANY_BASE_STOPWORDS = {
    "公司",
    "集团",
    "企业",
    "银行",
    "科技",
    "传媒",
    "中心",
    "医院",
    "大学",
    "学院",
}
_TRAILING_URL_CTA = re.compile(
    r"(?:[/|｜:：\-—_\s]*(?:"
    r"在线投递|点击投递|立即投递|投递简历|点击申请|立即申请|申请职位|在线申请|"
    r"网申入口|投递入口|申请入口|报名入口|网申链接|投递链接|申请链接|报名链接"
    r"))+$",
    re.IGNORECASE,
)
_MIRROR_URL = re.compile(
    r"https?://[^\s<>\[\]{}\"'，。；、）)]+|"
    r"(?<![/@A-Z0-9_-])(?:[A-Z0-9-]+\.)+[A-Z]{2,63}(?:/[^\s<>\[\]{}\"'，。；、）)]*)?",
    re.IGNORECASE,
)
_MIRROR_EMAIL = re.compile(
    r"(?<![A-Z0-9_.+-])[A-Z0-9._%+-]{1,64}@[A-Z0-9.-]{1,253}\.[A-Z]{2,63}",
    re.IGNORECASE,
)
_MIRROR_NON_WORD = re.compile(r"[^0-9a-z\u4e00-\u9fff+#.]+", re.IGNORECASE)

_CONFLICT_SCALARS = (
    "departmentKey",
    "recruitFamily",
    "headcountKey",
    "headcountDisplayKey",
    "salaryMinKey",
    "salaryMaxKey",
    "salaryDisplayKey",
    "workModeKey",
    "workLocationKey",
    "workStartDate",
    "workEndDate",
    "workDaysPerWeekKey",
    "workDurationTypeKey",
    "workPeriodTypeKey",
)
_CONFLICT_LABELS = {
    "jobUrls": "jobUrls",
    "externalJobIds": "externalJobIds",
    "years": "campaignYears",
    "scopeYears": "academicScopes",
    "seasons": "campaignSeasons",
    "cities": "cities",
    "departmentKey": "department",
    "recruitFamily": "recruitFamily",
    "headcountKey": "headcount",
    "headcountDisplayKey": "headcountDisplay",
    "salaryMinKey": "salaryMin",
    "salaryMaxKey": "salaryMax",
    "salaryDisplayKey": "salaryDisplay",
    "workModeKey": "workMode",
    "majorKeys": "majors",
    "educationKeys": "education",
    "eligibilityKeys": "eligibility",
    "workLocationKey": "workLocation",
    "workStartDate": "workStartDate",
    "workEndDate": "workEndDate",
    "workDaysPerWeekKey": "workDaysPerWeek",
    "workDurationTypeKey": "workDurationType",
    "workPeriodTypeKey": "workPeriodType",
    "workProvinceKey": "workProvince",
    "deadline": "deadline",
}


def _published(readStatus: Any) -> bool:
    value = getattr(readStatus, "name", readStatus)
    return value in {1, "1", "PUBLISHED"}


def sanitizeApplicationUrl(readValue: Any) -> str:
    """Canonicalise an application URL and remove glued-on Chinese CTA text.

    Some source pages expose strings such as ``bank.example.com在线投递`` or
    ``bank.example.com/在线投递``.  Treating the CTA as a hostname/path creates
    false URL differences.  Only a small terminal allow-list is stripped; real
    path/query identifiers are preserved.
    """

    value = str(readValue or "").strip().rstrip(".,;!?，。；！？、）)]}")
    if not value:
        return ""
    previous = None
    while previous != value:
        previous = value
        value = value.rstrip("/")
        value = _TRAILING_URL_CTA.sub("", value).rstrip()
    return canonicalUrl(value)


def legalCompanyBaseNames(readName: Any) -> frozenset[str]:
    """Return conservative weak company names with legal suffixes removed.

    The result is intentionally a *weak* identity and is never sufficient on
    its own.  It is used only beside a shared application route or a strict
    cross-platform mirror fingerprint.
    """

    values: set[str] = set()
    for alias in companyAliases(readName):
        if alias.startswith("company:"):
            continue
        base = alias
        for suffix in _LEGAL_FORM_SUFFIXES:
            if base.endswith(suffix) and len(base) > len(suffix):
                base = base[: -len(suffix)]
                break
        if len(base) >= 4 and base not in _WEAK_COMPANY_BASE_STOPWORDS:
            values.add(base)
    return frozenset(values)


def _mirrorText(readValue: Any) -> str:
    text = str(readValue or "")
    text = _MIRROR_URL.sub(" ", text)
    text = _MIRROR_EMAIL.sub(" ", text)
    text = _TRAILING_URL_CTA.sub("", text)
    return _MIRROR_NON_WORD.sub("", normalizeText(text))


def _provinceKey(readJob: dict[str, Any]) -> str:
    return provinceIdentityKey(readJob)


def _jsonValue(readValue: Any) -> Any:
    if isinstance(readValue, (date, datetime)):
        return readValue.isoformat()
    if isinstance(readValue, (set, frozenset, tuple)):
        return [_jsonValue(value) for value in sorted(readValue, key=str)]
    if isinstance(readValue, list):
        return [_jsonValue(value) for value in readValue]
    if isinstance(readValue, dict):
        return {str(key): _jsonValue(value) for key, value in sorted(readValue.items())}
    value = getattr(readValue, "name", readValue)
    return value


def _hashPayload(readKind: str, readPayload: Any) -> str:
    encoded = json.dumps(
        [readKind, _jsonValue(readPayload)],
        ensure_ascii=False,
        sort_keys=True,
        separators=(",", ":"),
    ).encode("utf-8")
    return f"{readKind}:{hashlib.sha256(encoded).hexdigest()}"


def _structuredFingerprintFields(readIdentity: JobIdentity) -> dict[str, Any]:
    salary = (
        readIdentity.salaryMinKey,
        readIdentity.salaryMaxKey,
        readIdentity.salaryDisplayKey,
    )
    fields: dict[str, Any] = {
        "years": readIdentity.years,
        "seasons": readIdentity.seasons,
        "cities": readIdentity.cities,
        "department": readIdentity.departmentKey,
        "recruitFamily": readIdentity.recruitFamily,
        "salary": salary if any(salary) else (),
        "majors": readIdentity.majorKeys,
        "education": readIdentity.educationKeys,
        "eligibility": readIdentity.eligibilityKeys,
        "workMode": readIdentity.workModeKey,
        "workProvince": _provinceKey(readIdentity.job),
        "workLocation": readIdentity.workLocationKey,
    }
    return {key: value for key, value in fields.items() if value}


def strictMirrorFingerprint(readJob: dict[str, Any]) -> frozenset[str]:
    """Return strict, source-independent fingerprints for a job record.

    A long exact content fingerprint is emitted for sufficiently rich body
    text.  The structured fingerprint has a deliberately fixed minimum:
    explicit campaign year, department, major and education must all be
    present.  Optional or generic fields cannot be combined into an accidental
    cross-platform bridge.
    """

    identity = JobIdentity.fromJob(readJob)
    if not identity.positionKey:
        return frozenset()

    fingerprints: set[str] = set()
    textParts = tuple(_mirrorText(readJob.get(field)) for field in ("jobDesc", "reqSkills", "reqOther"))
    populatedText = [value for value in textParts if value]
    if sum(len(value) for value in populatedText) >= 120 and (
        len(populatedText) >= 2 or max(map(len, populatedText), default=0) >= 240
    ):
        fingerprints.add(_hashPayload("content", (identity.positionKey, textParts)))

    if identity.years and identity.departmentKey and identity.majorKeys and identity.educationKeys:
        payload = (
            identity.positionKey,
            ("years", identity.years),
            ("department", identity.departmentKey),
            ("majors", identity.majorKeys),
            ("education", identity.educationKeys),
        )
        fingerprints.add(_hashPayload("structured", payload))
    return frozenset(fingerprints)


def _sourceHost(readJob: dict[str, Any]) -> str:
    url = canonicalUrl(readJob.get("sourceUrl"))
    if not url:
        return ""
    return urlsplit("https://" + url).hostname or ""


def _sanitizedApplicationUrls(readJob: dict[str, Any]) -> frozenset[str]:
    return frozenset(value for raw in applicationUrls(readJob) if (value := sanitizeApplicationUrl(raw)))


def _companyMatch(first: _AuditRow, second: _AuditRow) -> str:
    if first.identity.aliases & second.identity.aliases:
        return "STRONG_ALIAS"
    if first.legalBases & second.legalBases:
        return "LEGAL_BASE"
    return ""


def _valuePair(first: Any, second: Any) -> dict[str, Any]:
    return {"left": _jsonValue(first), "right": _jsonValue(second)}


def _hardConflicts(firstRow: _AuditRow, secondRow: _AuditRow) -> dict[str, dict[str, Any]]:
    """Explain every known conflict that prevents a lossless merge."""

    first = firstRow.identity
    second = secondRow.identity
    conflicts: dict[str, dict[str, Any]] = {}

    firstJobUrls = frozenset(url for url in firstRow.urls if _jobSpecificApplicationUrl(url))
    secondJobUrls = frozenset(url for url in secondRow.urls if _jobSpecificApplicationUrl(url))
    if firstJobUrls and secondJobUrls and firstJobUrls != secondJobUrls:
        conflicts[_CONFLICT_LABELS["jobUrls"]] = _valuePair(firstJobUrls, secondJobUrls)

    if first.scopeYears.isdisjoint(second.scopeYears):
        conflicts[_CONFLICT_LABELS["scopeYears"]] = _valuePair(
            first.scopeYears,
            second.scopeYears,
        )

    for field in ("externalJobIds", "years", "seasons"):
        left = getattr(first, field)
        right = getattr(second, field)
        if left and right and left != right:
            conflicts[_CONFLICT_LABELS[field]] = _valuePair(left, right)

    # A single city versus a superset is evidence enrichment.  Disjoint or
    # partially-overlapping non-nested sets describe different job footprints.
    if (
        first.cities
        and second.cities
        and not (first.cities.issubset(second.cities) or second.cities.issubset(first.cities))
    ):
        conflicts[_CONFLICT_LABELS["cities"]] = _valuePair(first.cities, second.cities)

    for field in _CONFLICT_SCALARS:
        left = getattr(first, field)
        right = getattr(second, field)
        if left and right and left != right:
            conflicts[_CONFLICT_LABELS[field]] = _valuePair(left, right)

    firstProvince = _provinceKey(first.job)
    secondProvince = _provinceKey(second.job)
    if firstProvince and secondProvince and firstProvince != secondProvince:
        conflicts[_CONFLICT_LABELS["workProvinceKey"]] = _valuePair(
            firstProvince,
            secondProvince,
        )

    for field in ("majorKeys", "educationKeys"):
        left = getattr(first, field)
        right = getattr(second, field)
        if left and right and left != right:
            conflicts[_CONFLICT_LABELS[field]] = _valuePair(left, right)

    if (
        first.eligibilityKeys
        and second.eligibilityKeys
        and (
            first.eligibilityKeys.isdisjoint(second.eligibilityKeys)
            or ("FRESH" in first.eligibilityKeys and "NON_FRESH" in second.eligibilityKeys)
            or ("NON_FRESH" in first.eligibilityKeys and "FRESH" in second.eligibilityKeys)
        )
    ):
        conflicts[_CONFLICT_LABELS["eligibilityKeys"]] = _valuePair(
            first.eligibilityKeys,
            second.eligibilityKeys,
        )

    if first.deadline and second.deadline and abs((first.deadline - second.deadline).days) > 183:
        conflicts[_CONFLICT_LABELS["deadline"]] = _valuePair(first.deadline, second.deadline)

    return conflicts


def _sharedStableFields(first: JobIdentity, second: JobIdentity) -> dict[str, Any]:
    values: dict[str, Any] = {}

    def same(name: str, left: Any, right: Any) -> None:
        if left and right and left == right:
            values[name] = _jsonValue(left)

    same("campaignYears", first.years, second.years)
    same("campaignSeasons", first.seasons, second.seasons)
    if first.cities and second.cities:
        sharedCities = first.cities & second.cities
        if sharedCities:
            values["cities"] = _jsonValue(sharedCities)
    same("department", first.departmentKey, second.departmentKey)
    same("recruitFamily", first.recruitFamily, second.recruitFamily)
    firstHeadcount = (first.headcountKey, first.headcountDisplayKey)
    secondHeadcount = (second.headcountKey, second.headcountDisplayKey)
    if any(firstHeadcount) and firstHeadcount == secondHeadcount:
        values["headcount"] = _jsonValue(firstHeadcount)
    firstSalary = (first.salaryMinKey, first.salaryMaxKey, first.salaryDisplayKey)
    secondSalary = (second.salaryMinKey, second.salaryMaxKey, second.salaryDisplayKey)
    if any(firstSalary) and firstSalary == secondSalary:
        values["salary"] = _jsonValue(firstSalary)
    same("majors", first.majorKeys, second.majorKeys)
    same("education", first.educationKeys, second.educationKeys)
    same("eligibility", first.eligibilityKeys, second.eligibilityKeys)
    same("workMode", first.workModeKey, second.workModeKey)
    same(
        "workProvince",
        _provinceKey(first.job),
        _provinceKey(second.job),
    )
    same("workLocation", first.workLocationKey, second.workLocationKey)
    firstDates = (first.workStartDate, first.workEndDate)
    secondDates = (second.workStartDate, second.workEndDate)
    if any(firstDates) and firstDates == secondDates:
        values["workDates"] = _jsonValue(firstDates)
    same("deadline", first.deadline, second.deadline)

    sharedEmails = first.emails & second.emails
    if sharedEmails:
        values["applicationEmails"] = _jsonValue(sharedEmails)
    sharedIds = first.externalJobIds & second.externalJobIds
    if sharedIds:
        values["externalJobIds"] = _jsonValue(sharedIds)
    return values


def _sharedSubstantiveFields(first: JobIdentity, second: JobIdentity) -> dict[str, Any]:
    """Evidence allowed to satisfy the generic-URL two-field threshold."""

    stable = _sharedStableFields(first, second)
    allowed = {
        "department",
        "majors",
        "education",
        "cities",
        "salary",
        "workMode",
        "workDates",
        "headcount",
    }
    return {key: value for key, value in stable.items() if key in allowed}


@dataclass(frozen=True)
class _AuditRow:
    sequence: int
    job: dict[str, Any]
    identity: JobIdentity
    urls: frozenset[str]
    legalBases: frozenset[str]
    mirrorFingerprints: frozenset[str]
    sourceHost: str
    rowId: str

    @classmethod
    def fromJob(cls, sequence: int, readJob: dict[str, Any]) -> _AuditRow:
        identifier = readJob.get("id")
        rowId = str(identifier) if identifier not in (None, "") else f"row:{sequence:06d}"
        return cls(
            sequence=sequence,
            job=readJob,
            identity=JobIdentity.fromJob(readJob),
            urls=_sanitizedApplicationUrls(readJob),
            legalBases=legalCompanyBaseNames(readJob.get("companyName")),
            mirrorFingerprints=strictMirrorFingerprint(readJob),
            sourceHost=_sourceHost(readJob),
            rowId=rowId,
        )


def _anchorEvidence(first: _AuditRow, second: _AuditRow) -> dict[str, Any] | None:
    if not first.identity.positionKey or first.identity.positionKey != second.identity.positionKey:
        return None
    companyMatch = _companyMatch(first, second)
    if not companyMatch:
        return None

    reasons: set[str] = set()
    sharedUrls = first.urls & second.urls
    stable = _sharedStableFields(first.identity, second.identity)
    substantive = _sharedSubstantiveFields(first.identity, second.identity)
    mirror = first.mirrorFingerprints & second.mirrorFingerprints

    firstSource = first.identity.exactKey[0]
    secondSource = second.identity.exactKey[0]
    if firstSource and firstSource == secondSource:
        reasons.add("SAME_SOURCE_COMPANY_POSITION")

    jobSpecificUrls = frozenset(url for url in sharedUrls if _jobSpecificApplicationUrl(url))
    genericUrls = sharedUrls - jobSpecificUrls
    if jobSpecificUrls:
        reasons.add("SAME_JOB_APPLICATION_URL")
    sameExplicitCycle = bool(first.identity.years & second.identity.years) or bool(
        first.identity.seasons and second.identity.seasons and first.identity.seasons == second.identity.seasons
    )
    qualifiedGenericUrl = bool(genericUrls) and sameExplicitCycle and len(substantive) >= 2
    if qualifiedGenericUrl and first.identity.emails & second.identity.emails:
        reasons.add("SAME_CAMPAIGN_URL_EMAIL")
    if (
        qualifiedGenericUrl
        and any(_campaignSpecificAtsUrl(url) for url in genericUrls)
        and (
            bool(first.identity.years & second.identity.years) or bool(first.identity.seasons & second.identity.seasons)
        )
    ):
        reasons.add("SAME_ATS_CAMPAIGN_URL_CYCLE")
    if qualifiedGenericUrl:
        reasons.add("SAME_GENERIC_APPLICATION_URL_STABLE_FIELDS")
    if mirror and first.sourceHost and second.sourceHost and first.sourceHost != second.sourceHost:
        reasons.add("STRICT_CROSS_PLATFORM_MIRROR")

    if not reasons:
        return None
    return {
        "reasonCodes": sorted(reasons),
        "companyMatch": companyMatch,
        "sharedApplicationUrls": sorted(sharedUrls),
        "sharedStableFields": stable,
        "sharedSubstantiveFields": substantive,
        "sharedMirrorFingerprints": sorted(mirror),
    }


def _keeperReferenceCount(readJob: dict[str, Any]) -> int:
    count = 0
    for field in (
        "referenceCount",
        "applicationCount",
        "jobQuestionCount",
        "questionnaireAnswerCount",
        "aiMessageCount",
        "userChangeItemCount",
    ):
        try:
            count += max(0, int(readJob.get(field) or 0))
        except (TypeError, ValueError):
            continue
    return count


def _keeperOrder(readRow: _AuditRow) -> tuple[Any, ...]:
    job = readRow.job
    identity = readRow.identity
    specificity = len(_structuredFingerprintFields(identity)) + sum(
        bool(value)
        for value in (
            identity.jobUrls,
            identity.externalJobIds,
            identity.workStartDate,
            identity.workEndDate,
            identity.deadline,
        )
    )
    textLength = sum(len(str(job.get(field) or "")) for field in ("jobDesc", "reqSkills", "reqOther"))
    deadlineOrdinal = identity.deadline.toordinal() if identity.deadline else 0
    return (
        -int(_keeperReferenceCount(job) > 0),
        -_keeperReferenceCount(job),
        -int(truthyFlag(job.get("recommended"))),
        -specificity,
        -textLength,
        -deadlineOrdinal,
        _dedupOrderKey(job),
        readRow.sequence,
    )


def _memberSummary(readRow: _AuditRow) -> dict[str, Any]:
    job = readRow.job
    return {
        "id": readRow.rowId,
        "status": _jsonValue(job.get("status")),
        "companyName": job.get("companyName"),
        "positionName": job.get("positionName"),
        "sourceUrl": job.get("sourceUrl"),
        "applicationUrls": sorted(readRow.urls),
        "externalJobIds": sorted(readRow.identity.externalJobIds),
        "campaignYears": sorted(readRow.identity.years),
        "campaignSeasons": sorted(readRow.identity.seasons),
        "cities": sorted(readRow.identity.cities),
        "department": job.get("department"),
        "salary": {
            "min": _jsonValue(job.get("salaryMin")),
            "max": _jsonValue(job.get("salaryMax")),
            "display": _jsonValue(job.get("salaryDisplay")),
        },
        "major": job.get("reqMajor"),
        "education": sorted(readRow.identity.educationKeys),
        "deadline": _jsonValue(readRow.identity.deadline),
        "referenceCount": _keeperReferenceCount(job),
    }


def _fieldSnapshot(readRow: _AuditRow) -> dict[str, Any]:
    identity = readRow.identity
    salary = [identity.salaryMinKey, identity.salaryMaxKey, identity.salaryDisplayKey]
    return {
        "applicationUrls": sorted(readRow.urls),
        "externalJobIds": sorted(identity.externalJobIds),
        "campaignYears": sorted(identity.years),
        "campaignSeasons": sorted(identity.seasons),
        "cities": sorted(identity.cities),
        "department": identity.departmentKey,
        "recruitFamily": identity.recruitFamily,
        "salary": salary if any(salary) else [],
        "majors": sorted(identity.majorKeys),
        "education": sorted(identity.educationKeys),
        "eligibility": sorted(identity.eligibilityKeys),
        "workMode": identity.workModeKey,
        "workProvince": _provinceKey(identity.job),
        "workLocation": identity.workLocationKey,
        "deadline": _jsonValue(identity.deadline),
    }


def _clusterFieldNotes(readRows: list[_AuditRow]) -> dict[str, Any]:
    snapshots = {row.rowId: _fieldSnapshot(row) for row in readRows}
    fields = sorted({field for snapshot in snapshots.values() for field in snapshot})
    variations: dict[str, Any] = {}
    missing: dict[str, list[str]] = {}
    for field in fields:
        populated = {
            json.dumps(snapshot[field], ensure_ascii=False, sort_keys=True): snapshot[field]
            for snapshot in snapshots.values()
            if snapshot[field] not in (None, "", [], {})
        }
        if len(populated) > 1:
            variations[field] = [populated[key] for key in sorted(populated)]
        absent = [rowId for rowId, snapshot in snapshots.items() if snapshot[field] in (None, "", [], {})]
        if absent:
            missing[field] = sorted(absent)
    return {"hard": {}, "variations": variations, "missing": missing}


def _clusterId(readRows: list[_AuditRow]) -> str:
    digest = hashlib.sha256("\n".join(sorted(row.rowId for row in readRows)).encode("utf-8")).hexdigest()
    return f"duplicate:{digest[:16]}"


def auditPublishedJobs(
    readJobs: Iterable[dict[str, Any]],
    *,
    generatedAt: str | datetime | None = None,
) -> dict[str, Any]:
    """Audit published jobs and return a deterministic JSON-compatible report."""

    jobs = list(readJobs)
    published = [job for job in jobs if isinstance(job, dict) and _published(job.get("status"))]
    rows = [_AuditRow.fromJob(index, job) for index, job in enumerate(published)]
    ordered = sorted(rows, key=_keeperOrder)

    clusters: list[list[_AuditRow]] = []
    clusterEdges: list[list[dict[str, Any]]] = []
    excluded: list[dict[str, Any]] = []
    excludedKeys: set[tuple[str, str, tuple[str, ...]]] = set()

    for incoming in ordered:
        selected: tuple[int, _AuditRow, dict[str, Any]] | None = None
        for clusterIndex, members in enumerate(clusters):
            anchor = next(
                (
                    (member, evidence)
                    for member in members
                    if (evidence := _anchorEvidence(member, incoming)) is not None
                ),
                None,
            )
            if anchor is None:
                continue

            clusterConflicts = [
                (member, conflicts) for member in members if (conflicts := _hardConflicts(member, incoming))
            ]
            if clusterConflicts:
                # One blocker proves the complete-link rejection without making
                # a large cluster's audit artifact grow quadratically.
                member, conflicts = clusterConflicts[0]
                directAnchor = _anchorEvidence(member, incoming)
                reasonCodes = tuple(directAnchor["reasonCodes"] if directAnchor else ["CLUSTER_COMPLETE_LINK"])
                key = (member.rowId, incoming.rowId, reasonCodes)
                if key not in excludedKeys:
                    excludedKeys.add(key)
                    excluded.append(
                        {
                            "leftId": member.rowId,
                            "rightId": incoming.rowId,
                            "anchorReasonCodes": list(reasonCodes),
                            "conflicts": conflicts,
                        }
                    )
                continue
            selected = (clusterIndex, anchor[0], anchor[1])
            break

        if selected is None:
            clusters.append([incoming])
            clusterEdges.append([])
            continue

        clusterIndex, anchorMember, anchorEvidence = selected
        clusters[clusterIndex].append(incoming)
        clusterEdges[clusterIndex].append(
            {
                "leftId": anchorMember.rowId,
                "rightId": incoming.rowId,
                **anchorEvidence,
            }
        )

    duplicateClusters: list[dict[str, Any]] = []
    for members, edges in zip(clusters, clusterEdges, strict=True):
        if len(members) < 2:
            continue
        keeper = min(members, key=_keeperOrder)
        reasons = sorted({reason for edge in edges for reason in edge["reasonCodes"]})
        urlMembers: dict[str, list[str]] = {}
        for member in members:
            for url in member.urls:
                urlMembers.setdefault(url, []).append(member.rowId)
        sharedUrlGroups = [
            {"url": url, "memberIds": sorted(memberIds)}
            for url, memberIds in sorted(urlMembers.items())
            if len(memberIds) >= 2
        ]
        duplicateClusters.append(
            {
                "clusterId": _clusterId(members),
                "confidence": ("REVIEW" if reasons == ["SAME_GENERIC_APPLICATION_URL_STABLE_FIELDS"] else "HIGH"),
                "reasonCodes": reasons,
                "keeperId": keeper.rowId,
                "keeperReason": {
                    "referenceCount": _keeperReferenceCount(keeper.job),
                    "recommended": truthyFlag(keeper.job.get("recommended")),
                    "policy": "references,recommended,evidence,text,deadline,stable-id",
                },
                "memberIds": sorted(member.rowId for member in members),
                "members": [_memberSummary(member) for member in sorted(members, key=_keeperOrder)],
                "evidence": {
                    "pairEvidence": sorted(
                        edges,
                        key=lambda edge: (edge["leftId"], edge["rightId"], edge["reasonCodes"]),
                    ),
                    "sharedApplicationUrlGroups": sharedUrlGroups,
                    "legalCompanyBases": sorted(set().union(*(member.legalBases for member in members))),
                },
                "conflicts": _clusterFieldNotes(members),
            }
        )

    duplicateClusters.sort(key=lambda cluster: (cluster["keeperId"], cluster["clusterId"]))
    duplicateJobCount = sum(len(cluster["memberIds"]) for cluster in duplicateClusters)
    highConfidence = [cluster for cluster in duplicateClusters if cluster["confidence"] == "HIGH"]
    reviewRequired = [cluster for cluster in duplicateClusters if cluster["confidence"] == "REVIEW"]
    if generatedAt is None:
        generated = datetime.now(ZoneInfo("Asia/Shanghai")).isoformat(timespec="seconds")
    elif isinstance(generatedAt, datetime):
        generated = generatedAt.isoformat()
    else:
        generated = str(generatedAt)

    return {
        "schemaVersion": REPORT_SCHEMA_VERSION,
        "generatedAt": generated,
        "scope": {
            "status": "PUBLISHED",
            "inputCount": len(jobs),
            "publishedCount": len(published),
        },
        "summary": {
            "duplicateClusterCount": len(duplicateClusters),
            "duplicateJobCount": duplicateJobCount,
            "suggestedRemovalCount": sum(len(cluster["memberIds"]) - 1 for cluster in duplicateClusters),
            "highConfidenceClusterCount": len(highConfidence),
            "highConfidenceJobCount": sum(len(cluster["memberIds"]) for cluster in highConfidence),
            "highConfidenceSuggestedRemovalCount": sum(len(cluster["memberIds"]) - 1 for cluster in highConfidence),
            "reviewClusterCount": len(reviewRequired),
            "reviewJobCount": sum(len(cluster["memberIds"]) for cluster in reviewRequired),
            "reviewSuggestedRemovalCount": sum(len(cluster["memberIds"]) - 1 for cluster in reviewRequired),
        },
        "clusters": duplicateClusters,
        "excludedConflicts": sorted(
            excluded,
            key=lambda item: (item["leftId"], item["rightId"], item["anchorReasonCodes"]),
        ),
    }


def writePublishedJobAuditReport(
    readJobs: Iterable[dict[str, Any]],
    writePath: str | Path,
    *,
    generatedAt: str | datetime | None = None,
) -> dict[str, Any]:
    """Write an audit JSON artifact; no backend or database state is changed."""

    report = auditPublishedJobs(readJobs, generatedAt=generatedAt)
    path = Path(writePath)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return report


__all__ = [
    "REPORT_SCHEMA_VERSION",
    "auditPublishedJobs",
    "legalCompanyBaseNames",
    "sanitizeApplicationUrl",
    "strictMirrorFingerprint",
    "writePublishedJobAuditReport",
]
