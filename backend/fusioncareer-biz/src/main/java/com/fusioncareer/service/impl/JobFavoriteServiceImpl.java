package com.fusioncareer.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.dto.res.JobFavoriteResponse;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.entity.JobFavoriteEntity;
import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.JobFavoriteMapper;
import com.fusioncareer.mapper.JobPostMapper;
import com.fusioncareer.service.JobFavoriteService;
import com.fusioncareer.service.JobPostService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class JobFavoriteServiceImpl implements JobFavoriteService {

    private final JobFavoriteMapper readFavoriteMapper;
    private final JobPostMapper readJobMapper;
    private final JobPostService readJobService;

    @Override
    @Transactional
    public void saveFavorite(Long readUserId, Long readJobId) {
        validateId(readUserId, "用户 ID");
        validateId(readJobId, "岗位 ID");
        JobPostEntity readJob = lockJobIfPresent(readJobId);
        JobFavoriteEntity readExisting = readFavoriteMapper.loadFavoriteForUpdate(
                readUserId, readJobId);
        if (readExisting != null) {
            return;
        }
        if (!allowJob(readJob)) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "岗位不存在或当前不可见");
        }

        JobFavoriteEntity createFavorite = new JobFavoriteEntity();
        createFavorite.setUserId(readUserId);
        createFavorite.setJobPostId(readJobId);
        createFavorite.setPositionNameSnapshot(readJob.getPositionName());
        createFavorite.setCompanyNameSnapshot(readJob.getCompanyName());
        readFavoriteMapper.saveFavorite(createFavorite);
    }

    @Override
    @Transactional
    public void deleteFavorite(Long readUserId, Long readJobId) {
        validateId(readUserId, "用户 ID");
        validateId(readJobId, "岗位 ID");
        lockJobIfPresent(readJobId);
        readFavoriteMapper.deleteFavorite(readUserId, readJobId);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<JobFavoriteResponse> loadFavorites(
            Long readUserId, int loadPage, int loadSize) {
        validateId(readUserId, "用户 ID");
        int readPage = Math.max(loadPage, 1);
        int readSize = Math.min(Math.max(loadSize, 1), 100);
        long readTotal = readFavoriteMapper.countFavorites(readUserId);
        PageResult<JobFavoriteResponse> readPageResult =
                new PageResult<>(readTotal, readPage, readSize);
        long readOffset = (long) (readPage - 1) * readSize;
        if (readOffset >= readTotal) {
            return readPageResult;
        }

        List<JobFavoriteEntity> readFavorites =
                readFavoriteMapper.loadFavorites(readUserId, readOffset, readSize);
        List<Long> readJobIds = readFavorites.stream()
                .map(JobFavoriteEntity::getJobPostId)
                .toList();
        Map<Long, JobPostResponse> readJobs = readJobService
                .listVisibleJobPostsByIds(readJobIds).stream()
                .collect(Collectors.toMap(JobPostResponse::getId, Function.identity()));
        readPageResult.addAll(readFavorites.stream()
                .map(readFavorite -> mapFavorite(
                        readFavorite, readJobs.get(readFavorite.getJobPostId())))
                .toList());
        return readPageResult;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> loadFavoriteIds(Long readUserId, Collection<Long> loadJobIds) {
        validateId(readUserId, "用户 ID");
        if (loadJobIds == null || loadJobIds.isEmpty()) {
            return Collections.emptySet();
        }
        List<Long> readJobIds = loadJobIds.stream()
                .filter(readJobId -> readJobId != null && readJobId > 0)
                .distinct()
                .toList();
        if (readJobIds.isEmpty()) {
            return Collections.emptySet();
        }
        return new LinkedHashSet<>(readFavoriteMapper.loadFavoriteIds(readUserId, readJobIds));
    }

    private JobFavoriteResponse mapFavorite(
            JobFavoriteEntity readFavorite,
            JobPostResponse readJob) {
        boolean showJob = readJob != null;
        if (showJob) {
            readJob.setFavorited(true);
        }
        return new JobFavoriteResponse(
                readFavorite.getJobPostId().toString(),
                readFavorite.getCreatedAt(),
                showJob,
                readFavorite.getPositionNameSnapshot(),
                readFavorite.getCompanyNameSnapshot(),
                showJob ? readJob : null);
    }

    private boolean allowJob(JobPostEntity readJob) {
        java.time.LocalDate readToday = java.time.LocalDate.now(
                java.time.ZoneId.of("Asia/Shanghai"));
        return readJob != null
                && readJob.getStatus() == JobPostStatus.PUBLISHED
                && (readJob.getApplicationDeadline() == null
                    || !readJob.getApplicationDeadline().isBefore(readToday))
                && (readJob.getWorkEndDate() == null
                    || !readJob.getWorkEndDate().isBefore(readToday));
    }

    private JobPostEntity lockJobIfPresent(Long readJobId) {
        return readJobMapper.selectOne(new LambdaQueryWrapper<JobPostEntity>()
                .eq(JobPostEntity::getId, readJobId)
                .last("FOR UPDATE"));
    }

    private void validateId(Long readId, String readName) {
        if (readId == null || readId <= 0) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, readName + " 必须为正整数");
        }
    }
}
