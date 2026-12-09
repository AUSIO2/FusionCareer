package com.fusioncareer;

import com.fusioncareer.dto.req.JobPostQueryRequest;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.enums.JobCategory;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.RecruitType;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.service.JobPostService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class JobPostRegionCodeTest {

    @Autowired
    private JobPostService jobs;

    @Test
    void inferCodesWithoutChangingProvidedDisplayNames() {
        JobPostRequest createJob = baseJob("region-infer");
        createJob.setWorkProvince("辽宁");
        createJob.setWorkCities(List.of("沈阳"));

        JobPostResponse readCreated = jobs.createJobPost(createJob);

        assertThat(readCreated.getWorkProvince()).isEqualTo("辽宁");
        assertThat(readCreated.getProvinceCode()).isEqualTo("210000");
        assertThat(readCreated.getWorkCities()).containsExactly("沈阳");
        assertThat(readCreated.getCityCodes()).containsExactly("210100");
        assertThat(jobs.getById(readCreated.getId()).getProvinceCode()).isEqualTo("210000");
        assertThat(jobs.getById(readCreated.getId()).getCityCodes()).containsExactly("210100");
    }

    @Test
    void acceptExplicitConsistentCodesAndFillMissingDisplays() {
        JobPostRequest createJob = baseJob("region-explicit");
        createJob.setProvinceCode("110000");
        createJob.setCityCodes(List.of("110100"));

        JobPostResponse readCreated = jobs.createJobPost(createJob);

        assertThat(readCreated.getWorkProvince()).isEqualTo("北京市");
        assertThat(readCreated.getWorkCities()).containsExactly("北京市");
        assertThat(readCreated.getProvinceCode()).isEqualTo("110000");
        assertThat(readCreated.getCityCodes()).containsExactly("110100");
    }

    @Test
    void rejectInvalidCodesDisplayMismatchAndHierarchyMismatch() {
        JobPostRequest readInvalidCode = baseJob("region-invalid-code");
        readInvalidCode.setProvinceCode("999999");
        assertValidation(readInvalidCode, "省级行政区代码无效");

        JobPostRequest readNameMismatch = baseJob("region-name-mismatch");
        readNameMismatch.setProvinceCode("210000");
        readNameMismatch.setWorkProvince("广东省");
        assertValidation(readNameMismatch, "省份代码与展示名不一致");

        JobPostRequest readHierarchyMismatch = baseJob("region-hierarchy-mismatch");
        readHierarchyMismatch.setProvinceCode("210000");
        readHierarchyMismatch.setCityCodes(List.of("440100"));
        assertValidation(readHierarchyMismatch, "城市代码不属于所选省份");
    }

    @Test
    void leaveNationwideOverseasAndUnknownLocationsUnencoded() {
        for (String readLocation : List.of("全国", "海外", "未知")) {
            JobPostRequest createJob = baseJob("region-special-" + readLocation);
            createJob.setWorkCities(List.of(readLocation));
            JobPostResponse readCreated = jobs.createJobPost(createJob);
            assertThat(readCreated.getWorkCities()).containsExactly(readLocation);
            assertThat(readCreated.getCityCodes()).isEmpty();
            assertThat(readCreated.getProvinceCode()).isNull();
        }
    }

    @Test
    void queryUsesCodesFirstAndFallsBackOnlyForLegacyRows() {
        JobPostResponse readCoded = jobs.createJobPost(jobAt("region-coded", "辽宁", "沈阳"));

        JobPostEntity createLegacy = legacyJob("region-legacy", "辽宁省", "沈阳市");
        jobs.save(createLegacy);
        JobPostEntity createCodedDifferentRegion = legacyJob(
                "region-coded-different", "辽宁", "沈阳");
        createCodedDifferentRegion.setProvinceCode("440000");
        createCodedDifferentRegion.setCityCodes(List.of("440100"));
        jobs.save(createCodedDifferentRegion);

        JobPostQueryRequest readByProvinceCode = new JobPostQueryRequest();
        readByProvinceCode.setProvinceCode("210000");
        readByProvinceCode.setSize(20);
        assertThat(jobs.listPublishedJobPosts(readByProvinceCode).getList())
                .extracting(JobPostResponse::getPositionName)
                .contains(readCoded.getPositionName(), createLegacy.getPositionName())
                .doesNotContain(createCodedDifferentRegion.getPositionName());

        JobPostQueryRequest readByCityCode = new JobPostQueryRequest();
        readByCityCode.setCityCode("210100");
        readByCityCode.setSize(20);
        assertThat(jobs.listPublishedJobPosts(readByCityCode).getList())
                .extracting(JobPostResponse::getPositionName)
                .contains(readCoded.getPositionName(), createLegacy.getPositionName())
                .doesNotContain(createCodedDifferentRegion.getPositionName());

        JobPostQueryRequest readByLegacyAlias = new JobPostQueryRequest();
        readByLegacyAlias.setWorkProvince("辽宁省");
        readByLegacyAlias.setWorkCity("沈阳市");
        readByLegacyAlias.setSize(20);
        assertThat(jobs.listPublishedJobPosts(readByLegacyAlias).getList())
                .extracting(JobPostResponse::getPositionName)
                .contains(readCoded.getPositionName(), createLegacy.getPositionName());
    }

    @Test
    void omitProvinceCodeForCrossProvinceCityLists() {
        JobPostRequest createJob = baseJob("region-cross-province");
        createJob.setWorkCities(List.of("北京", "天津"));

        JobPostResponse readCreated = jobs.createJobPost(createJob);

        assertThat(readCreated.getCityCodes()).containsExactly("110100", "120100");
        assertThat(readCreated.getProvinceCode()).isNull();
        assertThat(readCreated.getWorkProvince()).isNull();
    }

    @Test
    void validateAndPersistFinalRegionOnPartialAdministrativeUpdates() {
        JobPostResponse readCreated = jobs.createJobPost(
                jobAt("region-update", "辽宁", "沈阳"));

        JobPostRequest readCityOnly = new JobPostRequest();
        readCityOnly.setWorkCities(List.of("广州"));
        assertThatThrownBy(() -> jobs.updateJobPost(readCreated.getId(), readCityOnly))
                .isInstanceOfSatisfying(ServiceException.class,
                        readError -> assertThat(readError.getMessage())
                                .contains("城市代码不属于所选省份"));

        JobPostRequest updateRegion = new JobPostRequest();
        updateRegion.setWorkProvince("广东");
        updateRegion.setWorkCities(List.of("广州"));
        jobs.updateJobPost(readCreated.getId(), updateRegion);
        JobPostEntity readGuangzhou = jobs.getById(readCreated.getId());
        assertThat(readGuangzhou.getProvinceCode()).isEqualTo("440000");
        assertThat(readGuangzhou.getCityCodes()).containsExactly("440100");

        JobPostRequest updateOverseas = new JobPostRequest();
        updateOverseas.setWorkProvince("");
        updateOverseas.setWorkCities(List.of("海外"));
        jobs.updateJobPost(readCreated.getId(), updateOverseas);
        JobPostEntity readOverseas = jobs.getById(readCreated.getId());
        assertThat(readOverseas.getWorkProvince()).isNull();
        assertThat(readOverseas.getProvinceCode()).isNull();
        assertThat(readOverseas.getWorkCities()).containsExactly("海外");
        assertThat(readOverseas.getCityCodes()).isNull();
    }

    private JobPostRequest jobAt(String readName, String readProvince, String readCity) {
        JobPostRequest createJob = baseJob(readName);
        createJob.setWorkProvince(readProvince);
        createJob.setWorkCities(List.of(readCity));
        return createJob;
    }

    private JobPostRequest baseJob(String readName) {
        JobPostRequest createJob = new JobPostRequest();
        createJob.setCompanyName("region-company");
        createJob.setPositionName(readName);
        createJob.setJobCategory(JobCategory.ENTERPRISE);
        createJob.setRecruitType(RecruitType.CAMPUS_RECRUITMENT);
        createJob.setStatus(JobPostStatus.PUBLISHED);
        return createJob;
    }

    private JobPostEntity legacyJob(String readName, String readProvince, String readCity) {
        JobPostEntity createJob = new JobPostEntity();
        createJob.setCompanyName("legacy-region-company");
        createJob.setPositionName(readName);
        createJob.setJobCategory(JobCategory.ENTERPRISE);
        createJob.setRecruitType(RecruitType.CAMPUS_RECRUITMENT);
        createJob.setStatus(JobPostStatus.PUBLISHED);
        createJob.setRecommended(false);
        createJob.setWorkProvince(readProvince);
        createJob.setWorkCity(readCity);
        createJob.setWorkCities(List.of(readCity));
        return createJob;
    }

    private void assertValidation(JobPostRequest readRequest, String readMessage) {
        assertThatThrownBy(() -> jobs.createJobPost(readRequest))
                .isInstanceOfSatisfying(ServiceException.class, readError -> {
                    assertThat(readError.getCode()).isEqualTo(400);
                    assertThat(readError.getMessage()).contains(readMessage);
                });
    }
}
