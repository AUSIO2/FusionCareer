"""Offline province/prefecture identities for job-region normalization.

The registry is intentionally limited to the product's province and city
fields.  It uses the bundled 2023 GB/T 2260-style snapshot and never invents
codes for product concepts such as ``全国`` or ``海外``.  A code is only
returned when a name has exactly one match (optionally within a province).

The data snapshot is maintained in ``data/gbt2260-prefecture-2023.csv``.  Its
header records the source and snapshot date; it is not sourced from the npm
``@province-city-china/data`` package.
"""

from __future__ import annotations

import csv
import json
import re
import unicodedata
from collections import defaultdict
from collections.abc import Iterable, Mapping, MutableMapping
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path
from typing import Any

_DATA_PATH = Path(__file__).with_name("data") / "gbt2260-prefecture-2023.csv"
_SIX_DIGIT_CODE = re.compile(r"^\d{6}$")
_CITY_SEPARATOR = re.compile(r"[、,，;；/|]+")
_WHITESPACE = re.compile(r"\s+")
_NATIONAL_COVERAGE = re.compile(
    r"^全国(?:(?:\d+(?:多|余)?个?)|多个)?(?:主要)?(?:城市|地区)"
)
_NON_WORD = re.compile(r"[^\w]+", re.UNICODE)
_PROVINCE_SUFFIXES = (
    "维吾尔自治区",
    "壮族自治区",
    "回族自治区",
    "特别行政区",
    "自治区",
    "省",
    "市",
)
_CITY_SUFFIXES = ("自治州", "自治县", "地区", "林区", "盟", "市", "县")
_ETHNIC_GROUP = (
    r"(?:蒙古族?|回族|藏族|维吾尔族|苗族|彝族|壮族|布依族|侗族|白族|土家族|"
    r"哈尼族|傣族|傈僳族|佤族|拉祜族|纳西族|瑶族|景颇族|柯尔克孜族?|"
    r"朝鲜族|羌族|哈萨克族?|黎族|水族|仫佬族|毛南族|仡佬族|锡伯族|"
    r"阿昌族|普米族|怒族|德昂族|独龙族|裕固族|保安族)"
)
_AUTONOMOUS_REGION = re.compile(rf"^(.+?)(?:{_ETHNIC_GROUP})+自治(?:州|县)$")
_NON_ADMINISTRATIVE_NAMES = frozenset(
    {
        "不限",
        "不限地点",
        "地点不限",
        "全国",
        "全国各地",
        "全国城市",
        "多地",
        "海外",
        "境外",
        "国外",
        "全球",
        "远程",
        "线上",
        "待定",
        "暂无",
        "无",
    }
)
_NON_ADMINISTRATIVE_KEYS = frozenset(_WHITESPACE.sub("", value).casefold() for value in _NON_ADMINISTRATIVE_NAMES)
_MUNICIPALITY_CITY_CODES = {
    "110000": "110100",
    "120000": "120100",
    "310000": "310100",
    "500000": "500100",
}


@dataclass(frozen=True, slots=True)
class _Region:
    code: str
    provinceCode: str
    name: str
    aliases: tuple[str, ...]


@dataclass(frozen=True, slots=True)
class _Registry:
    provincesByCode: Mapping[str, _Region]
    citiesByCode: Mapping[str, _Region]
    provincesByAlias: Mapping[str, tuple[_Region, ...]]
    citiesByAlias: Mapping[str, tuple[_Region, ...]]


def _text(readValue: Any) -> str:
    if readValue is None:
        return ""
    return _WHITESPACE.sub(" ", unicodedata.normalize("NFKC", str(readValue)).strip())


def _aliasKey(readValue: Any) -> str:
    return _WHITESPACE.sub("", _text(readValue)).casefold()


def _conceptName(readValue: Any) -> str:
    readText = _text(readValue)
    readToken = _NON_WORD.sub("", readText).casefold()
    if (
        readToken == "全国"
        or readToken.startswith(("全国各地", "全国范围"))
        or _NATIONAL_COVERAGE.search(readToken)
        or (
            readToken.startswith("全国")
            and "总部" not in readToken[2:]
            and any(cue in readToken[2:] for cue in ("就近", "自由选择", "含港澳台", "统一安排"))
        )
    ):
        return "全国"
    return readText


def _stripSuffix(readName: str, readSuffixes: tuple[str, ...]) -> str:
    readAutonomous = _AUTONOMOUS_REGION.fullmatch(readName)
    if readAutonomous:
        return readAutonomous.group(1)
    for readSuffix in readSuffixes:
        if readName.endswith(readSuffix) and len(readName) > len(readSuffix):
            return readName[: -len(readSuffix)]
    return readName


