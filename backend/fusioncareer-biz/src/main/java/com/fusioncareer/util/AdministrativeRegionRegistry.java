package com.fusioncareer.util;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Offline administrative-region registry used by job writes and filters.
 *
 * <p>The bundled snapshot deliberately stops at the product's city level:
 * provinces, prefecture-level divisions, and province-administered county-level
 * cities. No request depends on a remote address service. Display values remain
 * separate from codes so existing user-facing wording is preserved.</p>
 */
@Component
public class AdministrativeRegionRegistry {

    public static final String DATA_RESOURCE = "region/gbt2260-prefecture-2023.csv";
    private static final Pattern SIX_DIGIT_CODE = Pattern.compile("\\d{6}");
    private static final List<String> PROVINCE_SUFFIXES = List.of(
            "维吾尔自治区", "壮族自治区", "回族自治区", "特别行政区", "自治区", "省", "市");
    private static final List<String> CITY_SUFFIXES = List.of("自治州", "地区", "盟", "市");

    private final Map<String, Region> provincesByCode;
    private final Map<String, Region> citiesByCode;
    private final Map<String, List<Region>> provincesByAlias;
    private final Map<String, List<Region>> citiesByAlias;
    private final Map<String, Set<String>> aliasesByProvinceCode;
    private final Map<String, Set<String>> aliasesByCityCode;

    public AdministrativeRegionRegistry() {
        this(openBundledData());
    }

    /** Visible for deterministic tests and future snapshot validation tooling. */
    public AdministrativeRegionRegistry(InputStream readData) {
        if (readData == null) {
            throw new IllegalStateException("行政区代码数据不存在: " + DATA_RESOURCE);
        }
        Map<String, Region> createProvinces = new LinkedHashMap<>();
        Map<String, Region> createCities = new LinkedHashMap<>();
        Map<String, List<Region>> createProvinceAliases = new LinkedHashMap<>();
        Map<String, List<Region>> createCityAliases = new LinkedHashMap<>();
        Map<String, Set<String>> createAliasesByProvince = new LinkedHashMap<>();
        Map<String, Set<String>> createAliasesByCity = new LinkedHashMap<>();
        try (BufferedReader readRows = new BufferedReader(
                new InputStreamReader(readData, StandardCharsets.UTF_8))) {
            int readLineNumber = 0;
            for (String readLine; (readLine = readRows.readLine()) != null; ) {
                readLineNumber++;
                if (!StringUtils.hasText(readLine) || readLine.startsWith("#")
                        || readLine.startsWith("level,")) {
                    continue;
                }
                String[] readColumns = readLine.split(",", -1);
                if (readColumns.length != 5) {
                    throw invalidRow(readLineNumber, "列数不是 5");
                }
                RegionLevel readLevel = switch (readColumns[0]) {
                    case "P" -> RegionLevel.PROVINCE;
                    case "C" -> RegionLevel.CITY;
                    default -> throw invalidRow(readLineNumber, "未知层级");
                };
                String readCode = cleanCode(readColumns[1]);
                String readProvinceCode = cleanCode(readColumns[2]);
                String readName = readColumns[3].trim();
                if (!SIX_DIGIT_CODE.matcher(readCode).matches()
                        || !SIX_DIGIT_CODE.matcher(readProvinceCode).matches()
                        || !StringUtils.hasText(readName)) {
                    throw invalidRow(readLineNumber, "代码或名称无效");
                }
                if (readLevel == RegionLevel.PROVINCE && !readCode.equals(readProvinceCode)) {
                    throw invalidRow(readLineNumber, "省级代码与父代码不一致");
                }
                Region createRegion = new Region(readCode, readProvinceCode, readName, readLevel);
                Map<String, Region> updateCodeMap = readLevel == RegionLevel.PROVINCE
                        ? createProvinces : createCities;
                if (updateCodeMap.putIfAbsent(readCode, createRegion) != null) {
                    throw invalidRow(readLineNumber, "代码重复: " + readCode);
                }

                LinkedHashSet<String> createAliases = new LinkedHashSet<>();
                createAliases.add(readName);
                createAliases.add(stripSuffix(readName,
                        readLevel == RegionLevel.PROVINCE ? PROVINCE_SUFFIXES : CITY_SUFFIXES));
                if (StringUtils.hasText(readColumns[4])) {
                    for (String readAlias : readColumns[4].split("\\|")) {
                        if (StringUtils.hasText(readAlias)) {
                            createAliases.add(readAlias.trim());
                        }
                    }
                }
                createAliases.removeIf(readAlias -> !StringUtils.hasText(readAlias));
                Map<String, List<Region>> updateAliasMap = readLevel == RegionLevel.PROVINCE
                        ? createProvinceAliases : createCityAliases;
                Map<String, Set<String>> updateReverseMap = readLevel == RegionLevel.PROVINCE
                        ? createAliasesByProvince : createAliasesByCity;
                updateReverseMap.put(readCode,
                        Collections.unmodifiableSet(new LinkedHashSet<>(createAliases)));
                for (String readAlias : createAliases) {
                    updateAliasMap.computeIfAbsent(aliasKey(readAlias), ignored -> new ArrayList<>())
                            .add(createRegion);
                }
            }
        } catch (IOException readError) {
            throw new IllegalStateException("读取行政区代码数据失败", readError);
        }
        for (Region readCity : createCities.values()) {
            if (!createProvinces.containsKey(readCity.provinceCode())) {
                throw new IllegalStateException("城市缺少省级父节点: " + readCity.code());
            }
        }
        provincesByCode = Map.copyOf(createProvinces);
        citiesByCode = Map.copyOf(createCities);
        provincesByAlias = immutableAliasMap(createProvinceAliases);
        citiesByAlias = immutableAliasMap(createCityAliases);
        aliasesByProvinceCode = Map.copyOf(createAliasesByProvince);
        aliasesByCityCode = Map.copyOf(createAliasesByCity);
    }

