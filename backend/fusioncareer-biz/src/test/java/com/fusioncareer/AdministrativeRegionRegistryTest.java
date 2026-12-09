package com.fusioncareer;

import com.fusioncareer.util.AdministrativeRegionRegistry;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdministrativeRegionRegistryTest {

    private final AdministrativeRegionRegistry regions = new AdministrativeRegionRegistry();

    @Test
    void resolveCanonicalCodesAndCommonDisplayAliasesOffline() {
        assertThat(regions.provinces()).hasSize(34);
        assertThat(regions.cities()).hasSizeGreaterThan(350);
        assertThat(regions.resolveProvince("辽宁")).get()
                .extracting(AdministrativeRegionRegistry.Region::code)
                .isEqualTo("210000");
        assertThat(regions.resolveProvince("辽宁省")).get()
                .extracting(AdministrativeRegionRegistry.Region::code)
                .isEqualTo("210000");
        assertThat(regions.resolveProvince("广西")).get()
                .extracting(AdministrativeRegionRegistry.Region::code)
                .isEqualTo("450000");
        assertThat(regions.resolveCity("北京", null)).get()
                .extracting(AdministrativeRegionRegistry.Region::code)
                .isEqualTo("110100");
        assertThat(regions.resolveCity("沈阳市", "210000")).get()
                .extracting(AdministrativeRegionRegistry.Region::code)
                .isEqualTo("210100");
        assertThat(regions.resolveCity("朝阳", "110000")).isEmpty();
        assertThat(regions.resolveCity("朝阳", "210000")).get()
                .extracting(AdministrativeRegionRegistry.Region::code)
                .isEqualTo("211300");
        assertThat(regions.resolveCity("全国", null)).isEmpty();
        assertThat(regions.resolveCity("海外", null)).isEmpty();
        assertThat(regions.resolveCity("未知", null)).isEmpty();
    }

    @Test
    void rejectMalformedOrOrphanedSnapshotRows() {
        String readInvalid = """
                level,code,province_code,canonical_name,aliases
                P,210000,210000,辽宁省,辽宁
                C,220100,220000,长春市,长春
                """;
        assertThatThrownBy(() -> new AdministrativeRegionRegistry(
                new ByteArrayInputStream(readInvalid.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("城市缺少省级父节点");
    }
}
