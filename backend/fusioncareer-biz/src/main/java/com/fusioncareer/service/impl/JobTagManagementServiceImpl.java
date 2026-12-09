package com.fusioncareer.service.impl;

import com.fusioncareer.dto.req.JobPostRequest;
import com.fusioncareer.dto.res.JobPostAdminResponse;
import com.fusioncareer.dto.res.JobPostResponse;
import com.fusioncareer.entity.JobTagAuditEntity;
import com.fusioncareer.enums.JobTag;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.JobTagAuditMapper;
import com.fusioncareer.service.JobPostService;
import com.fusioncareer.service.JobTagManagementService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class JobTagManagementServiceImpl implements JobTagManagementService {

    private static final int MAX_POLICY_VERSION_CHARS = 64;
    private static final int MAX_EVIDENCE_CHARS = 512;

    private final JobPostService manageJobs;
    private final JobTagAuditMapper createAudits;

    @Override
    @Transactional
    public JobPostResponse createTaggedJob(JobPostRequest request, Long operatorUserId) {
        validateMetadata(request, operatorUserId, false);
        JobPostResponse createJob = manageJobs.createJobPost(request);
        writeAudit(createJob.getId(), operatorUserId, List.of(), createJob.getJobTags(), request);
        return createJob;
    }

    @Override
    @Transactional
    public void updateTaggedJob(
            Long jobPostId,
            JobPostRequest request,
            Long operatorUserId) {
        validateMetadata(request, operatorUserId, true);
        JobPostAdminResponse readBefore = manageJobs.getAdminJobPost(jobPostId);
        if (readBefore == null) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "岗位不存在");
        }
        manageJobs.updateJobPost(jobPostId, request);
        JobPostAdminResponse readAfter = manageJobs.getAdminJobPost(jobPostId);
        List<JobTag> readBeforeTags = safeTags(readBefore.getJobTags());
        List<JobTag> readAfterTags = safeTags(readAfter.getJobTags());
        if (!Objects.equals(readBeforeTags, readAfterTags)) {
            writeAudit(jobPostId, operatorUserId, readBeforeTags, readAfterTags, request);
        }
    }

    private void validateMetadata(
            JobPostRequest request,
            Long operatorUserId,
            boolean requireVersion) {
        if (request == null || request.getJobTags() == null) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "岗位标签请求不能为空");
        }
        if (operatorUserId == null || operatorUserId <= 0) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "无法确认标签操作人");
        }
        if (requireVersion && request.getExpectedUpdatedAt() == null && request.getExpectedVersion() == null) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    "修改岗位标签必须提供 expectedUpdatedAt");
        }
        String readPolicy = cleanRequired(
                request.getJobTagPolicyVersion(), MAX_POLICY_VERSION_CHARS, "标签规则版本");
        String readEvidence = cleanRequired(
                request.getJobTagEvidence(), MAX_EVIDENCE_CHARS, "标签依据");
        request.setJobTagPolicyVersion(readPolicy);
        request.setJobTagEvidence(readEvidence);
    }

    private String cleanRequired(String value, int limit, String name) {
        if (!StringUtils.hasText(value)) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, name + "不能为空");
        }
        String readValue = value.trim();
        if (readValue.codePointCount(0, readValue.length()) > limit) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    name + "最多 " + limit + " 个字符");
        }
        return readValue;
    }

    private void writeAudit(
            Long jobPostId,
            Long operatorUserId,
            List<JobTag> beforeTags,
            List<JobTag> afterTags,
            JobPostRequest request) {
        JobTagAuditEntity createAudit = new JobTagAuditEntity();
        createAudit.setJobPostId(jobPostId);
        createAudit.setOperatorUserId(operatorUserId);
        createAudit.setBeforeTags(safeTags(beforeTags));
        createAudit.setAfterTags(safeTags(afterTags));
        createAudit.setPolicyVersion(request.getJobTagPolicyVersion());
        createAudit.setEvidence(request.getJobTagEvidence());
        createAudits.insert(createAudit);
    }

    private List<JobTag> safeTags(List<JobTag> tags) {
        return tags == null ? List.of() : tags.stream().distinct().sorted().toList();
    }
}
