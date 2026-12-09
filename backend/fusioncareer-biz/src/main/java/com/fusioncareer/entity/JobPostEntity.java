package com.fusioncareer.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fusioncareer.enums.*;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 岗位信息实体
 *
 * @author Xiong Heng
 */
@Data
@TableName(value = "fc_job_post", autoResultMap = true)
public class JobPostEntity implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** Monotonic business version shared by all administrative write paths. */
    private Long version;
    /** NORMAL or an explicitly classified deduplication evidence record. */
    private String recordKind;
    private SourceType sourceType;
    private String sourceUrl;
    private String companyName;
    private String department;
    private String positionName;
    private JobCategory jobCategory;
    private JobSubCategory jobSubCategory;
    private RecruitType recruitType;
    private Integer headcount;
    private String headcountDisplay;
    private LocalDate workStartDate;
    private LocalDate workEndDate;
    private LocalDate applicationDeadline;
    private Integer workDaysPerWeek;
    private String workTimeRequirement;
    private WorkDurationType workDurationType;
    private WorkPeriodType workPeriodType;
    private WorkMode workMode;
    private String workCity;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> workCities;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> cityCodes;
    private String workProvince;
    private String provinceCode;
    private String workLocation;
    private Integer salaryMin;
    private Integer salaryMax;
    private String salaryDisplay;
    private String careerDirection;
    private String jobDesc;
    private EduLevel reqEduLevel;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<EduLevel> reqEduLevels;
    private String reqMajor;
    private String reqGradYear;
    private String reqSkills;
    private String reqOther;
    private String internalCompensation;
    private String contactName;
    private String contactInfo;
    private String internalRemark;
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<JobTag> jobTags;
    private Boolean recommended;
    private JobPostStatus status;
    private String recycleReason;
    private LocalDateTime recycledAt;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
