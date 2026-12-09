package com.fusioncareer.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.dto.JobPostApplicationCount;
import com.fusioncareer.dto.req.JobPostEvidenceMergeRequest;
import com.fusioncareer.dto.req.JobPostQueryRequest;
import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.req.JobRecycleRequest;
import com.fusioncareer.dto.res.JobPostAdminResponse;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.enums.EduLevel;
import com.fusioncareer.enums.JobPostSort;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.JobTag;
import com.fusioncareer.enums.SourceType;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.JobPostMapper;
import com.fusioncareer.mapper.QuestionnaireAnswerMapper;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.util.AdministrativeRegionRegistry;
import com.fusioncareer.util.AdministrativeRegionRegistry.Region;
import com.fusioncareer.adminai.JobPostWriteGuard;
import com.fusioncareer.adminai.JobPostWriteContext;
import lombok.RequiredArgsConstructor;
import cn.hutool.core.bean.BeanUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.fusioncareer.util.PaginationUtil.createPage;

@Service
@RequiredArgsConstructor
public class JobPostServiceImpl extends ServiceImpl<JobPostMapper, JobPostEntity> implements JobPostService {

    private static final int MYSQL_TEXT_SAFE_BYTES = 60_000;
    private static final String LEGACY_DEDUP_METADATA_VERSION = "dedup-evidence:v1";
    private static final String DEDUP_RECYCLE_METADATA_VERSION = "dedup-recycle:v2";
    private static final String DEDUP_RECYCLE_REASON_PREFIX = "重复岗位，已合并至岗位 ";
    private static final Pattern DEDUP_RECYCLE_METADATA = Pattern.compile(
            "(?:^|\\n)\\[" + Pattern.quote(DEDUP_RECYCLE_METADATA_VERSION)
                    + ";keeper=(\\d+);role=(keeper-before|incoming);"
                    + "sha256=([0-9a-f]{64});batch=([0-9a-f]{64})]$");
    private static final Pattern LEGACY_DEDUP_METADATA = Pattern.compile(
            "^" + Pattern.quote(LEGACY_DEDUP_METADATA_VERSION)
                    + ";keeper=(\\d+);role=(keeper-before|incoming);sha256=([0-9a-f]{64})$");
    private static final Pattern LEGACY_SEMANTIC_DEDUP_METADATA = Pattern.compile(
            "^(?:semantic-merge:[^;]+|"
                    + "semantic-dedup:huice-production-dedup-v2-delta)"
                    + ";keeper=(\\d+)(?:;|$)");
    private static final ZoneId BUSINESS_TIME_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern GRADUATION_YEAR = Pattern.compile("(?<!\\d)20\\d{2}(?!\\d)");
    private static final Pattern FRESH_GRADUATE = Pattern.compile("(?<!非)应届");
    private static final Pattern EXTERNAL_JOB_ID = Pattern.compile(
            "(?:(?:职位|岗位|招聘)\\s*(?:ID|编号|编码|代码)"
                    + "|(?:Job|Position|Requisition)\\s*(?:ID|Code|No\\.?))"
                    + "\\s*(?:[:：#=]|为|是)?\\s*([\\p{L}\\p{N}._/-]{1,64})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Set<String> EXTERNAL_JOB_ID_STOPWORDS = Set.of(
            "none", "null", "unknown", "未知", "详见", "无", "暂无", "n/a");

    private static final List<String> ADMIN_FULL_TEXT_COLUMNS = List.of(
            "position_name", "company_name", "department", "job_desc",
            "req_major", "req_grad_year", "req_skills", "req_other", "career_direction",
            "work_location", "work_province", "province_code", "work_city", "work_cities",
            "city_codes",
            "salary_display", "work_time_requirement", "headcount_display", "internal_compensation",
            "contact_name", "contact_info", "internal_remark", "source_url", "recycle_reason");

    private final QuestionnaireAnswerMapper readAnswerMapper;
    private final AdministrativeRegionRegistry readRegions;
    private final JobPostWriteGuard writeGuard;

    @Transactional
    @Override
    public JobPostResponse createJobPost(JobPostRequest request) {
        writeGuard.lockActor();
        JobPostEntity entity = BeanUtil.copyProperties(request, JobPostEntity.class);
        prepareNewVersion(entity);
        writeGuard.requireCreate(entity);
        normalizeRequirements(entity);
        applyDefaultDeadline(entity);
        prepareRecycleFields(entity);
        save(entity);
        writeGuard.record(null, baseMapper.selectById(entity.getId()));
        return toResponse(entity);
    }

    @Transactional
    @Override
    public void createJobPostBatch(List<JobPostRequest> requests) {
        writeGuard.lockActor();
        List<JobPostEntity> entities = requests.stream().map(req -> {
            JobPostEntity e = BeanUtil.copyProperties(req, JobPostEntity.class);
            prepareNewVersion(e);
            writeGuard.requireCreate(e);
            normalizeRequirements(e);
            applyDefaultDeadline(e);
            prepareRecycleFields(e);
            return e;
        }).toList();
        saveBatch(entities);
        entities.forEach(entity -> writeGuard.record(null, baseMapper.selectById(entity.getId())));
    }

    @Override
    public JobPostResponse getJobPost(Long id) {
        JobPostResponse readJob = toResponse(getById(id));
        if (readJob != null) {
            mapApplications(List.of(readJob));
        }
        return readJob;
    }

    @Override
    public JobPostResponse getInternalJobPost(Long id) {
        JobPostResponse readJob = toInternalResponse(getById(id));
        if (readJob != null) {
            mapApplications(List.of(readJob));
        }
        return readJob;
    }

    @Override
    public JobPostResponse getVisibleJobPost(Long id) {
        JobPostResponse readJob = toResponse(getVisibleJob(id));
        if (readJob != null) {
            mapApplications(List.of(readJob));
        }
        return readJob;
    }

    @Override
    public JobPostEntity getVisibleJob(Long id) {
        LambdaQueryWrapper<JobPostEntity> readQuery = new LambdaQueryWrapper<JobPostEntity>()
                .eq(JobPostEntity::getId, id);
        filterVisibleJobs(readQuery);
        return getOne(readQuery);
    }

    @Override
    public List<JobPostResponse> listVisibleJobPostsByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Long> readIds = ids.stream()
                .filter(Objects::nonNull)
                .filter(readId -> readId > 0)
                .distinct()
                .toList();
        if (readIds.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapper<JobPostEntity> readQuery = new LambdaQueryWrapper<JobPostEntity>()
                .in(JobPostEntity::getId, readIds);
        filterVisibleJobs(readQuery);
        List<JobPostResponse> readJobs = list(readQuery).stream()
                .map(this::toResponse)
                .toList();
        mapApplications(readJobs);
        return readJobs;
    }

    @Override
    public JobPostAdminResponse getAdminJobPost(Long id) {
        JobPostEntity entity = getById(id);
        if (entity != null) writeGuard.requireRead(entity);
        JobPostAdminResponse readJob = toAdminResponse(entity);
        if (readJob != null) {
            mapApplications(List.of(readJob));
        }
        return readJob;
    }

    @Override
    public PageResult<JobPostResponse> listJobPosts(JobPostQueryRequest query) {
        LambdaQueryWrapper<JobPostEntity> readWrapper = buildJobQuery(query);
        readWrapper.ne(query.getStatus() == null,
                JobPostEntity::getStatus, JobPostStatus.RECYCLED);
        Page<JobPostEntity> readJobs = page(
                createPage(query.getPage(), query.getSize()), readWrapper);
        return mapPage(readJobs);
    }

    @Override
    public PageResult<JobPostAdminResponse> listAdminJobPosts(JobPostQueryRequest query) {
        LambdaQueryWrapper<JobPostEntity> readWrapper = buildJobQuery(query,
                Boolean.TRUE.equals(query.getFullText()));
        writeGuard.applyReadScope(readWrapper);
        // Only the synthetic keeper-before snapshot is an implementation detail.
        // Recycled duplicate rows stay in the bin with a human-readable reason.
        readWrapper.and(readJob -> readJob.isNull(JobPostEntity::getRecycleReason)
                .or().notLike(JobPostEntity::getRecycleReason,
                        ";role=keeper-before;"));
        readWrapper.ne(query.getStatus() == null,
                JobPostEntity::getStatus, JobPostStatus.RECYCLED);
        Page<JobPostEntity> readJobs = page(
                createPage(query.getPage(), query.getSize()), readWrapper);
        List<JobPostAdminResponse> readItems = readJobs.getRecords().stream()
                .map(this::toAdminResponse).toList();
        mapApplications(readItems);
        PageResult<JobPostAdminResponse> readPage = new PageResult<>(readJobs.getTotal(),
                (int) readJobs.getCurrent(), (int) readJobs.getSize());
        readPage.addAll(readItems);
        return readPage;
    }

    @Override
    public PageResult<JobPostAdminResponse> listJobs(JobPostQueryRequest readQuery) {
        Page<JobPostEntity> readJobs = page(
                createPage(readQuery.getPage(), readQuery.getSize()), buildJobQuery(readQuery));
        List<JobPostAdminResponse> readItems = readJobs.getRecords().stream()
                .map(this::toInternalAdminResponse).toList();
        PageResult<JobPostAdminResponse> readPage = new PageResult<>(
                readJobs.getTotal(), (int) readJobs.getCurrent(), (int) readJobs.getSize());
        readPage.addAll(readItems);
        return readPage;
    }

    @Override
    public PageResult<JobPostResponse> listPublishedJobPosts(JobPostQueryRequest query) {
        LambdaQueryWrapper<JobPostEntity> buildQuery = buildJobQuery(query);
        filterVisibleJobs(buildQuery);

        Page<JobPostEntity> readJobs = page(
                createPage(query.getPage(), query.getSize()), buildQuery);
        return mapPage(readJobs);
    }

    private void filterVisibleJobs(LambdaQueryWrapper<JobPostEntity> updateQuery) {
        LocalDate readToday = LocalDate.now(BUSINESS_TIME_ZONE);
        updateQuery.eq(JobPostEntity::getStatus, JobPostStatus.PUBLISHED)
                .and(readJob -> readJob.isNull(JobPostEntity::getApplicationDeadline)
                        .or().ge(JobPostEntity::getApplicationDeadline, readToday))
                .and(readJob -> readJob.isNull(JobPostEntity::getWorkEndDate)
                        .or().ge(JobPostEntity::getWorkEndDate, readToday));
    }