def _aliases(readName: str, readExtraAliases: str, readSuffixes: tuple[str, ...]) -> tuple[str, ...]:
    createAliases = [readName, _stripSuffix(readName, readSuffixes)]
    createAliases.extend(readExtraAliases.split("|") if readExtraAliases else ())
    return tuple(dict.fromkeys(alias for alias in map(_text, createAliases) if alias))


@lru_cache(maxsize=1)
def _registry() -> _Registry:
    createProvinces: dict[str, _Region] = {}
    createCities: dict[str, _Region] = {}
    createProvinceAliases: defaultdict[str, list[_Region]] = defaultdict(list)
    createCityAliases: defaultdict[str, list[_Region]] = defaultdict(list)

    with _DATA_PATH.open(encoding="utf-8", newline="") as readFile:
        readRows = csv.DictReader(line for line in readFile if not line.startswith("#"))
        for readRow in readRows:
            readLevel = _text(readRow.get("level"))
            readCode = _text(readRow.get("code"))
            readProvinceCode = _text(readRow.get("province_code"))
            readName = _text(readRow.get("canonical_name"))
            if readLevel not in {"P", "C"}:
                raise RuntimeError(f"行政区层级无效: {readLevel!r}")
            if not _SIX_DIGIT_CODE.fullmatch(readCode) or not _SIX_DIGIT_CODE.fullmatch(readProvinceCode):
                raise RuntimeError(f"行政区代码无效: {readCode!r}/{readProvinceCode!r}")
            if not readName:
                raise RuntimeError(f"行政区名称为空: {readCode}")
            if readLevel == "P" and readCode != readProvinceCode:
                raise RuntimeError(f"省级代码的父代码不一致: {readCode}/{readProvinceCode}")

            readAliases = _aliases(
                readName,
                _text(readRow.get("aliases")),
                _PROVINCE_SUFFIXES if readLevel == "P" else _CITY_SUFFIXES,
            )
            createRegion = _Region(readCode, readProvinceCode, readName, readAliases)
            updateByCode = createProvinces if readLevel == "P" else createCities
            updateByAlias = createProvinceAliases if readLevel == "P" else createCityAliases
            if readCode in updateByCode:
                raise RuntimeError(f"行政区代码重复: {readCode}")
            updateByCode[readCode] = createRegion
            for readAlias in readAliases:
                updateByAlias[_aliasKey(readAlias)].append(createRegion)

    for readCity in createCities.values():
        if readCity.provinceCode not in createProvinces:
            raise RuntimeError(f"城市缺少省级父节点: {readCity.code}")
    if len(createProvinces) < 31 or len(createCities) < 300:
        raise RuntimeError("行政区代码数据不完整")

    return _Registry(
        provincesByCode=createProvinces,
        citiesByCode=createCities,
        provincesByAlias={key: tuple(value) for key, value in createProvinceAliases.items()},
        citiesByAlias={key: tuple(value) for key, value in createCityAliases.items()},
    )


def _cleanCode(readValue: Any) -> str:
    if isinstance(readValue, bool) or readValue is None:
        return ""
    return _text(readValue)


def _rawValues(readValue: Any) -> list[Any]:
    if readValue is None:
        return []
    if isinstance(readValue, str):
        readText = _text(readValue)
        if not readText:
            return []
        if readText.startswith("["):
            try:
                readJson = json.loads(readText)
            except (TypeError, ValueError, json.JSONDecodeError):
                readJson = None
            if isinstance(readJson, list):
                return list(readJson)
        return [part for part in _CITY_SEPARATOR.split(readText) if _text(part)]
    if isinstance(readValue, Iterable) and not isinstance(readValue, (bytes, bytearray, Mapping)):
        return list(readValue)
    return [readValue]


def _nameValues(readValue: Any) -> list[str]:
    return [readText for item in _rawValues(readValue) if (readText := _text(item))]


def _uniqueRegion(
    readCandidates: tuple[_Region, ...] | None,
    readProvinceCode: str = "",
) -> _Region | None:
    if not readCandidates:
        return None
    createCandidates = list(dict.fromkeys(readCandidates))
    if readProvinceCode:
        createCandidates = [region for region in createCandidates if region.provinceCode == readProvinceCode]
    return createCandidates[0] if len(createCandidates) == 1 else None


