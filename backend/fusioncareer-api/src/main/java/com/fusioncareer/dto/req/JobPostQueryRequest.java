package com.fusioncareer.dto.req;

import com.fusioncareer.enums.*;
import lombok.Data;

import java.util.List;

/**
 * 岗位筛选查询条件
 *
 * @author Xiong Heng
 */
@Data
public class JobPostQueryRequest {

    private int page = 1;
    private int size = 10;
    private JobCategory jobCategory;
    private JobSubCategory jobSubCategory;
    private RecruitType recruitType;
    private WorkDurationType workDurationType;
    private WorkPeriodType workPeriodType;
    private WorkMode workMode;
    private String workProvince;
    /** 优先按 GB/T 2260 省级代码筛选，旧字符串数据仅作为回退。 */
    private String provinceCode;
    private String workCity;
    /** 优先按 GB/T 2260 城市代码筛选，旧字符串数据仅作为回退。 */
    private String cityCode;
    private EduLevel reqEduLevel;
    private Integer salaryMin;
    private Integer salaryMax;
    private JobPostSort sortBy = JobPostSort.NEWEST;
    private Boolean recommended;
    private JobPostStatus status;
    private SourceType sourceType;
    private Boolean internalApply;
    /** 多个标签采用 AND 语义。 */
    private List<JobTag> jobTags;
    private String keyword;
    /** 管理员列表可选全文包含匹配；普通岗位查询仍只搜索岗位名和公司。 */
    private Boolean fullText = false;
}