    @Transactional
    @Override
    public void updateJobPost(Long id, JobPostRequest request) {
        writeGuard.lockActor();
        JobPostEntity readCurrent = lockJob(id);
        writeGuard.requireVersion(readCurrent, request.getExpectedVersion());
        writeGuard.requireContent(readCurrent);
        if (writeGuard.enabled() && (request.getStatus() != null || request.getRecycleReason() != null)) {
            throw ServiceException.of(ResultCode.CONFLICT, "USE_CHANGE_SET");
        }
        rejectSingleRecordMutation(readCurrent);
        if (request.getExpectedUpdatedAt() != null
                && !Objects.equals(request.getExpectedUpdatedAt(), readCurrent.getUpdatedAt())) {
            throw ServiceException.of(ResultCode.CONFLICT, "岗位已被其他请求更新，请刷新后重试");
        }
        if (request.getExpectedUpdatedAt() == null && request.getExpectedVersion() == null
                && dedupRoleExists(id, "keeper-before")) {
            throw ServiceException.of(ResultCode.CONFLICT,
                    "该岗位已有去重合并记录，请刷新后使用版本化编辑");
        }
        JobPostEntity entity = BeanUtil.copyProperties(request, JobPostEntity.class);
        entity.setId(id);
        normalizeRequirements(entity);
        if (writeGuard.enabled()) {
            JobPostEntity readFinal = BeanUtil.copyProperties(readCurrent, JobPostEntity.class);
            if (entity.getSourceType() != null) readFinal.setSourceType(entity.getSourceType());
            if (entity.getJobCategory() != null) readFinal.setJobCategory(entity.getJobCategory());
            writeGuard.requireContent(readFinal);
        }
        JobPostEntity readFinalRegion = null;
        if (regionUpdateRequested(request)) {
            readFinalRegion = finalRegionState(readCurrent, request);
            entity.setWorkProvince(readFinalRegion.getWorkProvince());
            entity.setProvinceCode(readFinalRegion.getProvinceCode());
            entity.setWorkCity(readFinalRegion.getWorkCity());
            entity.setWorkCities(readFinalRegion.getWorkCities());
            entity.setCityCodes(readFinalRegion.getCityCodes());
        }
        entity.setUpdatedAt(nextEvidenceVersion(readCurrent.getUpdatedAt()));
        entity.setVersion(JobPostWriteGuard.version(readCurrent) + 1);
        if (!updateById(entity)) {
            throw ServiceException.of(ResultCode.CONFLICT, "岗位更新失败，请刷新后重试");
        }
        if (readFinalRegion != null) {
            clearNullRegionColumns(id, readFinalRegion, entity.getUpdatedAt());
        }
        writeGuard.record(readCurrent, baseMapper.selectById(id));
    }