def normalizeProvinceCode(readValue: Any) -> str:
    """Return a known six-digit province code, otherwise an empty string."""

    readCode = _cleanCode(readValue)
    return readCode if readCode in _registry().provincesByCode else ""


def normalizeCityCodes(readValue: Any) -> tuple[str, ...]:
    """Validate and de-duplicate one or more city-level codes in input order."""

    createCodes: list[str] = []
    for readItem in _rawValues(readValue):
        readCode = _cleanCode(readItem)
        readCode = _MUNICIPALITY_CITY_CODES.get(readCode, readCode)
        if readCode in _registry().citiesByCode and readCode not in createCodes:
            createCodes.append(readCode)
    return tuple(createCodes)


def provinceCodeForName(readValue: Any) -> str:
    """Resolve a province display name only when its alias is unambiguous."""

    readCode = normalizeProvinceCode(readValue)
    if readCode:
        return readCode
    if _aliasKey(readValue) in _NON_ADMINISTRATIVE_KEYS:
        return ""
    readRegion = _uniqueRegion(_registry().provincesByAlias.get(_aliasKey(readValue)))
    return readRegion.code if readRegion else ""


def cityCodeForName(readValue: Any, provinceCode: Any = "") -> str:
    """Resolve one city, using province context to reject ambiguity/conflicts."""

    readCode = _cleanCode(readValue)
    readProvinceCode = normalizeProvinceCode(provinceCode) or provinceCodeForName(provinceCode)
    readCode = _MUNICIPALITY_CITY_CODES.get(readCode, readCode)
    if readCode in _registry().citiesByCode:
        readRegion = _registry().citiesByCode[readCode]
        return readCode if not readProvinceCode or readRegion.provinceCode == readProvinceCode else ""
    if _aliasKey(readValue) in _NON_ADMINISTRATIVE_KEYS:
        return ""
    readAlias = _aliasKey(readValue)
    readRegion = _uniqueRegion(_registry().citiesByAlias.get(readAlias), readProvinceCode)
    if readRegion and not readProvinceCode:
        # ``海南`` can mean Hainan Province or Hainan Prefecture in Qinghai.
        # Without province context, only allow a province/city homonym when the
        # city belongs to that same province (for example 北京 or 吉林).
        readProvince = _uniqueRegion(_registry().provincesByAlias.get(readAlias))
        if readProvince and readRegion.provinceCode != readProvince.code:
            return ""
    return readRegion.code if readRegion else ""


def normalizeProvinceName(readValue: Any) -> str:
    """Return the registry display name when known, preserving unknown concepts."""

    readCode = normalizeProvinceCode(readValue) or provinceCodeForName(readValue)
    if not readCode:
        return _conceptName(readValue)
    readRegion = _registry().provincesByCode[readCode]
    return min(readRegion.aliases, key=lambda value: (len(value), readRegion.aliases.index(value)))


def normalizeCityName(readValue: Any, provinceCode: Any = "") -> str:
    """Return the registry display name when known, preserving unknown concepts."""

    readCode = cityCodeForName(readValue, provinceCode)
    if not readCode:
        return _conceptName(readValue)
    readRegion = _registry().citiesByCode[readCode]
    return min(readRegion.aliases, key=lambda value: (len(value), readRegion.aliases.index(value)))


def _jobProvinceCode(readJob: Mapping[str, Any]) -> str:
    return normalizeProvinceCode(readJob.get("provinceCode")) or provinceCodeForName(readJob.get("workProvince"))


def _jobCityNames(readJob: Mapping[str, Any]) -> list[str]:
    readCities = _nameValues(readJob.get("workCities"))
    return readCities if readCities else _nameValues(readJob.get("workCity"))


def _nameIdentity(readName: Any) -> str:
    readKey = _aliasKey(readName)
    return f"name:{readKey}" if readKey else ""


def provinceIdentityKey(readJob: Mapping[str, Any]) -> str:
    """Return ``code:<GB/T>`` when resolvable, otherwise ``name:<text>``."""

    readCode = _jobProvinceCode(readJob)
    if readCode:
        return f"code:{readCode}"
    return _nameIdentity(normalizeProvinceName(readJob.get("workProvince")))


