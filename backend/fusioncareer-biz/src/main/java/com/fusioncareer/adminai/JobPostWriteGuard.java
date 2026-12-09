package com.fusioncareer.adminai;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.enums.JobCategory;
import com.fusioncareer.enums.JobPostStatus;
import com.fusioncareer.enums.SourceType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Shared policy for legacy human and crawler job mutation paths. */
@Component
@RequiredArgsConstructor
public class JobPostWriteGuard {
  private final AdminAiProperties properties;
  private final AdminPermissionService permissions;
  private final AdminAuditService audit;

  public boolean enabled() {
    return properties.isEnabled();
  }

  public void lockActor() {
    if (enabled() && !JobPostWriteContext.active() && actor() != null) permissions.lock(actor());
  }

  public Long actor() {
    if (JobPostWriteContext.active()) return JobPostWriteContext.actor();
    try {
      return StpUtil.isLogin() ? StpUtil.getLoginIdAsLong() : null;
    } catch (RuntimeException ignored) {
      return null;
    }
  }

  public void requireContent(JobPostEntity job) {
    if (!enabled() || JobPostWriteContext.active()) return;
    Long actor = actor();
    if (actor != null) requireCurrentScope(actor, "admin.job.content.write", job);
    // An authenticated internal caller has no human publication capability.
    if (job.getStatus() == JobPostStatus.PUBLISHED) {
      throw new AdminAiException(409, "PUBLISHED_EDIT_REQUIRES_UNPUBLISH", "请先确认下线，再修改已发布岗位");
    }
  }

  public void requireVersion(JobPostEntity job, Long expected) {
    if (expected == null) {
      if (enabled()) throw new AdminAiException(428, "EXPECTED_VERSION_REQUIRED", "请刷新岗位并携带当前版本重试");
      return;
    }
    if (!Objects.equals(expected, version(job))) {
      throw new AdminAiException(409, "VERSION_CONFLICT", "岗位已更新，请刷新后重新操作");
    }
  }

  public void requireCreate(JobPostEntity job) {
    if (!enabled() || JobPostWriteContext.active()) return;
    if (job.getStatus() == JobPostStatus.PUBLISHED) {
      throw new AdminAiException(422, "USE_CHANGE_SET", "发布与下线请通过变更单确认");
    }
    Long actor = actor();
    if (actor != null) requireCurrentScope(actor, "admin.job.content.write", job);
  }

  public void record(JobPostEntity before, JobPostEntity after) {
    if (!enabled()) return;
    audit.recordJobMutation(
        actor(),
        JobPostWriteContext.active()
            ? JobPostWriteContext.origin()
            : actor() == null ? "CRAWLER" : "MANUAL",
        before,
        after,
        JobPostWriteContext.changeSetId());
  }

  public void applyReadScope(LambdaQueryWrapper<JobPostEntity> query) {
    if (!enabled() || actor() == null) return;
    Map<String, Object> scope = permissions.scope(actor());
    if (Boolean.TRUE.equals(scope.get("global")) || "GLOBAL".equals(scope.get("type"))) return;
    List<SourceType> sources = new ArrayList<>();
    for (SourceType type : SourceType.values()) {
      if (contains(scope.get("sourceTypes"), type.name(), type.getCode())) sources.add(type);
    }
    List<JobCategory> categories = new ArrayList<>();
    for (JobCategory type : JobCategory.values()) {
      if (contains(scope.get("jobCategories"), type.name(), type.getCode())) categories.add(type);
    }
    if (sources.isEmpty() || categories.isEmpty()) query.apply("1 = 0");
    else
      query.in(JobPostEntity::getSourceType, sources).in(JobPostEntity::getJobCategory, categories);
  }

  public void requireRead(JobPostEntity job) {
    if (enabled() && actor() != null) permissions.requireJob(actor(), "admin.job.read", job);
  }

  private boolean contains(Object values, String name, int code) {
    return values instanceof Collection<?> list
        && list.stream()
            .anyMatch(
                value ->
                    name.equals(String.valueOf(value))
                        || String.valueOf(code).equals(String.valueOf(value)));
  }

  public static long version(JobPostEntity job) {
    return job.getVersion() == null ? 0L : job.getVersion();
  }

  private void requireCurrentScope(long actor, String permission, JobPostEntity job) {
    Map<String, Object> grant = permissions.requireCurrent(actor, permission);
    if (!permissions.covers(
        grant,
        Map.of(
            "source_type", job.getSourceType() == null ? -1 : job.getSourceType().getCode(),
            "job_category", job.getJobCategory() == null ? -1 : job.getJobCategory().getCode()))) {
      throw AdminAiException.forbidden();
    }
  }
}
