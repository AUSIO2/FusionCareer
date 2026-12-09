from app.algorithms.region_codes import (
    cityCodeForName,
    cityIdentityKeys,
    normalizeCityCodes,
    normalizeCityName,
    normalizeJobRegions,
    normalizeProvinceCode,
    normalizeProvinceName,
    provinceCodeForName,
    provinceIdentityKey,
)


def test_province_aliases_and_codes_share_one_identity() -> None:
    assert provinceCodeForName("辽宁") == "210000"
    assert provinceCodeForName("辽宁省") == "210000"
    assert normalizeProvinceName("辽宁") == "辽宁"
    assert normalizeProvinceCode("２１００００") == "210000"
    assert provinceIdentityKey({"workProvince": "辽宁"}) == "code:210000"
    assert provinceIdentityKey({"workProvince": "辽宁省"}) == "code:210000"


def test_municipalities_are_both_province_and_city() -> None:
    assert provinceCodeForName("北京") == "110000"
    assert cityCodeForName("北京市", "北京") == "110100"
    assert normalizeCityName("北京", "110000") == "北京"


def test_city_resolution_honors_province_context() -> None:
    assert cityCodeForName("沈阳") == "210100"
    assert cityCodeForName("沈阳市", "辽宁省") == "210100"
    assert cityCodeForName("沈阳", "广东省") == ""
    assert cityCodeForName("210100", "440000") == ""


def test_autonomous_prefectures_use_safe_short_names_and_province_context() -> None:
    assert cityCodeForName("恩施", "湖北") == "422800"
    assert normalizeCityName("恩施土家族苗族自治州", "湖北") == "恩施"
    assert cityCodeForName("海南") == ""
    assert cityCodeForName("海南", "青海") == "632500"
    assert cityCodeForName("海南", "海南省") == ""


def test_normalize_city_codes_accepts_lists_json_and_separators() -> None:
    assert normalizeCityCodes(["110000", "310000", "110000", "not-a-code"]) == (
        "110100",
        "310100",
    )
    assert normalizeCityCodes('["110000", "310100"]') == ("110100", "310100")
    assert normalizeCityCodes("110000、310100") == ("110100", "310100")


def test_normalize_job_regions_mutates_in_place_and_adds_codes() -> None:
    job: dict[str, object] = {
        "workProvince": "辽宁",
        "workCity": "沈阳",
    }

    result = normalizeJobRegions(job)

    assert result is job
    assert job == {
        "workProvince": "辽宁",
        "provinceCode": "210000",
        "workCity": "沈阳",
        "workCities": ["沈阳"],
        "cityCodes": ["210100"],
    }


def test_valid_explicit_codes_override_stale_display_names() -> None:
    job: dict[str, object] = {
        "provinceCode": "110000",
        "workProvince": "上海",
        "cityCodes": ["110100"],
        "workCity": "上海",
        "workCities": ["上海"],
    }

    normalizeJobRegions(job)

    assert job["workProvince"] == "北京"
    assert job["workCities"] == ["北京"]
    assert job["workCity"] == "北京"


def test_explicit_city_codes_never_absorb_partially_matching_stale_names() -> None:
    job: dict[str, object] = {
        "cityCodes": ["110100"],
        "workCities": ["北京", "上海"],
    }

    normalizeJobRegions(job)

    assert job["cityCodes"] == ["110100"]
    assert job["workCities"] == ["北京"]


def test_multiple_city_names_keep_order_and_infer_common_province() -> None:
    job: dict[str, object] = {"workCities": ["沈阳", "大连", "沈阳市"]}

    normalizeJobRegions(job)

    assert job["cityCodes"] == ["210100", "210200"]
    assert job["workCities"] == ["沈阳", "大连"]
    assert job["workCity"] == "沈阳"
    assert job["provinceCode"] == "210000"
    assert job["workProvince"] == "辽宁"


def test_cross_province_city_list_does_not_fabricate_one_province() -> None:
    job: dict[str, object] = {"workCities": ["北京", "上海"]}

    normalizeJobRegions(job)

    assert job["cityCodes"] == ["110100", "310100"]
    assert "provinceCode" not in job
    assert "workProvince" not in job


def test_nationwide_and_overseas_are_names_not_fake_codes() -> None:
    nationwide: dict[str, object] = {"workProvince": "全国", "workCity": "全国"}
    overseas: dict[str, object] = {"workProvince": "海外", "workCities": ["海外"]}

    normalizeJobRegions(nationwide)
    normalizeJobRegions(overseas)

    assert "provinceCode" not in nationwide
    assert "cityCodes" not in nationwide
    assert provinceIdentityKey(nationwide) == "name:全国"
    assert cityIdentityKeys(nationwide) == frozenset({"name:全国"})
    assert "provinceCode" not in overseas
    assert "cityCodes" not in overseas
    assert provinceIdentityKey(overseas) == "name:海外"
    assert cityIdentityKeys(overseas) == frozenset({"name:海外"})


def test_city_identity_prefers_explicit_valid_codes() -> None:
    job = {
        "provinceCode": "110000",
        "workProvince": "上海",
        "cityCodes": ["110100", "310100"],
        "workCities": ["广州"],
    }

    assert provinceIdentityKey(job) == "code:110000"
    assert cityIdentityKeys(job) == frozenset({"code:110100", "code:310100"})


def test_unknown_names_have_stable_name_identity() -> None:
    job = {"workProvince": "火星省", "workCity": "一号基地"}

    assert normalizeProvinceName("火星省") == "火星省"
    assert normalizeCityName("一号基地") == "一号基地"
    assert provinceIdentityKey(job) == "name:火星省"
    assert cityIdentityKeys(job) == frozenset({"name:一号基地"})


def test_invalid_codes_warn_and_fall_back_to_unambiguous_names() -> None:
    job: dict[str, object] = {
        "provinceCode": "999999",
        "workProvince": "辽宁",
        "cityCodes": ["888888"],
        "workCity": "沈阳",
    }
    warnings: list[str] = []

    normalizeJobRegions(job, warnings)

    assert job["provinceCode"] == "210000"
    assert job["cityCodes"] == ["210100"]
    assert len(warnings) == 2
    assert "999999" in warnings[0]
    assert "888888" in warnings[1]
