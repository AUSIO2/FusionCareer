package com.fusioncareer.dto.res;

import com.fusioncareer.enums.*;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class JobPostResponse {
    private Long id;
    private Long version;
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
    private WorkDurationType workDurationType;
    private WorkPeriodType workPeriodType;
    private WorkMode workMode;
    private String workCity;
    private List<String> workCities;
    private List<String> cityCodes;
    private String workProvince;
    private String provinceCode;
    private String workLocation;
    private Integer salaryMin;
    private Integer salaryMax;
    private String salaryDisplay;
    private String jobDesc;
    private EduLevel reqEduLevel;
    private List<EduLevel> reqEduLevels;
    private String reqMajor;
    private String reqGradYear;
    private String reqSkills;
    private String reqOther;
    private List<JobTag> jobTags;
    private Boolean favorited = false;
    private Boolean recommended;
    private Long applicationCount;
    private JobPostStatus status;
    private String recycleReason;
    private LocalDateTime recycledAt;
    private Boolean restorable = true;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
