package com.fusioncareer;

import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.config.JobCapabilitiesProperties;
import com.fusioncareer.controller.JobFavoriteController;
import com.fusioncareer.dto.res.JobFavoriteResponse;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.entity.JobFavoriteEntity;
import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.JobFavoriteMapper;
import com.fusioncareer.mapper.JobPostMapper;
import com.fusioncareer.service.JobFavoriteService;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.service.impl.JobFavoriteServiceImpl;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import jakarta.servlet.http.HttpServletResponse;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JobFavoriteTest {

    private static final long LONG_JOB_ID = 9_223_372_036_854_775_000L;

    @Mock
    private JobFavoriteMapper readFavoriteMapper;

    @Mock
    private JobPostService readJobService;

    @Mock
    private JobPostMapper readJobMapper;

    private JobFavoriteService manageFavorites;

    @BeforeEach
    void createService() {
        manageFavorites = new JobFavoriteServiceImpl(
                readFavoriteMapper, readJobMapper, readJobService);
    }

    @Test
    void saveFavorite() {
        JobPostEntity readJob = createJob(LONG_JOB_ID, JobPostStatus.PUBLISHED, "当前岗位", "当前单位");
        when(readJobMapper.selectOne(any())).thenReturn(readJob);
        when(readFavoriteMapper.loadFavoriteForUpdate(7L, LONG_JOB_ID))
                .thenReturn(null, createFavorite(
                        LONG_JOB_ID, "当前岗位", "当前单位",
                        LocalDateTime.of(2026, 10, 16, 9, 0)));

        manageFavorites.saveFavorite(7L, LONG_JOB_ID);
        manageFavorites.saveFavorite(7L, LONG_JOB_ID);

        ArgumentCaptor<JobFavoriteEntity> saveFavorites =
                ArgumentCaptor.forClass(JobFavoriteEntity.class);
        verify(readFavoriteMapper).saveFavorite(saveFavorites.capture());
        assertThat(saveFavorites.getAllValues()).allSatisfy(readFavorite -> {
            assertThat(readFavorite.getUserId()).isEqualTo(7L);
            assertThat(readFavorite.getJobPostId()).isEqualTo(LONG_JOB_ID);
            assertThat(readFavorite.getPositionNameSnapshot()).isEqualTo("当前岗位");
            assertThat(readFavorite.getCompanyNameSnapshot()).isEqualTo("当前单位");
        });
    }

    @Test
    void rejectHidden() {
        when(readJobMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> manageFavorites.saveFavorite(7L, 11L))
                .isInstanceOf(ServiceException.class)
                .hasMessage("岗位不存在或当前不可见");
        verify(readFavoriteMapper, never()).saveFavorite(any(JobFavoriteEntity.class));
    }

    @Test
    void deleteFavorite() {
        manageFavorites.deleteFavorite(7L, LONG_JOB_ID);
        manageFavorites.deleteFavorite(7L, LONG_JOB_ID);

        verify(readFavoriteMapper, times(2)).deleteFavorite(7L, LONG_JOB_ID);
    }

    @Test
    void loadTombstones() {
        JobFavoriteEntity readVisibleFavorite = createFavorite(
                LONG_JOB_ID, "旧岗位", "旧单位", LocalDateTime.of(2026, 10, 16, 9, 0));
        JobFavoriteEntity readHiddenFavorite = createFavorite(
                12L, "下线前岗位", "下线前单位", LocalDateTime.of(2026, 10, 15, 9, 0));
        JobFavoriteEntity readMissingFavorite = createFavorite(
                13L, "已删除岗位", "已删除单位", LocalDateTime.of(2026, 10, 14, 9, 0));
        JobFavoriteEntity readExpiredFavorite = createFavorite(
                14L, "截止前岗位", "截止前单位", LocalDateTime.of(2026, 10, 13, 9, 0));
        JobPostEntity readVisibleJob = createJob(
                LONG_JOB_ID, JobPostStatus.PUBLISHED, "新岗位", "新单位");
        JobPostEntity readHiddenJob = createJob(
                12L, JobPostStatus.OFFLINE, "不应泄露岗位", "不应泄露单位");
        JobPostEntity readExpiredJob = createJob(
                14L, JobPostStatus.PUBLISHED, "不应泄露截止岗位", "不应泄露截止单位");
        readExpiredJob.setApplicationDeadline(LocalDate.now().minusDays(1));
        when(readFavoriteMapper.countFavorites(7L)).thenReturn(4L);
        when(readFavoriteMapper.loadFavorites(7L, 0L, 20)).thenReturn(
                List.of(readVisibleFavorite, readHiddenFavorite,
                        readMissingFavorite, readExpiredFavorite));
        JobPostResponse readVisibleResponse = new JobPostResponse();
        readVisibleResponse.setId(readVisibleJob.getId());
        readVisibleResponse.setPositionName(readVisibleJob.getPositionName());
        readVisibleResponse.setCompanyName(readVisibleJob.getCompanyName());
        when(readJobService.listVisibleJobPostsByIds(List.of(LONG_JOB_ID, 12L, 13L, 14L)))
                .thenReturn(List.of(readVisibleResponse));

        PageResult<JobFavoriteResponse> readPage = manageFavorites.loadFavorites(7L, 1, 20);

        assertThat(readPage.getTotal()).isEqualTo(4);
        assertThat(readPage.getList()).containsExactly(
                new JobFavoriteResponse(Long.toString(LONG_JOB_ID),
                        LocalDateTime.of(2026, 10, 16, 9, 0), true,
                        "旧岗位", "旧单位", readVisibleResponse),
                new JobFavoriteResponse("12",
                        LocalDateTime.of(2026, 10, 15, 9, 0), false,
                        "下线前岗位", "下线前单位", null),
                new JobFavoriteResponse("13",
                        LocalDateTime.of(2026, 10, 14, 9, 0), false,
                        "已删除岗位", "已删除单位", null),
                new JobFavoriteResponse("14",
                        LocalDateTime.of(2026, 10, 13, 9, 0), false,
                        "截止前岗位", "截止前单位", null));
        assertThat(readVisibleResponse.getFavorited()).isTrue();
    }

    @Test
    void loadFavoriteIds() {
        when(readFavoriteMapper.loadFavoriteIds(7L, List.of(11L, 12L)))
                .thenReturn(List.of(12L));

        assertThat(manageFavorites.loadFavoriteIds(7L, Arrays.asList(11L, 12L, 12L, null)))
                .isEqualTo(Set.of(12L));
        assertThat(manageFavorites.loadFavoriteIds(7L, List.of())).isEmpty();
        verify(readFavoriteMapper, times(1)).loadFavoriteIds(7L, List.of(11L, 12L));
    }

    @Test
    void useAuthenticatedUser() {
        JobFavoriteService readFavoriteService = mock(JobFavoriteService.class);
        JobCapabilitiesProperties readCapabilities = new JobCapabilitiesProperties();
        readCapabilities.setFavoritesReadEnabled(true);
        readCapabilities.setFavoritesWriteEnabled(true);
        when(readFavoriteService.loadFavorites(7L, 2, 30))
                .thenReturn(new PageResult<>(0, 2, 30));
        JobFavoriteController manageController = new JobFavoriteController(
                readFavoriteService, readCapabilities);
        try (MockedStatic<StpUtil> readToken = mockStatic(StpUtil.class)) {
            readToken.when(StpUtil::getLoginIdAsLong).thenReturn(7L);

            manageController.saveFavorite(LONG_JOB_ID);
            manageController.deleteFavorite(LONG_JOB_ID);
            manageController.loadFavorites(2, 30, mock(HttpServletResponse.class));
        }

        verify(readFavoriteService).saveFavorite(7L, LONG_JOB_ID);
        verify(readFavoriteService).deleteFavorite(7L, LONG_JOB_ID);
        verify(readFavoriteService).loadFavorites(7L, 2, 30);
    }

    @Test
    void defineLockingIdempotence() throws Exception {
        Method readMethod = JobFavoriteMapper.class.getMethod(
                "loadFavoriteForUpdate", Long.class, Long.class);
        String readSql = readMethod.getAnnotation(Select.class).value()[0];

        assertThat(readSql).contains("FOR UPDATE");
    }

    private JobFavoriteEntity createFavorite(
            long readJobId,
            String readPosition,
            String readCompany,
            LocalDateTime readCreatedAt) {
        JobFavoriteEntity createFavorite = new JobFavoriteEntity();
        createFavorite.setUserId(7L);
        createFavorite.setJobPostId(readJobId);
        createFavorite.setPositionNameSnapshot(readPosition);
        createFavorite.setCompanyNameSnapshot(readCompany);
        createFavorite.setCreatedAt(readCreatedAt);
        return createFavorite;
    }

    private JobPostEntity createJob(
            long readJobId,
            JobPostStatus readStatus,
            String readPosition,
            String readCompany) {
        JobPostEntity createJob = new JobPostEntity();
        createJob.setId(readJobId);
        createJob.setStatus(readStatus);
        createJob.setPositionName(readPosition);
        createJob.setCompanyName(readCompany);
        createJob.setApplicationDeadline(LocalDate.now().plusDays(1));
        return createJob;
    }
}
