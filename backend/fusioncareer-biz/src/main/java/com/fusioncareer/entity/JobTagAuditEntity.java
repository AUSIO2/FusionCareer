package com.fusioncareer.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fusioncareer.enums.JobTag;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/** 不可变的岗位人工标签变更审计。 */
@Data
@TableName(value = "fc_job_tag_audit", autoResultMap = true)
public class JobTagAuditEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long jobPostId;
    private Long operatorUserId;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<JobTag> beforeTags;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<JobTag> afterTags;
    private String policyVersion;
    private String evidence;
    private LocalDateTime createdAt;
}