def cityIdentityKeys(readJob: Mapping[str, Any]) -> frozenset[str]:
    """Return stable city identities; valid explicit codes take precedence."""

    readCodes = normalizeCityCodes(readJob.get("cityCodes"))
    if readCodes:
        return frozenset(f"code:{readCode}" for readCode in readCodes)

    readProvinceCode = _jobProvinceCode(readJob)
    createKeys: set[str] = set()
    for readName in _jobCityNames(readJob):
        readCode = cityCodeForName(readName, readProvinceCode)
        createKeys.add(f"code:{readCode}" if readCode else _nameIdentity(normalizeCityName(readName, readProvinceCode)))
    createKeys.discard("")
    return frozenset(createKeys)


def _warn(updateWarnings: list[str] | None, readMessage: str) -> None:
    if updateWarnings is not None:
        updateWarnings.append(readMessage)


def normalizeJobRegions(
    updateJob: MutableMapping[str, Any],
    warnings: list[str] | None = None,
) -> MutableMapping[str, Any]:
    """Normalize job province/city fields in place and return the same mapping.

    A valid explicit code is authoritative over a display name.  When codes are
    absent, names are resolved only through unique registry aliases.  Unknown
    display concepts remain untouched and receive no fabricated code.
    """

    readRawProvinceCode = updateJob.get("provinceCode")
    readProvinceCode = normalizeProvinceCode(readRawProvinceCode)
    if _text(readRawProvinceCode) and not readProvinceCode:
        _warn(warnings, f"未知省级行政区代码: {_text(readRawProvinceCode)}")
    if not readProvinceCode:
        readProvinceCode = provinceCodeForName(updateJob.get("workProvince"))
    if readProvinceCode:
        updateJob["provinceCode"] = readProvinceCode
        updateJob["workProvince"] = normalizeProvinceName(readProvinceCode)
    else:
        updateJob.pop("provinceCode", None)
        if _text(updateJob.get("workProvince")):
            updateJob["workProvince"] = normalizeProvinceName(updateJob.get("workProvince"))

    readRawCityCodes = _rawValues(updateJob.get("cityCodes"))
    readCityCodes = list(normalizeCityCodes(readRawCityCodes))
    for readRawCode in readRawCityCodes:
        readCode = _cleanCode(readRawCode)
        readCode = _MUNICIPALITY_CITY_CODES.get(readCode, readCode)
        if readCode and readCode not in _registry().citiesByCode:
            _warn(warnings, f"未知城市行政区代码: {readCode}")

    readCityNames = _jobCityNames(updateJob)
    if not readCityCodes:
        for readName in readCityNames:
            readCode = cityCodeForName(readName, readProvinceCode)
            if readCode and readCode not in readCityCodes:
                readCityCodes.append(readCode)

    if readCityCodes:
        for readCode in readCityCodes:
            readParentCode = _registry().citiesByCode[readCode].provinceCode
            if readProvinceCode and readParentCode != readProvinceCode:
                _warn(warnings, f"城市代码 {readCode} 与省级代码 {readProvinceCode} 不一致")
        updateJob["cityCodes"] = readCityCodes
    else:
        updateJob.pop("cityCodes", None)

    if readRawCityCodes and readCityCodes:
        # Code-bearing payloads use canonical display names; stale text cannot
        # override an explicit identity.
        createCityNames = [normalizeCityName(readCode) for readCode in readCityCodes]
    else:
        createCityNames = []
        for readName in readCityNames:
            readNormalizedName = normalizeCityName(readName, readProvinceCode)
            if readNormalizedName and readNormalizedName not in createCityNames:
                createCityNames.append(readNormalizedName)

    if createCityNames:
        updateJob["workCities"] = createCityNames
        # Java persists the scalar compatibility field as the first ordered
        # city.  Keep the complete ordered footprint exclusively in workCities.
        updateJob["workCity"] = createCityNames[0]
    else:
        updateJob.pop("workCities", None)
        if _text(updateJob.get("workCity")):
            updateJob["workCity"] = _conceptName(updateJob.get("workCity"))

    if not readProvinceCode and not _text(updateJob.get("workProvince")) and readCityCodes:
        readParentCodes = {_registry().citiesByCode[readCode].provinceCode for readCode in readCityCodes}
        if len(readParentCodes) == 1:
            readProvinceCode = next(iter(readParentCodes))
            updateJob["provinceCode"] = readProvinceCode
            updateJob["workProvince"] = normalizeProvinceName(readProvinceCode)

    return updateJob


__all__ = [
    "cityCodeForName",
    "cityIdentityKeys",
    "normalizeCityCodes",
    "normalizeCityName",
    "normalizeJobRegions",
    "normalizeProvinceCode",
    "normalizeProvinceName",
    "provinceCodeForName",
    "provinceIdentityKey",
]