    public Optional<Region> province(String readCode) {
        return Optional.ofNullable(provincesByCode.get(cleanCode(readCode)));
    }

    public Optional<Region> city(String readCode) {
        return Optional.ofNullable(citiesByCode.get(cleanCode(readCode)));
    }

    public Optional<Region> resolveProvince(String readName) {
        return unique(provincesByAlias.get(aliasKey(readName)), null);
    }

    public Optional<Region> resolveCity(String readName, String readProvinceCode) {
        return unique(citiesByAlias.get(aliasKey(readName)), cleanCode(readProvinceCode));
    }

    public Set<String> provinceAliases(String readCode) {
        return aliasesByProvinceCode.getOrDefault(cleanCode(readCode), Set.of());
    }

    public Set<String> cityAliases(String readCode) {
        return aliasesByCityCode.getOrDefault(cleanCode(readCode), Set.of());
    }

    public Collection<Region> provinces() {
        return provincesByCode.values();
    }

    public Collection<Region> cities() {
        return citiesByCode.values();
    }

    public static String cleanCode(String readCode) {
        return readCode == null ? "" : Normalizer.normalize(
                readCode.trim(), Normalizer.Form.NFKC);
    }

    private Optional<Region> unique(List<Region> readCandidates, String readProvinceCode) {
        if (readCandidates == null || readCandidates.isEmpty()) {
            return Optional.empty();
        }
        List<Region> readFiltered = readCandidates.stream()
                .filter(readRegion -> !StringUtils.hasText(readProvinceCode)
                        || readRegion.provinceCode().equals(readProvinceCode))
                .distinct().toList();
        return readFiltered.size() == 1 ? Optional.of(readFiltered.get(0)) : Optional.empty();
    }

    private static Map<String, List<Region>> immutableAliasMap(
            Map<String, List<Region>> readSource) {
        Map<String, List<Region>> createResult = new LinkedHashMap<>();
        readSource.forEach((readAlias, readRegions) ->
                createResult.put(readAlias, List.copyOf(readRegions)));
        return Map.copyOf(createResult);
    }

    private static InputStream openBundledData() {
        return AdministrativeRegionRegistry.class.getClassLoader()
                .getResourceAsStream(DATA_RESOURCE);
    }

    private static String stripSuffix(String readName, List<String> readSuffixes) {
        for (String readSuffix : readSuffixes) {
            if (readName.endsWith(readSuffix) && readName.length() > readSuffix.length()) {
                return readName.substring(0, readName.length() - readSuffix.length());
            }
        }
        return readName;
    }

    private static String aliasKey(String readName) {
        if (!StringUtils.hasText(readName)) {
            return "";
        }
        return Normalizer.normalize(readName.trim(), Normalizer.Form.NFKC)
                .replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private static IllegalStateException invalidRow(int readLine, String readReason) {
        return new IllegalStateException("行政区代码数据第 " + readLine + " 行无效: " + readReason);
    }

    public enum RegionLevel {
        PROVINCE,
        CITY
    }

    public record Region(String code, String provinceCode, String name, RegionLevel level) {
    }
}
