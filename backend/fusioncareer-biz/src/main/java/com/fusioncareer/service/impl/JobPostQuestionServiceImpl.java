package com.fusioncareer.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fusioncareer.dto.req.JobPostQuestionRequest;
import com.fusioncareer.dto.res.JobPostQuestionResponse;
import com.fusioncareer.entity.JobPostQuestionEntity;
import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.entity.QuestionnaireAnswerEntity;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.JobPostMapper;
import com.fusioncareer.mapper.QuestionnaireAnswerMapper;
import com.fusioncareer.adminai.JobPostWriteGuard;
import com.fusioncareer.enums.QuestionType;
import com.fusioncareer.mapper.JobPostQuestionMapper;
import com.fusioncareer.service.JobPostQuestionService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.ArrayList;
import java.util.List;

/**
 * 岗位投递问卷题目 Service 实现
 * <p>
 * 采用「整组替换」策略：管理员每次保存问卷时，先删除旧题目再批量插入新题目。
 *
 * @author Xiong Heng
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JobPostQuestionServiceImpl extends ServiceImpl<JobPostQuestionMapper, JobPostQuestionEntity>
        implements JobPostQuestionService {

    private final ObjectMapper objectMapper;
    private final JobPostMapper jobMapper;
    private final QuestionnaireAnswerMapper answerMapper;
    private final JobPostWriteGuard writeGuard;

    @Transactional
    @Override
    public List<JobPostQuestionResponse> saveQuestions(Long jobPostId, List<JobPostQuestionRequest> questions) {
        return saveQuestions(jobPostId, questions, null);
    }

    @Transactional
    @Override
    public List<JobPostQuestionResponse> saveQuestions(Long jobPostId, List<JobPostQuestionRequest> questions,
                                                      Long expectedVersion) {
        JobPostEntity parent = lockTemplateParent(jobPostId, expectedVersion);
        // 1. 删除该岗位的旧问题
        remove(new LambdaQueryWrapper<JobPostQuestionEntity>()
                .eq(JobPostQuestionEntity::getJobPostId, jobPostId));

        // 2. 批量插入新问题
        List<JobPostQuestionEntity> entities = questions.stream().map(q -> {
            JobPostQuestionEntity entity = BeanUtil.copyProperties(q, JobPostQuestionEntity.class, "options");
            entity.setJobPostId(jobPostId);
            entity.setSortOrder(q.getSortOrder() != null ? q.getSortOrder() : 0);
            entity.setOptions(serializeOptions(q.getOptions()));
            entity.setRequired(q.getRequired() != null ? q.getRequired() : true);
            return entity;
        }).toList();

        entities.forEach(this::save);
        log.info("岗位 {} 问卷已更新，共 {} 道题", jobPostId, entities.size());
        updateTemplateVersion(parent);

        return withResumeQuestion(jobPostId, entities.stream().map(this::toResponse).toList());
    }

    private List<JobPostQuestionResponse> withResumeQuestion(
            Long jobPostId, List<JobPostQuestionResponse> questions) {
        List<JobPostQuestionResponse> readQuestions = new ArrayList<>(questions);
        if (readQuestions.stream().noneMatch(readQuestion ->
                readQuestion.getQuestionType() == QuestionType.FILE_UPLOAD)) {
            JobPostQuestionResponse createResumeQuestion = new JobPostQuestionResponse();
            createResumeQuestion.setId(0L);
            createResumeQuestion.setJobPostId(jobPostId);
            createResumeQuestion.setSortOrder(readQuestions.size() + 1);
            createResumeQuestion.setTitle("个人简历");
            createResumeQuestion.setQuestionType(QuestionType.FILE_UPLOAD);
            createResumeQuestion.setOptions(Collections.emptyList());
            createResumeQuestion.setRequired(true);
            readQuestions.add(createResumeQuestion);
        }
        return readQuestions;
    }

    @Override
    public List<JobPostQuestionResponse> listByJobPostId(Long jobPostId) {
        LambdaQueryWrapper<JobPostQuestionEntity> query = new LambdaQueryWrapper<JobPostQuestionEntity>()
                        .eq(JobPostQuestionEntity::getJobPostId, jobPostId)
                        .orderByAsc(JobPostQuestionEntity::getSortOrder);
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                && !org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            query.last("FOR SHARE");
        }
        List<JobPostQuestionEntity> entities = list(query);
        return withResumeQuestion(jobPostId, entities.stream().map(this::toResponse).toList());
    }

    @Transactional
    @Override
    public void deleteByJobPostId(Long jobPostId) {
        deleteByJobPostId(jobPostId, null);
    }

    @Transactional
    @Override
    public void deleteByJobPostId(Long jobPostId, Long expectedVersion) {
        JobPostEntity parent = lockTemplateParent(jobPostId, expectedVersion);
        remove(new LambdaQueryWrapper<JobPostQuestionEntity>()
                .eq(JobPostQuestionEntity::getJobPostId, jobPostId));
        log.info("岗位 {} 问卷已清空", jobPostId);
        updateTemplateVersion(parent);
    }

    private JobPostEntity lockTemplateParent(Long jobPostId, Long expectedVersion) {
        writeGuard.lockActor();
        JobPostEntity parent = jobMapper.selectOne(new LambdaQueryWrapper<JobPostEntity>()
                .eq(JobPostEntity::getId, jobPostId).last("FOR UPDATE"));
        if (parent == null) {
            if (writeGuard.enabled()) throw ServiceException.of(ResultCode.NOT_FOUND, "岗位不存在");
            return null;
        }
        writeGuard.requireVersion(parent, expectedVersion);
        writeGuard.requireContent(parent);
        if (writeGuard.enabled() && parent.getStatus() != JobPostStatus.OFFLINE) {
            throw ServiceException.of(ResultCode.CONFLICT, "QUESTIONNAIRE_REQUIRES_OFFLINE");
        }
        if (writeGuard.enabled() && answerMapper.selectCount(new LambdaQueryWrapper<QuestionnaireAnswerEntity>()
                .eq(QuestionnaireAnswerEntity::getJobPostId, jobPostId)) > 0) {
            throw ServiceException.of(ResultCode.CONFLICT, "QUESTIONNAIRE_HISTORY_LOCKED");
        }
        return parent;
    }

    private void updateTemplateVersion(JobPostEntity before) {
        if (before == null) return;
        JobPostEntity patch = new JobPostEntity();
        patch.setId(before.getId());
        patch.setVersion(JobPostWriteGuard.version(before) + 1);
        java.time.LocalDateTime now = java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"));
        patch.setUpdatedAt(before.getUpdatedAt() != null && !now.isAfter(before.getUpdatedAt())
                ? before.getUpdatedAt().plusSeconds(1) : now);
        if (jobMapper.updateById(patch) != 1) throw ServiceException.of(ResultCode.CONFLICT, "VERSION_CONFLICT");
        writeGuard.record(before, jobMapper.selectById(before.getId()));
    }

    // ── 私有工具方法 ──────────────────────────────────────────────────────────

    private String serializeOptions(List<String> options) {
        if (options == null || options.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(options);
        } catch (JsonProcessingException e) {
            log.error("选项序列化失败", e);
            return null;
        }
    }

    private List<String> deserializeOptions(String optionsJson) {
        if (optionsJson == null || optionsJson.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(optionsJson,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (JsonProcessingException e) {
            log.error("选项反序列化失败: {}", optionsJson, e);
            return Collections.emptyList();
        }
    }

    private JobPostQuestionResponse toResponse(JobPostQuestionEntity entity) {
        JobPostQuestionResponse resp = BeanUtil.copyProperties(entity, JobPostQuestionResponse.class, "options");
        resp.setOptions(deserializeOptions(entity.getOptions()));
        return resp;
    }
}