    /**
     * Merge evidence without replacing the canonical identity, publication
     * state, or audit fields of the persisted keeper.
     *
     * <p>The row lock closes the read/merge/write race.  The timestamp is an
     * optimistic precondition for the Agent snapshot. A stale request is
     * always rejected; the caller must refresh and re-run duplicate matching
     * before retrying with the new timestamp.</p>
     */
    @Transactional
    @Override
    public JobPostAdminResponse mergeJobPostEvidence(Long id, JobPostEvidenceMergeRequest request) {
        writeGuard.lockActor();
        if (request == null || (request.getExpectedUpdatedAt() == null && request.getExpectedVersion() == null)
                || request.getIncoming() == null) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    "expectedUpdatedAt 和 incoming 不能为空");
        }
        JobPostEntity readKeeper = lockJob(id);
        writeGuard.requireVersion(readKeeper, request.getExpectedVersion());
        writeGuard.requireRead(readKeeper);
        if (request.getExpectedUpdatedAt() != null
                && !Objects.equals(readKeeper.getUpdatedAt(), request.getExpectedUpdatedAt())) {
            throw ServiceException.of(ResultCode.CONFLICT, "岗位已被其他请求更新，请刷新后重试");
        }
        if (writeGuard.enabled() && readKeeper.getStatus() == JobPostStatus.PUBLISHED) {
            JobPostRequest candidate = BeanUtil.copyProperties(request.getIncoming(), JobPostRequest.class);
            candidate.setStatus(JobPostStatus.OFFLINE);
            return toAdminResponse(baseMapper.selectById(createJobPost(candidate).getId()));
        }
        if (readKeeper.getStatus() == JobPostStatus.RECYCLED) {
            throw ServiceException.of(ResultCode.CONFLICT, "岗位已进入回收站，不能合并新证据");
        }
        writeGuard.requireContent(readKeeper);
        if (request.getExpectedUpdatedAt() != null
                && !Objects.equals(readKeeper.getUpdatedAt(), request.getExpectedUpdatedAt())) {
            throw ServiceException.of(ResultCode.CONFLICT, "岗位已被其他请求更新，请刷新后重试");
        }

        JobPostEntity readIncoming = BeanUtil.copyProperties(
                request.getIncoming(), JobPostEntity.class);
        normalizeRequirements(readIncoming);
        validateIncomingEvidence(readIncoming);
        if (readIncoming.getStatus() == JobPostStatus.RECYCLED) {
            throw ServiceException.of(ResultCode.CONFLICT,
                    "回收站岗位不能作为 active keeper 的合并证据");
        }
        if (StringUtils.hasText(readIncoming.getPositionName())
                && !normalizePositionName(readKeeper.getPositionName()).equals(
                        normalizePositionName(readIncoming.getPositionName()))) {
            throw ServiceException.of(ResultCode.CONFLICT, "岗位名称存在冲突");
        }
        JobPostEntity updateMerged = mergeCompatibleEvidence(readKeeper, readIncoming);
        boolean readChanged = mergeFieldsChanged(readKeeper, updateMerged);

        String readIncomingHash = evidenceHash(readIncoming);
        String readBatch = dedupBatch(id, readIncomingHash);
        String readIncomingReason = dedupRecycleReason(
                id, "incoming", readIncomingHash, readBatch);
        boolean readIncomingRecorded = dedupRecordExists(readIncomingReason);
        boolean createDedupRecords = false;
        if (!readIncomingRecorded) {
            if (!dedupRoleExists(id, "keeper-before")) {
                String readKeeperReason = dedupRecycleReason(
                        id, "keeper-before", evidenceHash(readKeeper), readBatch);
                createDedupRecords |= persistDedupRecord(
                        readKeeper, readKeeperReason, true);
            }
            createDedupRecords |= persistDedupRecord(
                    readIncoming, readIncomingReason, false);
        }

        if (readChanged || createDedupRecords) {
            JobPostEntity updatePatch = readChanged
                    ? mergePatch(updateMerged) : new JobPostEntity();
            updatePatch.setId(id);
            updatePatch.setUpdatedAt(nextEvidenceVersion(readKeeper.getUpdatedAt()));
            updatePatch.setVersion(JobPostWriteGuard.version(readKeeper) + 1);
            if (!updateById(updatePatch)) {
                throw ServiceException.of(ResultCode.CONFLICT, "岗位合并失败，请刷新后重试");
            }
            if (readChanged) {
                clearNullRegionColumns(id, updateMerged, updatePatch.getUpdatedAt());
            }
            writeGuard.record(readKeeper, baseMapper.selectById(id));
        }
        // Re-read the explicit monotonic version written above.
        return toAdminResponse(baseMapper.selectById(id));
    }

    @Transactional
    @Override
    public void recycleJob(Long id, String reason) {
        recycleJob(id, reason, null);
    }

    @Transactional
    @Override
    public void recycleJob(Long id, String reason, Long expectedVersion) {
        writeGuard.lockActor();
        JobPostEntity readCurrent = lockJob(id);
        writeGuard.requireVersion(readCurrent, expectedVersion);
        writeGuard.requireContent(readCurrent);
        rejectSingleRecordMutation(readCurrent);
        JobPostEntity updateJob = new JobPostEntity();
        updateJob.setId(id);
        updateJob.setStatus(JobPostStatus.RECYCLED);
        updateJob.setRecommended(false);
        updateJob.setRecycleReason(cleanReason(reason));
        updateJob.setRecycledAt(LocalDateTime.now(BUSINESS_TIME_ZONE));
        updateJob.setUpdatedAt(nextEvidenceVersion(readCurrent.getUpdatedAt()));
        updateJob.setVersion(JobPostWriteGuard.version(readCurrent) + 1);
        if (!updateById(updateJob)) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "岗位不存在");
        }
        writeGuard.record(readCurrent, baseMapper.selectById(id));
    }

    @Transactional
    @Override
    public void recycleJobs(List<JobRecycleRequest> requests) {
        writeGuard.lockActor();
        if (requests == null || requests.isEmpty()) {
            return;
        }
        Map<Long, JobRecycleRequest> readRequests = requests.stream()
                .filter(Objects::nonNull)
                .filter(readRequest -> readRequest.getId() != null)
                .collect(Collectors.toMap(
                        JobRecycleRequest::getId,
                        readRequest -> readRequest,
                        (readEarlier, readLater) -> readLater,
                        LinkedHashMap::new));
        if (readRequests.isEmpty()) {
            return;
        }
        List<Long> readIds = readRequests.keySet().stream().sorted().toList();
        Map<Long, JobPostEntity> readCurrent = baseMapper.selectList(
                        new LambdaQueryWrapper<JobPostEntity>()
                                .in(JobPostEntity::getId, readIds)
                                .orderByAsc(JobPostEntity::getId)
                                .last("FOR UPDATE"))
                .stream().collect(Collectors.toMap(JobPostEntity::getId, readJob -> readJob));
        if (readCurrent.size() != readIds.size()) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "部分岗位不存在");
        }
        readCurrent.values().forEach(this::rejectSingleRecordMutation);
        readCurrent.forEach((id, entity) -> {
            writeGuard.requireVersion(entity, readRequests.get(id).getExpectedVersion());
            writeGuard.requireContent(entity);
        });
        LocalDateTime readNow = LocalDateTime.now(BUSINESS_TIME_ZONE);
        List<JobPostEntity> updateJobs = readIds.stream().map(readId -> {
            JobRecycleRequest readRequest = readRequests.get(readId);
            JobPostEntity updateJob = new JobPostEntity();
            updateJob.setId(readId);
            updateJob.setStatus(JobPostStatus.RECYCLED);
            updateJob.setRecommended(false);
            updateJob.setRecycleReason(cleanReason(readRequest.getReason()));
            updateJob.setRecycledAt(readNow);
            updateJob.setUpdatedAt(nextEvidenceVersion(readCurrent.get(readId).getUpdatedAt()));
            updateJob.setVersion(JobPostWriteGuard.version(readCurrent.get(readId)) + 1);
            return updateJob;
        }).toList();
        // updateBatchById opens a batch SqlSession that can wait on the locks
        // held by this transaction. Use the transaction-bound mapper so the
        // ordered FOR UPDATE locks and updates share one connection.
        for (JobPostEntity updateJob : updateJobs) {
            if (baseMapper.updateById(updateJob) != 1) {
                throw ServiceException.of(ResultCode.CONFLICT, "岗位批量回收失败，请刷新后重试");
            }
            writeGuard.record(readCurrent.get(updateJob.getId()), baseMapper.selectById(updateJob.getId()));
        }
    }

    @Transactional
    @Override
    public void restoreJob(Long id) {
        restoreJob(id, null);
    }

    @Transactional
    @Override
    public void restoreJob(Long id, Long expectedVersion) {
        writeGuard.lockActor();
        JobPostEntity readJob = lockJob(id);
        writeGuard.requireVersion(readJob, expectedVersion);
        writeGuard.requireContent(readJob);
        if (readJob.getStatus() != JobPostStatus.RECYCLED) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "回收站中不存在该岗位");
        }
        if (dedupRecycleMetadata(readJob.getRecycleReason()) != null) {
            throw ServiceException.of(ResultCode.CONFLICT, "重复岗位合并记录不能单独恢复");
        }
        boolean readUpdated = lambdaUpdate()
                .eq(JobPostEntity::getId, id)
                .eq(JobPostEntity::getStatus, JobPostStatus.RECYCLED)
                .set(JobPostEntity::getStatus, JobPostStatus.OFFLINE)
                .set(JobPostEntity::getRecycleReason, null)
                .set(JobPostEntity::getRecycledAt, null)
                .set(JobPostEntity::getUpdatedAt, nextEvidenceVersion(readJob.getUpdatedAt()))
                .set(JobPostEntity::getVersion, JobPostWriteGuard.version(readJob) + 1)
                .update();
        if (!readUpdated) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "回收站中不存在该岗位");
        }
        writeGuard.record(readJob, baseMapper.selectById(id));
    }

    @Transactional
    @Override
    public void deleteJobPost(Long id) {
        deleteJobPost(id, null);
    }

    @Transactional
    @Override
    public void deleteJobPost(Long id, Long expectedVersion) {
        writeGuard.lockActor();
        JobPostEntity readJob = lockJob(id);
        writeGuard.requireVersion(readJob, expectedVersion);
        writeGuard.requireContent(readJob);
        rejectSingleRecordMutation(readJob);
        if (dedupRoleExists(id, "keeper-before")) {
            throw ServiceException.of(ResultCode.CONFLICT,
                    "已合并岗位不能单独永久删除");
        }
        if (baseMapper.deleteById(id) != 1) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "岗位不存在");
        }
        writeGuard.record(readJob, null);
    }

    private JobPostEntity lockJob(Long readId) {
        JobPostEntity readJob = baseMapper.selectOne(
                new LambdaQueryWrapper<JobPostEntity>()
                        .eq(JobPostEntity::getId, readId)
                        .last("FOR UPDATE"));
        if (readJob == null) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "岗位不存在");
        }
        return readJob;
    }

    private void rejectSingleRecordMutation(JobPostEntity readJob) {
        if (dedupRecycleMetadata(readJob.getRecycleReason()) != null) {
            throw ServiceException.of(ResultCode.CONFLICT,
                    "重复岗位合并记录不能单条修改");
        }
    }

    private boolean dedupRecordExists(String readReason) {
        DedupRecycleMetadata readMetadata = dedupRecycleMetadata(readReason);
        LambdaQueryWrapper<JobPostEntity> readQuery = new LambdaQueryWrapper<JobPostEntity>()
                .eq(JobPostEntity::getStatus, JobPostStatus.RECYCLED);
        if (readMetadata == null || !StringUtils.hasText(readMetadata.sha256())) {
            readQuery.eq(JobPostEntity::getRecycleReason, readReason);
        } else {
            String readLegacyReason = LEGACY_DEDUP_METADATA_VERSION
                    + ";keeper=" + readMetadata.keeperId()
                    + ";role=" + readMetadata.role()
                    + ";sha256=" + readMetadata.sha256();
            readQuery.and(readJob -> readJob
                    .eq(JobPostEntity::getRecycleReason, readReason)
                    .or().eq(JobPostEntity::getRecycleReason, readLegacyReason));
        }
        return baseMapper.selectCount(readQuery) > 0;
    }

    private boolean dedupRoleExists(Long readKeeperId, String readRole) {
        String readLegacyPrefix = LEGACY_DEDUP_METADATA_VERSION + ";keeper=" + readKeeperId
                + ";role=" + readRole + ";";
        return baseMapper.selectCount(new LambdaQueryWrapper<JobPostEntity>()
                .eq(JobPostEntity::getStatus, JobPostStatus.RECYCLED)
                .and(readJob -> readJob
                        .likeRight(JobPostEntity::getRecycleReason, readLegacyPrefix)
                        .or().like(JobPostEntity::getRecycleReason,
                                DEDUP_RECYCLE_METADATA_VERSION + ";keeper=" + readKeeperId
                                        + ";role=" + readRole + ";"))) > 0;
    }

    private boolean persistDedupRecord(
            JobPostEntity readSnapshot,
            String readReason,
            boolean preserveCreatedAt) {
        if (dedupRecordExists(readReason)) {
            return false;
        }
        JobPostEntity createRecord = BeanUtil.copyProperties(
                readSnapshot, JobPostEntity.class);
        createRecord.setId(null);
        createRecord.setVersion(0L);
        createRecord.setRecordKind(readReason.contains("role=keeper-before;")
                ? "DEDUP_KEEPER_SNAPSHOT" : "DEDUP_INCOMING");
        normalizeRequirements(createRecord);
        createRecord.setStatus(JobPostStatus.RECYCLED);
        createRecord.setRecycleReason(readReason);
        createRecord.setRecycledAt(LocalDateTime.now(BUSINESS_TIME_ZONE));
        createRecord.setCreatedBy(null);
        if (!preserveCreatedAt) {
            createRecord.setCreatedAt(null);
        }
        createRecord.setUpdatedAt(null);
        if (baseMapper.insert(createRecord) != 1) {
            throw ServiceException.of(ResultCode.CONFLICT, "重复岗位回收记录保存失败");
        }
        writeGuard.record(null, baseMapper.selectById(createRecord.getId()));
        return true;
    }

    private void validateIncomingEvidence(JobPostEntity readIncoming) {
        if (readIncoming.getSourceType() == null
                || !StringUtils.hasText(readIncoming.getCompanyName())
                || !StringUtils.hasText(readIncoming.getPositionName())
                || readIncoming.getJobCategory() == null
                || readIncoming.getRecruitType() == null) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    "incoming 缺少可持久化的来源、公司、岗位、岗位分类或招聘类型");
        }
    }

    private LocalDateTime nextEvidenceVersion(LocalDateTime readCurrent) {
        LocalDateTime readNow = LocalDateTime.now(BUSINESS_TIME_ZONE).withNano(0);
        if (readCurrent == null) {
            return readNow;
        }
        LocalDateTime readNext = readCurrent.withNano(0).plusSeconds(1);
        return readNow.isAfter(readNext) ? readNow : readNext;
    }

    private String dedupRecycleReason(
            Long readKeeperId,
            String readRole,
            String readHash,
            String readBatch) {
        String readVisibleReason = "incoming".equals(readRole)
                ? DEDUP_RECYCLE_REASON_PREFIX + readKeeperId
                : "系统内部合并快照";
        return readVisibleReason + "\n[" + DEDUP_RECYCLE_METADATA_VERSION
                + ";keeper=" + readKeeperId + ";role=" + readRole
                + ";sha256=" + readHash + ";batch=" + readBatch + "]";
    }

    private String dedupBatch(Long readKeeperId, String readIncomingHash) {
        return sha256Hex("keeper=" + readKeeperId + ";incoming=" + readIncomingHash);
    }

    private DedupRecycleMetadata dedupRecycleMetadata(String readReason) {
        if (!StringUtils.hasText(readReason)) {
            return null;
        }
        var readCurrent = DEDUP_RECYCLE_METADATA.matcher(readReason);
        if (readCurrent.find()) {
            return new DedupRecycleMetadata(
                    readCurrent.group(1), readCurrent.group(2),
                    readCurrent.group(3), readCurrent.group(4));
        }
        var readLegacy = LEGACY_DEDUP_METADATA.matcher(readReason);
        if (readLegacy.matches()) {
            return new DedupRecycleMetadata(
                    readLegacy.group(1), readLegacy.group(2), readLegacy.group(3), null);
        }
        var readSemantic = LEGACY_SEMANTIC_DEDUP_METADATA.matcher(readReason);
        if (readSemantic.find()) {
            return new DedupRecycleMetadata(readSemantic.group(1), "incoming", null, null);
        }
        if (readReason.startsWith(DEDUP_RECYCLE_REASON_PREFIX)
                || readReason.contains("[" + DEDUP_RECYCLE_METADATA_VERSION + ";")
                || readReason.startsWith(LEGACY_DEDUP_METADATA_VERSION + ";")
                || readReason.startsWith("semantic-merge:")
                || readReason.startsWith("semantic-dedup:")) {
            // A damaged or partially-written merge reason must fail closed: it
            // cannot be converted back into a normal independently-restorable row.
            return new DedupRecycleMetadata(null, "unknown", null, null);
        }
        return null;
    }

    private String publicRecycleReason(String readReason) {
        DedupRecycleMetadata readMetadata = dedupRecycleMetadata(readReason);
        if (readMetadata == null) {
            return readReason;
        }
        if ("keeper-before".equals(readMetadata.role())) {
            return "系统内部合并快照";
        }
        if (StringUtils.hasText(readMetadata.keeperId())) {
            return DEDUP_RECYCLE_REASON_PREFIX + readMetadata.keeperId();
        }
        if (readReason.startsWith(DEDUP_RECYCLE_REASON_PREFIX)) {
            return readReason.lines().findFirst().orElse("重复岗位合并记录");
        }
        return "重复岗位合并记录";
    }

    private record DedupRecycleMetadata(
            String keeperId,
            String role,
            String sha256,
            String batch) {
    }

    private String evidenceHash(JobPostEntity readJob) {
        List<Object> readFields = Arrays.asList(
                readJob.getSourceType(), readJob.getSourceUrl(), readJob.getCompanyName(),
                readJob.getDepartment(), readJob.getPositionName(), readJob.getJobCategory(),
                readJob.getJobSubCategory(), readJob.getRecruitType(), readJob.getHeadcount(),
                readJob.getHeadcountDisplay(), readJob.getWorkStartDate(), readJob.getWorkEndDate(),
                readJob.getApplicationDeadline(), readJob.getWorkDaysPerWeek(),
                readJob.getWorkTimeRequirement(), readJob.getWorkDurationType(),
                readJob.getWorkPeriodType(), readJob.getWorkMode(), readJob.getWorkCity(),
                readJob.getWorkCities(), readJob.getWorkProvince(), readJob.getWorkLocation(),
                readJob.getSalaryMin(), readJob.getSalaryMax(), readJob.getSalaryDisplay(),
                readJob.getCareerDirection(), readJob.getJobDesc(), readJob.getReqEduLevel(),
                readJob.getReqEduLevels(), readJob.getReqMajor(), readJob.getReqGradYear(),
                readJob.getReqSkills(), readJob.getReqOther(), readJob.getInternalCompensation(),
                readJob.getContactName(), readJob.getContactInfo(), readJob.getInternalRemark(),
                readJob.getRecommended(), readJob.getStatus(), readJob.getRecycleReason());
        StringBuilder createCanonical = new StringBuilder();
        for (int readIndex = 0; readIndex < readFields.size(); readIndex++) {
            String readValue = canonicalEvidenceValue(readFields.get(readIndex));
            createCanonical.append(readIndex).append(':')
                    .append(readValue.length()).append(':').append(readValue).append('|');
        }
        return sha256Hex(createCanonical.toString());
    }

    private String sha256Hex(String readText) {
        try {
            byte[] readDigest = MessageDigest.getInstance("SHA-256").digest(
                    readText.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(readDigest);
        } catch (NoSuchAlgorithmException readError) {
            throw new IllegalStateException("SHA-256 is unavailable", readError);
        }
    }

    private String canonicalEvidenceValue(Object readValue) {
        if (readValue == null) {
            return "<null>";
        }
        if (readValue instanceof Iterable<?> readValues) {
            List<String> readCanonical = new ArrayList<>();
            readValues.forEach(readItem -> readCanonical.add(canonicalEvidenceValue(readItem)));
            readCanonical.sort(String::compareTo);
            StringBuilder createList = new StringBuilder("[");
            for (String readItem : readCanonical) {
                createList.append(readItem.length()).append(':').append(readItem).append('|');
            }
            return createList.append(']').toString();
        }
        String readText = readValue instanceof Enum<?> readEnum
                ? readEnum.name() : String.valueOf(readValue);
        return Normalizer.normalize(readText.trim(), Normalizer.Form.NFKC);
    }

    private JobPostEntity mergeCompatibleEvidence(
            JobPostEntity readKeeper, JobPostEntity readIncoming) {
        validateExternalJobIds(readKeeper, readIncoming);
        readKeeper = BeanUtil.copyProperties(readKeeper, JobPostEntity.class);
        normalizeRequirements(readKeeper);
        JobPostEntity updateMerged = BeanUtil.copyProperties(readKeeper, JobPostEntity.class);

        // This is an LLM classification rather than employer-provided identity
        // evidence. Keep the canonical value, only filling an empty keeper.
        updateMerged.setJobSubCategory(readKeeper.getJobSubCategory() == null
                ? readIncoming.getJobSubCategory() : readKeeper.getJobSubCategory());
        updateMerged.setRecruitType(mergeRecruitType(
                readKeeper.getRecruitType(), readIncoming.getRecruitType()));
        updateMerged.setDepartment(mergeCompatibleString(
                readKeeper.getDepartment(), readIncoming.getDepartment(), "部门"));
        updateMerged.setHeadcount(mergeCompatibleValue(
                readKeeper.getHeadcount(), readIncoming.getHeadcount(), "招聘人数"));
        updateMerged.setHeadcountDisplay(mergeDisplayString(
                readKeeper.getHeadcountDisplay(), readIncoming.getHeadcountDisplay(), "招聘人数说明"));
        updateMerged.setWorkStartDate(mergeCompatibleValue(
                readKeeper.getWorkStartDate(), readIncoming.getWorkStartDate(), "工作开始日期"));
        updateMerged.setWorkEndDate(mergeCompatibleValue(
                readKeeper.getWorkEndDate(), readIncoming.getWorkEndDate(), "工作结束日期"));
        updateMerged.setApplicationDeadline(mergeApplicationDeadline(
                readKeeper, readIncoming.getApplicationDeadline()));
        updateMerged.setWorkDaysPerWeek(mergeCompatibleValue(
                readKeeper.getWorkDaysPerWeek(), readIncoming.getWorkDaysPerWeek(), "每周工作天数"));
        updateMerged.setWorkDurationType(mergeCompatibleValue(
                readKeeper.getWorkDurationType(), readIncoming.getWorkDurationType(), "工作时长类型"));
        updateMerged.setWorkPeriodType(mergeCompatibleValue(
                readKeeper.getWorkPeriodType(), readIncoming.getWorkPeriodType(), "工作周期类型"));
        updateMerged.setWorkMode(mergeCompatibleValue(
                readKeeper.getWorkMode(), readIncoming.getWorkMode(), "工作形式"));
        mergeCities(updateMerged, readKeeper, readIncoming);
        mergeProvince(updateMerged, readKeeper, readIncoming);
        updateMerged.setWorkLocation(mergeText(
                readKeeper.getWorkLocation(), readIncoming.getWorkLocation(),
                "工作地点", 128, null));
        updateMerged.setSalaryMin(mergeCompatibleValue(
                readKeeper.getSalaryMin(), readIncoming.getSalaryMin(), "最低薪资"));
        updateMerged.setSalaryMax(mergeCompatibleValue(
                readKeeper.getSalaryMax(), readIncoming.getSalaryMax(), "最高薪资"));
        updateMerged.setSalaryDisplay(mergeDisplayString(
                readKeeper.getSalaryDisplay(), readIncoming.getSalaryDisplay(), "薪资说明"));
        mergeEducation(updateMerged, readKeeper, readIncoming);
        updateMerged.setReqMajor(mergeMajor(
                readKeeper.getReqMajor(), readIncoming.getReqMajor()));
        updateMerged.setReqGradYear(mergeGraduationYear(
                readKeeper.getReqGradYear(), readIncoming.getReqGradYear()));

        updateMerged.setWorkTimeRequirement(mergeText(
                readKeeper.getWorkTimeRequirement(), readIncoming.getWorkTimeRequirement(),
                "工作时间要求", null, MYSQL_TEXT_SAFE_BYTES));
        updateMerged.setCareerDirection(mergeText(
                readKeeper.getCareerDirection(), readIncoming.getCareerDirection(),
                "职业方向", null, MYSQL_TEXT_SAFE_BYTES));
        updateMerged.setJobDesc(mergeText(
                readKeeper.getJobDesc(), readIncoming.getJobDesc(),
                "岗位描述", null, MYSQL_TEXT_SAFE_BYTES));
        updateMerged.setReqSkills(mergeText(
                readKeeper.getReqSkills(), readIncoming.getReqSkills(),
                "技能要求", 512, null));
        updateMerged.setReqOther(mergeText(
                readKeeper.getReqOther(), readIncoming.getReqOther(),
                "其他要求", null, MYSQL_TEXT_SAFE_BYTES));
        updateMerged.setInternalCompensation(mergeText(
                readKeeper.getInternalCompensation(), readIncoming.getInternalCompensation(),
                "内部薪酬信息", null, MYSQL_TEXT_SAFE_BYTES));
        updateMerged.setContactName(mergeText(
                readKeeper.getContactName(), readIncoming.getContactName(),
                "联系人", 128, null));
        updateMerged.setContactInfo(mergeText(
                readKeeper.getContactInfo(), readIncoming.getContactInfo(),
                "联系方式", 256, null));
        updateMerged.setInternalRemark(mergeText(
                readKeeper.getInternalRemark(), readIncoming.getInternalRemark(),
                "内部备注", null, MYSQL_TEXT_SAFE_BYTES));
        updateMerged.setRecommended(Boolean.TRUE.equals(readKeeper.getRecommended())
                || Boolean.TRUE.equals(readIncoming.getRecommended()));
        return updateMerged;
    }

    private void mergeCities(
            JobPostEntity updateMerged,
            JobPostEntity readKeeper,
            JobPostEntity readIncoming) {
        List<String> readCurrent = cityValues(readKeeper);
        List<String> readNew = cityValues(readIncoming);
        Set<String> readCurrentCodes = regionCodeValues(readKeeper.getCityCodes());
        Set<String> readNewCodes = regionCodeValues(readIncoming.getCityCodes());
        Set<String> readCurrentKeys = readCurrent.stream()
                .map(this::cityKey).filter(StringUtils::hasText).collect(Collectors.toSet());
        Set<String> readNewKeys = readNew.stream()
                .map(this::cityKey).filter(StringUtils::hasText).collect(Collectors.toSet());
        boolean readCodeConflict = !readCurrentCodes.isEmpty() && !readNewCodes.isEmpty()
                && readCurrentCodes.stream().noneMatch(readNewCodes::contains);
        boolean readNameConflict = readCurrentCodes.isEmpty() || readNewCodes.isEmpty();
        readNameConflict &= !readCurrentKeys.isEmpty() && !readNewKeys.isEmpty()
                && readCurrentKeys.stream().noneMatch(readNewKeys::contains);
        if (readCodeConflict || readNameConflict) {
            throw mergeConflict("工作城市存在冲突");
        }
        LinkedHashMap<String, String> updateCities = new LinkedHashMap<>();
        for (String readCity : readCurrent) {
            String readKey = cityKey(readCity);
            if (StringUtils.hasText(readKey)) {
                updateCities.putIfAbsent(readKey, readCity);
            }
        }
        for (String readCity : readNew) {
            String readKey = cityKey(readCity);
            if (StringUtils.hasText(readKey)) {
                updateCities.putIfAbsent(readKey, readCity);
            }
        }
        List<String> readMerged = List.copyOf(updateCities.values());
        updateMerged.setWorkCities(readMerged.isEmpty() ? null : readMerged);
        updateMerged.setWorkCity(readMerged.isEmpty() ? null : readMerged.get(0));
        LinkedHashSet<String> updateCodes = new LinkedHashSet<>(readCurrentCodes);
        updateCodes.addAll(readNewCodes);
        updateMerged.setCityCodes(updateCodes.isEmpty() || updateCodes.size() != readMerged.size()
                ? null : List.copyOf(updateCodes));
    }

    private Set<String> regionCodeValues(List<String> readCodes) {
        if (readCodes == null || readCodes.isEmpty()) {
            return Set.of();
        }
        return readCodes.stream().filter(StringUtils::hasText)
                .map(AdministrativeRegionRegistry::cleanCode)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private void mergeProvince(
            JobPostEntity updateMerged,
            JobPostEntity readKeeper,
            JobPostEntity readIncoming) {
        Set<String> readMergedCityProvinces = regionCodeValues(updateMerged.getCityCodes()).stream()
                .map(readRegions::city).flatMap(java.util.Optional::stream)
                .map(Region::provinceCode).collect(Collectors.toSet());
        if (readMergedCityProvinces.size() > 1) {
            if (StringUtils.hasText(readKeeper.getProvinceCode())
                    || StringUtils.hasText(readKeeper.getWorkProvince())
                    || StringUtils.hasText(readIncoming.getProvinceCode())
                    || StringUtils.hasText(readIncoming.getWorkProvince())) {
                throw mergeConflict("跨省城市列表与工作省份存在冲突");
            }
            updateMerged.setProvinceCode(null);
            updateMerged.setWorkProvince(null);
            return;
        }
        String readCurrentCode = AdministrativeRegionRegistry.cleanCode(
                readKeeper.getProvinceCode());
        String readIncomingCode = AdministrativeRegionRegistry.cleanCode(
                readIncoming.getProvinceCode());
        if (StringUtils.hasText(readCurrentCode) && StringUtils.hasText(readIncomingCode)
                && !readCurrentCode.equals(readIncomingCode)) {
            throw mergeConflict("工作省份存在冲突");
        }
        String readMergedCode = StringUtils.hasText(readCurrentCode)
                ? readCurrentCode : readIncomingCode;
        updateMerged.setProvinceCode(StringUtils.hasText(readMergedCode) ? readMergedCode : null);
        if (StringUtils.hasText(readCurrentCode) && readCurrentCode.equals(readIncomingCode)) {
            updateMerged.setWorkProvince(StringUtils.hasText(readKeeper.getWorkProvince())
                    ? readKeeper.getWorkProvince() : readIncoming.getWorkProvince());
        } else {
            updateMerged.setWorkProvince(mergeCompatibleString(
                    readKeeper.getWorkProvince(), readIncoming.getWorkProvince(), "工作省份"));
        }
    }

    private List<String> cityValues(JobPostEntity readJob) {
        List<String> readValues = new ArrayList<>();
        if (readJob.getWorkCities() != null) {
            readJob.getWorkCities().stream()
                    .filter(StringUtils::hasText)
                    .flatMap(readValue -> Arrays.stream(readValue.split("[、,，;/；]+")))
                    .map(String::trim).filter(StringUtils::hasText).forEach(readValues::add);
        }
        if (readValues.isEmpty() && StringUtils.hasText(readJob.getWorkCity())) {
            for (String readValue : readJob.getWorkCity().split("[、,，;/；]+")) {
                if (StringUtils.hasText(readValue)) {
                    readValues.add(readValue.trim());
                }
            }
        }
        return readValues;
    }

    private String cityKey(String readValue) {
        String readKey = normalizeMergeText(readValue).replaceAll("\\s+", "");
        if (readKey.equals("不限") || readKey.equals("不限地点")
                || readKey.equals("地点不限") || readKey.equals("待定")
                || readKey.equals("暂无") || readKey.equals("无")) {
            return "";
        }
        if (readKey.equals("全国") || readKey.startsWith("全国各地")
                || readKey.startsWith("全国范围")
                || (readKey.startsWith("全国") && readKey.contains("城市"))) {
            return "全国";
        }
        return readKey.endsWith("市") && readKey.length() > 1
                ? readKey.substring(0, readKey.length() - 1) : readKey;
    }

    private void mergeEducation(
            JobPostEntity updateMerged,
            JobPostEntity readKeeper,
            JobPostEntity readIncoming) {
        List<EduLevel> readCurrent = educationValues(readKeeper);
        List<EduLevel> readNew = educationValues(readIncoming);
        if (!readCurrent.isEmpty() && !readNew.isEmpty()
                && !new LinkedHashSet<>(readCurrent).equals(new LinkedHashSet<>(readNew))) {
            throw mergeConflict("学历要求存在冲突");
        }
        List<EduLevel> readMerged = readCurrent.isEmpty() ? readNew : readCurrent;
        updateMerged.setReqEduLevels(readMerged.isEmpty() ? null : List.copyOf(readMerged));
        updateMerged.setReqEduLevel(readMerged.isEmpty() ? null : readMerged.get(0));
    }

    private List<EduLevel> educationValues(JobPostEntity readJob) {
        if (readJob.getReqEduLevels() != null && !readJob.getReqEduLevels().isEmpty()) {
            return readJob.getReqEduLevels().stream().filter(Objects::nonNull)
                    .collect(Collectors.collectingAndThen(
                            Collectors.toCollection(LinkedHashSet::new), ArrayList::new));
        }
        return readJob.getReqEduLevel() == null
                ? List.of() : List.of(readJob.getReqEduLevel());
    }

    private com.fusioncareer.enums.RecruitType mergeRecruitType(
            com.fusioncareer.enums.RecruitType readCurrent,
            com.fusioncareer.enums.RecruitType readIncoming) {
        if (readIncoming == null || readIncoming == com.fusioncareer.enums.RecruitType.OTHER) {
            return readCurrent;
        }
        if (readCurrent == null || readCurrent == com.fusioncareer.enums.RecruitType.OTHER) {
            return readIncoming;
        }
        if (readCurrent != readIncoming) {
            throw mergeConflict("招聘类型存在冲突");
        }
        return readCurrent;
    }

    private <T> T mergeCompatibleValue(T readCurrent, T readIncoming, String readLabel) {
        if (readIncoming == null) {
            return readCurrent;
        }
        if (readCurrent == null) {
            return readIncoming;
        }
        if (!Objects.equals(readCurrent, readIncoming)) {
            throw mergeConflict(readLabel + "存在冲突");
        }
        return readCurrent;
    }

    private String mergeCompatibleString(
            String readCurrent, String readIncoming, String readLabel) {
        if (!StringUtils.hasText(readIncoming)) {
            return readCurrent;
        }
        if (!StringUtils.hasText(readCurrent)) {
            return readIncoming.trim();
        }
        if (!normalizeMergeText(readCurrent).equals(normalizeMergeText(readIncoming))) {
            throw mergeConflict(readLabel + "存在冲突");
        }
        return readCurrent;
    }

    private String mergeDisplayString(
            String readCurrent, String readIncoming, String readLabel) {
        if (!StringUtils.hasText(readIncoming)) {
            return readCurrent;
        }
        if (!StringUtils.hasText(readCurrent)) {
            return readIncoming.trim();
        }
        if (!normalizeDisplay(readCurrent).equals(normalizeDisplay(readIncoming))) {
            throw mergeConflict(readLabel + "存在冲突");
        }
        return readCurrent;
    }

    private String normalizeDisplay(String readValue) {
        String readText = normalizeMergeText(readValue).replace(" ", "");
        if (readText.matches(".*\\d.*")) {
            return readText.replaceAll("[‐‑‒–—―~～至]", "-");
        }
        return readText.replaceAll("[^\\p{L}\\p{N}_]+", "");
    }

    private String mergeMajor(String readCurrent, String readIncoming) {
        if (!StringUtils.hasText(readIncoming)) {
            return readCurrent;
        }
        if (!StringUtils.hasText(readCurrent)) {
            return readIncoming.trim();
        }
        Set<String> readCurrentTokens = requirementTokens(readCurrent);
        Set<String> readIncomingTokens = requirementTokens(readIncoming);
        if (!readCurrentTokens.equals(readIncomingTokens)) {
            throw mergeConflict("专业要求存在冲突");
        }
        return readCurrent;
    }

    private Set<String> requirementTokens(String readValue) {
        if (normalizeMergeText(readValue).contains("不限")) {
            return Set.of("<unrestricted>");
        }
        return Arrays.stream(readValue.split("[、,，;；]+"))
                .map(this::normalizeMergeText)
                .map(readToken -> readToken.replaceAll("[^\\p{L}\\p{N}_+#./]+", ""))
                .filter(StringUtils::hasText)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private String mergeGraduationYear(String readCurrent, String readIncoming) {
        if (!StringUtils.hasText(readIncoming)) {
            return readCurrent;
        }
        if (!StringUtils.hasText(readCurrent)) {
            return readIncoming.trim();
        }
        if (normalizeMergeText(readCurrent).equals(normalizeMergeText(readIncoming))) {
            return readCurrent;
        }
        Set<String> readCurrentYears = graduationYears(readCurrent);
        Set<String> readIncomingYears = graduationYears(readIncoming);
        Set<String> readCurrentFamilies = graduationFamilies(readCurrent);
        Set<String> readIncomingFamilies = graduationFamilies(readIncoming);
        if ((readCurrentFamilies.contains("NON_FRESH")
                && readIncomingFamilies.contains("FRESH"))
                || (readIncomingFamilies.contains("NON_FRESH")
                && readCurrentFamilies.contains("FRESH"))) {
            throw mergeConflict("毕业生类型存在冲突");
        }
        if (!readCurrentYears.isEmpty() && !readIncomingYears.isEmpty()
                && !readCurrentYears.equals(readIncomingYears)) {
            throw mergeConflict("毕业年份存在冲突");
        }
        String readCurrentKey = normalizeMergeText(readCurrent);
        String readIncomingKey = normalizeMergeText(readIncoming);
        if (readCurrentKey.contains(readIncomingKey)) {
            return readCurrent;
        }
        if (readIncomingKey.contains(readCurrentKey)) {
            return readIncoming.trim();
        }
        String readMerged = readCurrent.stripTrailing() + "、" + readIncoming.stripLeading();
        validateMergedText(readMerged, "毕业年份", 16, null);
        return readMerged;
    }

    private Set<String> graduationYears(String readValue) {
        Set<String> readYears = new LinkedHashSet<>();
        GRADUATION_YEAR.matcher(readValue).results()
                .map(readMatch -> readMatch.group())
                .forEach(readYears::add);
        return readYears;
    }

    private Set<String> graduationFamilies(String readValue) {
        String readText = normalizeMergeText(readValue);
        Set<String> readFamilies = new LinkedHashSet<>();
        if (readText.contains("非应届") || readText.contains("往届")) {
            readFamilies.add("NON_FRESH");
        }
        if (FRESH_GRADUATE.matcher(readText).find()) {
            readFamilies.add("FRESH");
        }
        if (readText.contains("实习")) {
            readFamilies.add("INTERN");
        }
        return readFamilies;
    }

    private void validateExternalJobIds(JobPostEntity readKeeper, JobPostEntity readIncoming) {
        Set<String> readCurrent = externalJobIds(readKeeper);
        Set<String> readNew = externalJobIds(readIncoming);
        if (!readCurrent.isEmpty() && !readNew.isEmpty() && !readCurrent.equals(readNew)) {
            throw mergeConflict("职位 ID 存在冲突");
        }
    }

    private Set<String> externalJobIds(JobPostEntity readJob) {
        Set<String> readIds = new LinkedHashSet<>();
        for (String readText : Arrays.asList(
                readJob.getJobDesc(), readJob.getReqSkills(),
                readJob.getReqOther(), readJob.getContactInfo())) {
            if (!StringUtils.hasText(readText)) {
                continue;
            }
            EXTERNAL_JOB_ID.matcher(readText).results()
                    .map(readMatch -> readMatch.group(1).toLowerCase(Locale.ROOT))
                    .filter(this::isExternalJobId)
                    .forEach(readIds::add);
        }
        return readIds;
    }

    private boolean isExternalJobId(String readValue) {
        return !EXTERNAL_JOB_ID_STOPWORDS.contains(readValue)
                && !readValue.startsWith("详见");
    }

    private String mergeText(
            String readCurrent,
            String readIncoming,
            String readLabel,
            Integer readMaxCharacters,
            Integer readMaxBytes) {
        if (!StringUtils.hasText(readIncoming)) {
            return readCurrent;
        }
        String readNew = readIncoming.trim();
        if (!StringUtils.hasText(readCurrent)) {
            validateMergedText(readNew, readLabel, readMaxCharacters, readMaxBytes);
            return readNew;
        }
        String readCurrentKey = normalizeMergeText(readCurrent);
        String readNewKey = normalizeMergeText(readNew);
        if (readCurrentKey.contains(readNewKey)) {
            return readCurrent;
        }
        if (readNewKey.contains(readCurrentKey)) {
            validateMergedText(readNew, readLabel, readMaxCharacters, readMaxBytes);
            return readNew;
        }
        String readMerged = readCurrent.stripTrailing() + "\n" + readNew.stripLeading();
        validateMergedText(readMerged, readLabel, readMaxCharacters, readMaxBytes);
        return readMerged;
    }

    private void validateMergedText(
            String readValue,
            String readLabel,
            Integer readMaxCharacters,
            Integer readMaxBytes) {
        int readCharacters = readValue.codePointCount(0, readValue.length());
        if (readMaxCharacters != null && readCharacters > readMaxCharacters) {
            throw mergeConflict(readLabel + "合并后超过字段长度限制");
        }
        if (readMaxBytes != null
                && readValue.getBytes(StandardCharsets.UTF_8).length > readMaxBytes) {
            throw mergeConflict(readLabel + "合并后超过字段长度限制");
        }
    }

    private String normalizeMergeText(String readValue) {
        return Normalizer.normalize(String.valueOf(readValue).trim(), Normalizer.Form.NFKC)
                .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private String normalizePositionName(String readValue) {
        return normalizeMergeText(readValue).replace(" ", "");
    }

    private LocalDate laterDate(LocalDate readCurrent, LocalDate readIncoming) {
        if (readIncoming == null || (readCurrent != null && !readIncoming.isAfter(readCurrent))) {
            return readCurrent;
        }
        return readIncoming;
    }

    private LocalDate mergeApplicationDeadline(
            JobPostEntity readKeeper, LocalDate readIncoming) {
        LocalDate readCurrent = readKeeper.getApplicationDeadline();
        if (readIncoming == null) {
            return readCurrent;
        }
        boolean readLegacyInferred = readCurrent != null
                && readKeeper.getCreatedAt() != null
                && readCurrent.equals(readKeeper.getCreatedAt().toLocalDate().plusMonths(1));
        return readLegacyInferred ? readIncoming : laterDate(readCurrent, readIncoming);
    }

    private ServiceException mergeConflict(String readMessage) {
        return ServiceException.of(ResultCode.CONFLICT, readMessage);
    }

    private boolean mergeFieldsChanged(JobPostEntity first, JobPostEntity second) {
        return !Objects.equals(first.getJobSubCategory(), second.getJobSubCategory())
                || !Objects.equals(first.getRecruitType(), second.getRecruitType())
                || !Objects.equals(first.getDepartment(), second.getDepartment())
                || !Objects.equals(first.getHeadcount(), second.getHeadcount())
                || !Objects.equals(first.getHeadcountDisplay(), second.getHeadcountDisplay())
                || !Objects.equals(first.getWorkStartDate(), second.getWorkStartDate())
                || !Objects.equals(first.getWorkEndDate(), second.getWorkEndDate())
                || !Objects.equals(first.getApplicationDeadline(), second.getApplicationDeadline())
                || !Objects.equals(first.getWorkDaysPerWeek(), second.getWorkDaysPerWeek())
                || !Objects.equals(first.getWorkTimeRequirement(), second.getWorkTimeRequirement())
                || !Objects.equals(first.getWorkDurationType(), second.getWorkDurationType())
                || !Objects.equals(first.getWorkPeriodType(), second.getWorkPeriodType())
                || !Objects.equals(first.getWorkMode(), second.getWorkMode())
                || !Objects.equals(first.getWorkCity(), second.getWorkCity())
                || !Objects.equals(first.getWorkCities(), second.getWorkCities())
                || !Objects.equals(first.getCityCodes(), second.getCityCodes())
                || !Objects.equals(first.getWorkProvince(), second.getWorkProvince())
                || !Objects.equals(first.getProvinceCode(), second.getProvinceCode())
                || !Objects.equals(first.getWorkLocation(), second.getWorkLocation())
                || !Objects.equals(first.getSalaryMin(), second.getSalaryMin())
                || !Objects.equals(first.getSalaryMax(), second.getSalaryMax())
                || !Objects.equals(first.getSalaryDisplay(), second.getSalaryDisplay())
                || !Objects.equals(first.getCareerDirection(), second.getCareerDirection())
                || !Objects.equals(first.getJobDesc(), second.getJobDesc())
                || !Objects.equals(first.getReqEduLevel(), second.getReqEduLevel())
                || !Objects.equals(first.getReqEduLevels(), second.getReqEduLevels())
                || !Objects.equals(first.getReqMajor(), second.getReqMajor())
                || !Objects.equals(first.getReqGradYear(), second.getReqGradYear())
                || !Objects.equals(first.getReqSkills(), second.getReqSkills())
                || !Objects.equals(first.getReqOther(), second.getReqOther())
                || !Objects.equals(first.getInternalCompensation(), second.getInternalCompensation())
                || !Objects.equals(first.getContactName(), second.getContactName())
                || !Objects.equals(first.getContactInfo(), second.getContactInfo())
                || !Objects.equals(first.getInternalRemark(), second.getInternalRemark())
                || !Objects.equals(first.getRecommended(), second.getRecommended());
    }

    private JobPostEntity mergePatch(JobPostEntity readMerged) {
        JobPostEntity updatePatch = BeanUtil.copyProperties(readMerged, JobPostEntity.class);
        updatePatch.setId(null);
        updatePatch.setSourceType(null);
        updatePatch.setSourceUrl(null);
        updatePatch.setCompanyName(null);
        updatePatch.setPositionName(null);
        updatePatch.setJobCategory(null);
        updatePatch.setJobTags(null);
        updatePatch.setStatus(null);
        updatePatch.setRecycleReason(null);
        updatePatch.setRecycledAt(null);
        updatePatch.setCreatedBy(null);
        updatePatch.setCreatedAt(null);
        updatePatch.setUpdatedAt(null);
        return updatePatch;
    }

    private String cleanReason(String readReason) {
        String readValue = StringUtils.hasText(readReason) ? readReason.trim() : "人工删除";
        return readValue.length() <= 512 ? readValue : readValue.substring(0, 512);
    }

    private void applyDefaultDeadline(JobPostEntity updateJob) {
        if (updateJob.getSourceType() == SourceType.CRAWL
                && (updateJob.getStatus() == JobPostStatus.OFFLINE
                        || updateJob.getStatus() == JobPostStatus.PUBLISHED)
                && updateJob.getApplicationDeadline() == null) {
            updateJob.setApplicationDeadline(
                    LocalDate.now(BUSINESS_TIME_ZONE).plusMonths(1));
        }
    }

    private void prepareRecycleFields(JobPostEntity updateJob) {
        if (updateJob.getStatus() == JobPostStatus.RECYCLED) {
            updateJob.setRecommended(false);
            updateJob.setRecycleReason(cleanReason(updateJob.getRecycleReason()));
            updateJob.setRecycledAt(LocalDateTime.now(BUSINESS_TIME_ZONE));
        }
    }

    private void prepareNewVersion(JobPostEntity job) {
        job.setVersion(0L);
        job.setRecordKind("NORMAL");
        if (writeGuard.enabled() && job.getStatus() == null) job.setStatus(JobPostStatus.OFFLINE);
        if (writeGuard.actor() != null) job.setCreatedBy(writeGuard.actor());
    }

    // ==================== 私有方法 ====================

    private LambdaQueryWrapper<JobPostEntity> buildJobQuery(JobPostQueryRequest readQuery) {
        return buildJobQuery(readQuery, false);
    }

    private LambdaQueryWrapper<JobPostEntity> buildJobQuery(JobPostQueryRequest readQuery,
                                                          boolean readFullText) {
        LambdaQueryWrapper<JobPostEntity> buildQuery = new LambdaQueryWrapper<>();
        buildQuery.eq(readQuery.getJobCategory() != null, JobPostEntity::getJobCategory, readQuery.getJobCategory())
         .eq(readQuery.getJobSubCategory() != null, JobPostEntity::getJobSubCategory, readQuery.getJobSubCategory())
         .eq(readQuery.getRecruitType() != null, JobPostEntity::getRecruitType, readQuery.getRecruitType())
         .eq(readQuery.getWorkDurationType() != null, JobPostEntity::getWorkDurationType, readQuery.getWorkDurationType())
         .eq(readQuery.getWorkPeriodType() != null, JobPostEntity::getWorkPeriodType, readQuery.getWorkPeriodType())
         .eq(readQuery.getWorkMode() != null, JobPostEntity::getWorkMode, readQuery.getWorkMode())
         .and(readQuery.getReqEduLevel() != null, readEducation -> readEducation
                 .eq(JobPostEntity::getReqEduLevel, readQuery.getReqEduLevel())
                 .or().apply("JSON_CONTAINS(req_edu_levels, JSON_QUOTE({0}))",
                         readQuery.getReqEduLevel().name()))
         .ge(readQuery.getSalaryMin() != null, JobPostEntity::getSalaryMax, readQuery.getSalaryMin())
         .le(readQuery.getSalaryMax() != null, JobPostEntity::getSalaryMin, readQuery.getSalaryMax())
         .eq(readQuery.getRecommended() != null, JobPostEntity::getRecommended, readQuery.getRecommended())
         .eq(readQuery.getStatus() != null, JobPostEntity::getStatus, readQuery.getStatus())
         .eq(readQuery.getSourceType() != null, JobPostEntity::getSourceType, readQuery.getSourceType())
         .and(Boolean.TRUE.equals(readQuery.getInternalApply()), readSource -> readSource
                 .isNull(JobPostEntity::getSourceUrl)
                 .or().eq(JobPostEntity::getSourceUrl, ""));
        applyRegionFilters(buildQuery, readQuery);
        normalizedJobTags(readQuery.getJobTags()).forEach(readTag -> buildQuery.apply(
                "JSON_CONTAINS(job_tags, JSON_QUOTE({0}))", readTag.name()));
        if (StringUtils.hasText(readQuery.getKeyword())) {
            if (readFullText) {
                String readPattern = literalContainsPattern(readQuery.getKeyword().trim());
                buildQuery.and(readKeyword -> {
                    for (int readIndex = 0; readIndex < ADMIN_FULL_TEXT_COLUMNS.size(); readIndex++) {
                        if (readIndex > 0) {
                            readKeyword.or();
                        }
                        readKeyword.apply(ADMIN_FULL_TEXT_COLUMNS.get(readIndex)
                                + " LIKE {0} ESCAPE '!'", readPattern);
                    }
                });
            } else {
                buildQuery.and(readKeyword -> readKeyword
                        .like(JobPostEntity::getPositionName, readQuery.getKeyword())
                        .or().like(JobPostEntity::getCompanyName, readQuery.getKeyword()));
            }
        }
        sortJobs(buildQuery, readQuery.getSortBy(), readQuery.getStatus());
        return buildQuery;
    }

    private void applyRegionFilters(
            LambdaQueryWrapper<JobPostEntity> updateQuery,
            JobPostQueryRequest readQuery) {
        Region readProvince = resolveProvinceFilter(
                readQuery.getProvinceCode(), readQuery.getWorkProvince());
        if (readProvince != null) {
            Set<String> readAliases = readRegions.provinceAliases(readProvince.code());
            updateQuery.and(readRegion -> readRegion
                    .eq(JobPostEntity::getProvinceCode, readProvince.code())
                    .or(readLegacy -> readLegacy
                            .and(readMissingCode -> readMissingCode
                                    .isNull(JobPostEntity::getProvinceCode)
                                    .or().eq(JobPostEntity::getProvinceCode, ""))
                            .in(JobPostEntity::getWorkProvince, readAliases)));
        } else if (StringUtils.hasText(readQuery.getWorkProvince())) {
            updateQuery.eq(JobPostEntity::getWorkProvince, readQuery.getWorkProvince().trim());
        }

        Region readCity = resolveCityFilter(
                readQuery.getCityCode(), readQuery.getWorkCity(),
                readProvince == null ? null : readProvince.code());
        if (readCity == null) {
            if (StringUtils.hasText(readQuery.getWorkCity())) {
                String readLegacyCity = readQuery.getWorkCity().trim();
                updateQuery.and(readLegacy -> readLegacy
                        .eq(JobPostEntity::getWorkCity, readLegacyCity)
                        .or().apply("JSON_CONTAINS(work_cities, JSON_QUOTE({0}))", readLegacyCity));
            }
            return;
        }
        if (readProvince != null && !readCity.provinceCode().equals(readProvince.code())) {
            throw regionValidation("城市代码不属于所选省份");
        }
        Set<String> readAliases = readRegions.cityAliases(readCity.code());
        updateQuery.and(readRegion -> readRegion
                .apply("JSON_CONTAINS(city_codes, JSON_QUOTE({0}))", readCity.code())
                .or(readLegacy -> readLegacy
                        .and(readMissingCodes -> readMissingCodes
                                .isNull(JobPostEntity::getCityCodes)
                                .or().apply("JSON_LENGTH(city_codes) = 0"))
                        .and(readNames -> appendLegacyCityAliases(readNames, readAliases))));
    }

    private void appendLegacyCityAliases(
            LambdaQueryWrapper<JobPostEntity> updateQuery,
            Collection<String> readAliases) {
        int readIndex = 0;
        for (String readAlias : readAliases) {
            if (readIndex++ > 0) {
                updateQuery.or();
            }
            updateQuery.eq(JobPostEntity::getWorkCity, readAlias)
                    .or().apply("JSON_CONTAINS(work_cities, JSON_QUOTE({0}))", readAlias);
        }
    }

    private Region resolveProvinceFilter(String readCode, String readDisplayName) {
        String readCleanCode = AdministrativeRegionRegistry.cleanCode(readCode);
        Region readByCode = null;
        if (StringUtils.hasText(readCleanCode)) {
            readByCode = readRegions.province(readCleanCode)
                    .orElseThrow(() -> regionValidation("省级行政区代码无效"));
        }
        Region readByName = StringUtils.hasText(readDisplayName)
                ? readRegions.resolveProvince(readDisplayName).orElse(null) : null;
        if (readByCode != null && readByName != null
                && !readByCode.code().equals(readByName.code())) {
            throw regionValidation("省份代码与展示名不一致");
        }
        if (readByCode != null && StringUtils.hasText(readDisplayName) && readByName == null) {
            throw regionValidation("省份展示名无法与代码核对");
        }
        return readByCode == null ? readByName : readByCode;
    }

    private Region resolveCityFilter(
            String readCode,
            String readDisplayName,
            String readProvinceCode) {
        String readCleanCode = AdministrativeRegionRegistry.cleanCode(readCode);
        Region readByCode = null;
        if (StringUtils.hasText(readCleanCode)) {
            readByCode = readRegions.city(readCleanCode)
                    .orElseThrow(() -> regionValidation("城市行政区代码无效"));
        }
        Region readByName = StringUtils.hasText(readDisplayName)
                ? readRegions.resolveCity(readDisplayName, readProvinceCode).orElse(null) : null;
        if (readByCode != null && readByName != null
                && !readByCode.code().equals(readByName.code())) {
            throw regionValidation("城市代码与展示名不一致");
        }
        if (readByCode != null && StringUtils.hasText(readDisplayName) && readByName == null) {
            throw regionValidation("城市展示名无法与代码核对");
        }
        return readByCode == null ? readByName : readByCode;
    }

    private String literalContainsPattern(String readKeyword) {
        // Explicit escape character keeps literal matching independent of MySQL backslash mode.
        return "%" + readKeyword.replace("!", "!!")
                .replace("\\", "!\\").replace("%", "!%").replace("_", "!_") + "%";
    }

    private void sortJobs(
            LambdaQueryWrapper<JobPostEntity> buildQuery,
            JobPostSort readSort,
            JobPostStatus readStatus) {
        if (readSort == JobPostSort.DEADLINE) {
            buildQuery.last("ORDER BY application_deadline IS NULL, application_deadline ASC, "
                    + "created_at DESC, id DESC");
            return;
        }
        if (readSort == JobPostSort.DEADLINE_DESC) {
            buildQuery.last("ORDER BY application_deadline IS NULL, application_deadline DESC, "
                    + "created_at DESC, id DESC");
            return;
        }
        if (readStatus == JobPostStatus.RECYCLED) {
            buildQuery.orderByDesc(JobPostEntity::getRecycledAt)
                    .orderByDesc(JobPostEntity::getCreatedAt)
                    .orderByDesc(JobPostEntity::getId);
            return;
        }
        buildQuery.orderByDesc(JobPostEntity::getCreatedAt)
                .orderByDesc(JobPostEntity::getId);
    }

    private PageResult<JobPostResponse> mapPage(Page<JobPostEntity> readEntities) {
        List<JobPostResponse> readJobs = readEntities.getRecords().stream()
                .map(this::toResponse)
                .toList();
        mapApplications(readJobs);

        PageResult<JobPostResponse> readPage = new PageResult<>(readEntities.getTotal(),
                (int) readEntities.getCurrent(), (int) readEntities.getSize());
        readPage.addAll(readJobs);
        return readPage;
    }

    private void mapApplications(List<? extends JobPostResponse> updateJobs) {
        if (updateJobs.isEmpty()) {
            return;
        }
        List<Long> readJobIds = updateJobs.stream().map(JobPostResponse::getId).toList();
        Map<Long, Long> readCounts = readAnswerMapper.countApplications(readJobIds).stream()
                .collect(Collectors.toMap(JobPostApplicationCount::getJobPostId,
                        JobPostApplicationCount::getApplicationCount));
        updateJobs.forEach(updateJob -> updateJob.setApplicationCount(
                readCounts.getOrDefault(updateJob.getId(), 0L)));
    }

    private JobPostResponse toResponse(JobPostEntity entity) {
        JobPostResponse resp = toInternalResponse(entity);
        if (resp == null) return null;
        resp.setRecycleReason(publicRecycleReason(entity.getRecycleReason()));
        return resp;
    }

    private JobPostResponse toInternalResponse(JobPostEntity entity) {
        if (entity == null) return null;
        JobPostResponse resp = BeanUtil.copyProperties(entity, JobPostResponse.class);
        copyRequirements(entity, resp);
        resp.setRestorable(!(entity.getStatus() == JobPostStatus.RECYCLED
                && dedupRecycleMetadata(entity.getRecycleReason()) != null));
        resp.setFavorited(false);
        resp.setApplicationCount(0L);
        return resp;
    }

    private JobPostAdminResponse toAdminResponse(JobPostEntity entity) {
        JobPostAdminResponse resp = toInternalAdminResponse(entity);
        if (resp != null) {
            resp.setRecycleReason(publicRecycleReason(entity.getRecycleReason()));
        }
        return resp;
    }

    private JobPostAdminResponse toInternalAdminResponse(JobPostEntity entity) {
        if (entity == null) return null;
        JobPostAdminResponse resp = BeanUtil.copyProperties(entity, JobPostAdminResponse.class);
        copyRequirements(entity, resp);
        resp.setRestorable(!(entity.getStatus() == JobPostStatus.RECYCLED
                && dedupRecycleMetadata(entity.getRecycleReason()) != null));
        resp.setApplicationCount(0L);
        return resp;
    }

    private void normalizeRequirements(JobPostEntity updateJob) {
        normalizeRegions(updateJob, displayCities(updateJob));

        List<EduLevel> readEducation = updateJob.getReqEduLevels() == null
                ? List.of() : updateJob.getReqEduLevels().stream().filter(Objects::nonNull)
                .collect(Collectors.collectingAndThen(
                        Collectors.toCollection(LinkedHashSet::new), List::copyOf));
        if (readEducation.isEmpty() && updateJob.getReqEduLevel() != null) {
            readEducation = List.of(updateJob.getReqEduLevel());
        }
        updateJob.setReqEduLevels(readEducation.isEmpty() ? null : readEducation);
        updateJob.setReqEduLevel(readEducation.isEmpty() ? null : readEducation.get(0));

        if (updateJob.getJobTags() != null) {
            updateJob.setJobTags(normalizedJobTags(updateJob.getJobTags()));
        }
    }

    private List<String> displayCities(JobPostEntity readJob) {
        List<String> readCities = readJob.getWorkCities() == null ? List.of()
                : readJob.getWorkCities().stream()
                .filter(StringUtils::hasText).map(String::trim)
                .collect(Collectors.collectingAndThen(
                        Collectors.toCollection(LinkedHashSet::new), List::copyOf));
        if (readCities.isEmpty() && StringUtils.hasText(readJob.getWorkCity())) {
            return List.of(readJob.getWorkCity().trim());
        }
        return readCities;
    }

    private boolean regionUpdateRequested(JobPostRequest readRequest) {
        return readRequest.getWorkProvince() != null
                || readRequest.getProvinceCode() != null
                || readRequest.getWorkCity() != null
                || readRequest.getWorkCities() != null
                || readRequest.getCityCodes() != null;
    }

    private JobPostEntity finalRegionState(
            JobPostEntity readCurrent,
            JobPostRequest readRequest) {
        JobPostEntity updateFinal = BeanUtil.copyProperties(readCurrent, JobPostEntity.class);
        if (readRequest.getWorkProvince() != null) {
            updateFinal.setWorkProvince(readRequest.getWorkProvince());
            if (readRequest.getProvinceCode() == null) {
                updateFinal.setProvinceCode(null);
            }
        }
        if (readRequest.getProvinceCode() != null) {
            updateFinal.setProvinceCode(readRequest.getProvinceCode());
        }
        if (readRequest.getWorkCities() != null) {
            updateFinal.setWorkCities(readRequest.getWorkCities());
            updateFinal.setWorkCity(null);
            if (readRequest.getCityCodes() == null) {
                updateFinal.setCityCodes(null);
            }
        } else if (readRequest.getWorkCity() != null) {
            updateFinal.setWorkCities(null);
            updateFinal.setWorkCity(readRequest.getWorkCity());
            if (readRequest.getCityCodes() == null) {
                updateFinal.setCityCodes(null);
            }
        }
        if (readRequest.getCityCodes() != null) {
            updateFinal.setCityCodes(readRequest.getCityCodes());
        }
        normalizeRegions(updateFinal, displayCities(updateFinal));
        return updateFinal;
    }

    private void clearNullRegionColumns(
            Long readId,
            JobPostEntity readFinal,
            LocalDateTime readUpdatedAt) {
        LambdaUpdateWrapper<JobPostEntity> updateNulls = new LambdaUpdateWrapper<JobPostEntity>()
                .eq(JobPostEntity::getId, readId);
        boolean readHasNull = false;
        if (readFinal.getWorkProvince() == null) {
            updateNulls.set(JobPostEntity::getWorkProvince, null);
            readHasNull = true;
        }
        if (readFinal.getProvinceCode() == null) {
            updateNulls.set(JobPostEntity::getProvinceCode, null);
            readHasNull = true;
        }
        if (readFinal.getWorkCity() == null) {
            updateNulls.set(JobPostEntity::getWorkCity, null);
            readHasNull = true;
        }
        if (readFinal.getWorkCities() == null) {
            updateNulls.set(JobPostEntity::getWorkCities, null);
            readHasNull = true;
        }
        if (readFinal.getCityCodes() == null) {
            updateNulls.set(JobPostEntity::getCityCodes, null);
            readHasNull = true;
        }
        if (readHasNull) {
            updateNulls.set(JobPostEntity::getUpdatedAt, readUpdatedAt);
            if (baseMapper.update(null, updateNulls) != 1) {
                throw ServiceException.of(ResultCode.CONFLICT,
                        "岗位地区更新失败，请刷新后重试");
            }
        }
    }

    private void normalizeRegions(JobPostEntity updateJob, List<String> readDisplayCities) {
        String readProvinceCode = AdministrativeRegionRegistry.cleanCode(
                updateJob.getProvinceCode());
        String readProvinceName = cleanRegionName(updateJob.getWorkProvince());
        Region readProvince = null;
        if (StringUtils.hasText(readProvinceCode)) {
            readProvince = readRegions.province(readProvinceCode)
                    .orElseThrow(() -> regionValidation("省级行政区代码无效"));
        }
        if (StringUtils.hasText(readProvinceName)) {
            Region readNamedProvince = readRegions.resolveProvince(readProvinceName).orElse(null);
            if (readProvince != null && readNamedProvince == null) {
                throw regionValidation("省份展示名无法与代码核对");
            }
            if (readProvince != null && !readProvince.code().equals(readNamedProvince.code())) {
                throw regionValidation("省份代码与展示名不一致");
            }
            if (readProvince == null) {
                readProvince = readNamedProvince;
            }
        }

        boolean readCodesSupplied = updateJob.getCityCodes() != null;
        List<String> readCityCodes = normalizeSuppliedCityCodes(updateJob.getCityCodes());
        List<Region> readCodeCities = new ArrayList<>();
        for (String readCityCode : readCityCodes) {
            readCodeCities.add(readRegions.city(readCityCode)
                    .orElseThrow(() -> regionValidation("城市行政区代码无效: " + readCityCode)));
        }
        if (readCodesSupplied && readCityCodes.isEmpty() && !readDisplayCities.isEmpty()) {
            throw regionValidation("城市代码与展示名数量不一致");
        }

        if (!readCodeCities.isEmpty()) {
            if (!readDisplayCities.isEmpty()
                    && readDisplayCities.size() != readCodeCities.size()) {
                throw regionValidation("城市代码与展示名数量不一致");
            }
            if (!readDisplayCities.isEmpty()) {
                for (int readIndex = 0; readIndex < readCodeCities.size(); readIndex++) {
                    Region readCodedCity = readCodeCities.get(readIndex);
                    Region readNamedCity = readRegions.resolveCity(
                            readDisplayCities.get(readIndex), readCodedCity.provinceCode())
                            .orElse(null);
                    if (readNamedCity == null || !readNamedCity.code().equals(readCodedCity.code())) {
                        throw regionValidation("城市代码与展示名不一致: "
                                + readDisplayCities.get(readIndex));
                    }
                }
            } else {
                readDisplayCities = readCodeCities.stream().map(Region::name).toList();
            }
        } else if (!readDisplayCities.isEmpty()) {
            String readResolveProvinceCode = readProvince == null ? null : readProvince.code();
            List<Region> readResolvedCities = readDisplayCities.stream()
                    .map(readName -> readRegions.resolveCity(readName, readResolveProvinceCode)
                            .or(() -> readRegions.resolveCity(readName, null)).orElse(null))
                    .toList();
            if (readResolvedCities.stream().allMatch(Objects::nonNull)) {
                readCodeCities = readResolvedCities;
                readCityCodes = readResolvedCities.stream().map(Region::code).toList();
            }
        }

        if (!readCodeCities.isEmpty()) {
            String readExpectedProvinceCode = readProvince == null ? null : readProvince.code();
            if (readExpectedProvinceCode != null && readCodeCities.stream()
                    .anyMatch(readCity -> !readCity.provinceCode()
                            .equals(readExpectedProvinceCode))) {
                throw regionValidation("城市代码不属于所选省份");
            }
        }

        updateJob.setWorkCities(readDisplayCities.isEmpty() ? null : List.copyOf(readDisplayCities));
        updateJob.setWorkCity(readDisplayCities.isEmpty() ? null : readDisplayCities.get(0));
        updateJob.setCityCodes(readCityCodes.isEmpty() ? null : List.copyOf(readCityCodes));
        updateJob.setProvinceCode(readProvince == null ? null : readProvince.code());
        updateJob.setWorkProvince(StringUtils.hasText(readProvinceName)
                ? readProvinceName : (readProvince == null ? null : readProvince.name()));
    }

    private List<String> normalizeSuppliedCityCodes(List<String> readCodes) {
        if (readCodes == null || readCodes.isEmpty()) {
            return List.of();
        }
        List<String> readNormalized = readCodes.stream()
                .map(AdministrativeRegionRegistry::cleanCode).toList();
        if (readNormalized.stream().anyMatch(readCode -> !StringUtils.hasText(readCode))) {
            throw regionValidation("城市行政区代码不能为空");
        }
        if (new LinkedHashSet<>(readNormalized).size() != readNormalized.size()) {
            throw regionValidation("城市行政区代码不能重复");
        }
        return readNormalized;
    }

    private String cleanRegionName(String readName) {
        return StringUtils.hasText(readName)
                ? Normalizer.normalize(readName.trim(), Normalizer.Form.NFKC) : null;
    }

    private ServiceException regionValidation(String readMessage) {
        return ServiceException.of(ResultCode.VALIDATE_FAILED, readMessage);
    }

    private List<JobTag> normalizedJobTags(List<JobTag> readTags) {
        if (readTags == null || readTags.isEmpty()) {
            return readTags == null ? List.of() : List.copyOf(readTags);
        }
        if (readTags.stream().anyMatch(Objects::isNull)) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "岗位标签不能为空");
        }
        return readTags.stream().distinct().sorted().toList();
    }

    private void copyRequirements(JobPostEntity readJob, JobPostResponse updateResponse) {
        List<String> readDisplayCities = readJob.getWorkCities() == null
                || readJob.getWorkCities().isEmpty()
                ? (StringUtils.hasText(readJob.getWorkCity()) ? List.of(readJob.getWorkCity()) : List.of())
                : readJob.getWorkCities();
        updateResponse.setWorkCities(readDisplayCities);
        List<String> readCityCodes = readJob.getCityCodes();
        if ((readCityCodes == null || readCityCodes.isEmpty()) && !readDisplayCities.isEmpty()) {
            String readProvinceCode = StringUtils.hasText(readJob.getProvinceCode())
                    ? readJob.getProvinceCode()
                    : readRegions.resolveProvince(readJob.getWorkProvince())
                            .map(Region::code).orElse(null);
            List<Region> readResolvedCities = readDisplayCities.stream()
                    .map(readName -> readRegions.resolveCity(readName, readProvinceCode).orElse(null))
                    .toList();
            if (readResolvedCities.stream().allMatch(Objects::nonNull)) {
                readCityCodes = readResolvedCities.stream().map(Region::code).toList();
            }
        }
        updateResponse.setCityCodes(readCityCodes == null ? List.of() : List.copyOf(readCityCodes));
        if (!StringUtils.hasText(updateResponse.getProvinceCode())) {
            String readInferredProvinceCode = readRegions.resolveProvince(readJob.getWorkProvince())
                    .map(Region::code).orElse(null);
            updateResponse.setProvinceCode(readInferredProvinceCode);
        }
        updateResponse.setReqEduLevels(readJob.getReqEduLevels() == null || readJob.getReqEduLevels().isEmpty()
                ? (readJob.getReqEduLevel() == null ? List.of() : List.of(readJob.getReqEduLevel()))
                : readJob.getReqEduLevels());
        updateResponse.setJobTags(readJob.getJobTags() == null
                ? List.of() : List.copyOf(readJob.getJobTags()));
    }
}
