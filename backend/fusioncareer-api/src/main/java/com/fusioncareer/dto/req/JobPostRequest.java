package com.fusioncareer.dto.req;

import com.fusioncareer.enums.*;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class JobPostRequest {
    /** Optional optimistic version used by administrative updates. */
    private LocalDateTime expectedUpdatedAt;
    private Long expectedVersion;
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
    private List<String> workCities;
    /** GB/T 2260 六位城市（地级）代码，与 workCities 顺序一致。 */
    private List<String> cityCodes;
    private String workProvince;
    /** GB/T 2260 六位省级行政区代码。 */
    private String provinceCode;
    private String workLocation;
    private Integer salaryMin;
    private Integer salaryMax;
    private String salaryDisplay;
    private String careerDirection;
    private String jobDesc;
    private EduLevel reqEduLevel;
    private List<EduLevel> reqEduLevels;
    private String reqMajor;
    private String reqGradYear;
    private String reqSkills;
    private String reqOther;
    private String internalCompensation;
    private String contactName;
    private String contactInfo;
    private String internalRemark;
    /** null 表示更新时保留原值，空数组表示明确清空。 */
    private List<JobTag> jobTags;
    /** 人工标签判定规则版本；仅在管理员显式修改 jobTags 时使用。 */
    private String jobTagPolicyVersion;
    /** 人工标签依据；仅进入标签审计，不写入岗位公开字段。 */
    private String jobTagEvidence;
    private Boolean recommended;
    private JobPostStatus status;
    private String recycleReason;
}
