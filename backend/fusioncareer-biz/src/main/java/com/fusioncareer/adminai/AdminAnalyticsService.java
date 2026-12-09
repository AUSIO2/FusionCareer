package com.fusioncareer.adminai;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminAnalyticsService {
  private final AdminStore db;
  private final AdminPermissionService permissions;
  private final AdminAiProperties config;
  private final AdminJobQuery jobs;
  private final AdminAuditService audit;
  private final ThreadLocal<Long> queryDeadline = new ThreadLocal<>();
  private static final Map<String, String> LABELS =
      Map.ofEntries(
          Map.entry("jobs_by_status", "岗位状态分布"),
          Map.entry("visible_jobs", "当前有效可见岗位"),
          Map.entry("expiring_jobs", "未来七日截止岗位"),
          Map.entry("created_jobs", "新增岗位记录"),
          Map.entry("applications_by_status", "投递状态分布"),
          Map.entry("active_applications", "当前有效投递"),
          Map.entry("applicant_users", "当前有效投递人数"),
          Map.entry("review_results", "当前审核结果"),
          Map.entry("current_favorites", "现存收藏"),
          Map.entry("publish_events", "发布事件"),
          Map.entry("unpublish_events", "下线事件"));
  private static final Set<String> METRICS =
      Set.of(
          "jobs_by_status",
          "visible_jobs",
          "expiring_jobs",
          "created_jobs",
          "applications_by_status",
          "active_applications",
          "applicant_users",
          "review_results",
          "current_favorites",
          "publish_events",
          "unpublish_events");
  private static final Map<String, String> DIMENSIONS =
      Map.of(
          "status",
          "j.status",
          "sourceType",
          "j.source_type",
          "jobCategory",
          "j.job_category",
          "recruitType",
          "j.recruit_type",
          "workMode",
          "j.work_mode",
          "provinceCode",
          "j.province_code",
          "cityCode",
          "ac.city_code");
  private static final Map<String, String> DIMENSION_LABELS =
      Map.of(
          "status",
          "岗位状态",
          "sourceType",
          "岗位来源",
          "jobCategory",
          "岗位类别",
          "recruitType",
          "招聘类型",
          "workMode",
          "工作形式",
          "provinceCode",
          "省级地区代码",
          "cityCode",
          "城市代码");

  private String permission(String metric) {
    return metric.contains("application")
            || metric.equals("review_results")
            || metric.equals("applicant_users")
        ? "admin.analysis.application.read"
        : metric.equals("current_favorites")
            ? "admin.analysis.favorite.read"
            : "admin.analysis.job.read";
  }

  public Map<String, Object> catalog(long actor) {
    permissions.require(actor, null);
    return Map.of(
        "metricDefinitionVersion",
        "1",
        "metrics",
        METRICS.stream()
            .sorted()
            .filter(
                m -> {
                  try {
                    permissions.require(actor, permission(m));
                    return true;
                  } catch (AdminAiException e) {
                    return false;
                  }
                })
            .map(
                m ->
                    Map.of(
                        "id",
                        m,
                        "label",
                        LABELS.get(m),
                        "description",
                        m.equals("current_favorites")
                            ? "当前收藏存量"
                            : m.equals("created_jobs") ? "新增记录，不等于发布量" : m))
            .toList(),
        "dimensions",
        DIMENSIONS.keySet().stream()
            .sorted()
            .map(d -> Map.of("id", d, "label", DIMENSION_LABELS.get(d)))
            .toList(),
        "timezone",
        "Asia/Shanghai");
  }

  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public Map<String, Object> query(long actor, Map<String, Object> body) {
    queryDeadline.set(System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5));
    try {
      return capture(actor, body);
    } catch (DateTimeException | ClassCastException | NumberFormatException invalid) {
      throw AdminAiException.invalid("INVALID_METRIC_QUERY");
    } finally {
      queryDeadline.remove();
    }
  }

  private Map<String, Object> capture(long actor, Map<String, Object> body) {
    Instant captureStarted = Instant.now();
    if (!config.isAnalyticsEnabled())
      throw new AdminAiException(503, "ANALYTICS_DISABLED", "分析功能暂未开放");
    db.fields(
        body,
        "metrics",
        "dimensions",
        "filters",
        "from",
        "to",
        "timeRange",
        "requestId",
        "skillId");
    var metrics = (List<String>) body.getOrDefault("metrics", List.of());
    var dims = (List<String>) body.getOrDefault("dimensions", List.of());
    if (metrics.isEmpty()
        || metrics.size() > 6
        || !METRICS.containsAll(metrics)
        || dims.size() > 2
        || !DIMENSIONS.keySet().containsAll(dims))
      throw AdminAiException.invalid("INVALID_METRIC_QUERY");
    Map<String, Object> grant = null;
    for (String metric : metrics) grant = permissions.require(actor, permission(metric));
    var filters = (Map<String, Object>) body.getOrDefault("filters", Map.of());
    LocalDate today = LocalDate.now(AdminStore.ZONE);
    var q = jobs.build(actor, permission(metrics.get(0)), filters, today);
    var range = (Map<String, Object>) body.getOrDefault("timeRange", Map.of());
    Object from = body.getOrDefault("from", range.get("from")),
        to = body.getOrDefault("to", range.get("to"));
    LocalDate start = from == null ? null : LocalDate.parse(from.toString()),
        end = to == null ? null : LocalDate.parse(to.toString());
    if ((start == null) != (end == null)
        || start != null && (!end.isAfter(start) || start.plusDays(366).isBefore(end)))
      throw AdminAiException.invalid("INVALID_TIME_RANGE");
    long epoch = audit.scopeEpoch();
    var totals = values(metrics, q.where(), q.args(), today, start, end);
    var buckets = new ArrayList<Map<String, Object>>();
    if (!dims.isEmpty()) {
      String select = String.join(",", dims.stream().map(DIMENSIONS::get).toList());
      var groups =
          db.jdbc.queryForList(
              "SELECT "
                  + select
                  + " FROM fc_job_post j "
                  + (dims.contains("cityCode")
                      ? " LEFT JOIN JSON_TABLE(IFNULL(j.city_codes,JSON_ARRAY()), '$[*]'"
                          + " COLUMNS(city_code VARCHAR(6) PATH '$')) ac ON TRUE "
                      : "")
                  + " WHERE "
                  + q.where()
                  + " GROUP BY "
                  + select
                  + " LIMIT 101",
              q.args().toArray());
      if (groups.size() > 100) throw AdminAiException.invalid("BUCKET_LIMIT");
      for (var group : groups) {
        String where = q.where();
        var args = new ArrayList<>(q.args());
        var labels = new ArrayList<String>();
        for (String dim : dims) {
          String col = DIMENSIONS.get(dim), key = col.substring(col.indexOf('.') + 1);
          Object v = group.get(key);
          if (dim.equals("cityCode")) {
            if (v == null) where += " AND (j.city_codes IS NULL OR JSON_LENGTH(j.city_codes)=0)";
            else {
              where += " AND JSON_CONTAINS(j.city_codes,JSON_QUOTE(?))";
              args.add(v);
            }
          } else {
            where += " AND " + col + " <=> ?";
            args.add(v);
          }
          labels.add(dimensionLabel(dim, v));
        }
        buckets.add(
            Map.of(
                "label",
                String.join(" / ", labels),
                "values",
                values(metrics, where, args, today, start, end)));
      }
    }
    for (String metric : metrics)
      if (!permission(metric).equals("admin.analysis.job.read")) {
        boolean small =
            small(totals.get(metric))
                || buckets.stream().anyMatch(b -> small(((Map<?, ?>) b.get("values")).get(metric)));
        if (small) {
          totals.put(metric, Map.of("suppressed", true));
          for (var b : buckets)
            ((Map<String, Object>) b.get("values")).put(metric, Map.of("suppressed", true));
        }
      }
    long id = db.id();
    var result = new LinkedHashMap<String, Object>();
    result.put("queryId", Long.toString(id));
    result.put("sourceMetadata", AdminProvenance.current());
    result.put("totals", totals);
    result.put("buckets", buckets);
    result.put("normalizedFilters", filters);
    result.put("metrics", metrics);
    result.put("dimensions", dims);
    result.put(
        "timeRange",
        start == null
            ? Map.of()
            : Map.of("fromInclusive", start.toString(), "toExclusive", end.toString()));
    result.put("metricDefinitionVersion", "1");
    result.put("generatedAt", Instant.now().toString());
    result.put("captureStartedAt", captureStarted.toString());
    result.put("captureFinishedAt", Instant.now().toString());
    result.put("businessDate", today.toString());
    result.put("timezone", "Asia/Shanghai");
    result.put("scopeDataVersion", Long.toString(epoch));
    result.put("nonAdditive", dims.contains("cityCode"));
    long unknown =
        count(
            "SELECT COUNT(*) FROM fc_job_post j WHERE "
                + q.where().replace("j.record_kind='NORMAL'", "j.record_kind='UNKNOWN_LEGACY'"),
            q.args());
    result.put("excludedUnknownCount", unknown);
    result.put("completeness", unknown == 0);
    var warnings = new ArrayList<>(List.of("按当前岗位归属和授权范围统计", "历史投递流量及累计取消收藏不可用"));
    if (unknown > 0) warnings.add("存在类型未确认的旧记录，已排除并单列数量");
    result.put("warnings", warnings);
    Object coverage =
        db.required(
                "SELECT MIN(created_at) value FROM fc_admin_audit_event WHERE"
                    + " resource_type='JOB_POST'")
            .get("value");
    result.put(
        "coverageStartAt", coverage == null ? null : AdminStore.instant(coverage).toString());
    db.jdbc.update(
        "INSERT INTO"
            + " fc_admin_analytics_query(id,operator_id,grant_version,scope_data_version,query_json,result_json,expires_at)"
            + " VALUES(?,?,?,?,?,?,?)",
        id,
        actor,
        AdminStore.number(grant.get("version")),
        epoch,
        db.json(body),
        db.json(result),
        Timestamp.from(Instant.now().plusSeconds(604800)));
    return result;
  }

  private boolean small(Object value) {
    if (value instanceof Number n) return n.longValue() > 0 && n.longValue() < 5;
    if (value instanceof Map<?, ?> m) return m.values().stream().anyMatch(this::small);
    return false;
  }

  private String dimensionLabel(String dimension, Object value) {
    if (value == null) return "未知";
    String code = value.toString();
    return switch (dimension) {
      case "status" ->
          Arrays.stream(com.fusioncareer.enums.JobPostStatus.values())
              .filter(v -> String.valueOf(v.getCode()).equals(code))
              .map(com.fusioncareer.enums.JobPostStatus::getDesc)
              .findFirst()
              .orElse(code);
      case "sourceType" ->
          Arrays.stream(com.fusioncareer.enums.SourceType.values())
              .filter(v -> String.valueOf(v.getCode()).equals(code))
              .map(com.fusioncareer.enums.SourceType::getDesc)
              .findFirst()
              .orElse(code);
      case "jobCategory" ->
          Arrays.stream(com.fusioncareer.enums.JobCategory.values())
              .filter(v -> String.valueOf(v.getCode()).equals(code))
              .map(com.fusioncareer.enums.JobCategory::getDesc)
              .findFirst()
              .orElse(code);
      case "recruitType" ->
          Arrays.stream(com.fusioncareer.enums.RecruitType.values())
              .filter(v -> String.valueOf(v.getCode()).equals(code))
              .map(com.fusioncareer.enums.RecruitType::getDesc)
              .findFirst()
              .orElse(code);
      case "workMode" ->
          Arrays.stream(com.fusioncareer.enums.WorkMode.values())
              .filter(v -> String.valueOf(v.getCode()).equals(code))
              .map(com.fusioncareer.enums.WorkMode::getDesc)
              .findFirst()
              .orElse(code);
      default -> code;
    };
  }

  private Map<String, Object> values(
      List<String> metrics,
      String where,
      List<Object> args,
      LocalDate today,
      LocalDate from,
      LocalDate to) {
    var out = new LinkedHashMap<String, Object>();
    for (String metric : metrics) {
      String sql;
      var params = new ArrayList<>(args);
      String cohort = " FROM fc_job_post j WHERE " + where;
      switch (metric) {
        case "jobs_by_status" -> {
          var r = new LinkedHashMap<String, Object>();
          for (int s = 0; s < 4; s++) {
            var p = new ArrayList<>(args);
            p.add(s);
            r.put(
                List.of("OFFLINE", "PUBLISHED", "EXPIRED", "RECYCLED").get(s),
                count("SELECT COUNT(*)" + cohort + " AND j.status=?", p));
          }
          out.put(metric, r);
          continue;
        }
        case "visible_jobs", "expiring_jobs" -> {
          sql =
              "SELECT COUNT(*)"
                  + cohort
                  + " AND j.status=1 AND (j.application_deadline IS NULL OR"
                  + " j.application_deadline>=?) AND (j.work_end_date IS NULL OR"
                  + " j.work_end_date>=?)";
          params.add(today);
          params.add(today);
          if (metric.equals("expiring_jobs")) {
            sql += " AND j.application_deadline BETWEEN ? AND ?";
            params.add(today);
            params.add(today.plusDays(7));
          }
        }
        case "created_jobs" -> {
          if (from == null) throw AdminAiException.invalid("TIME_RANGE_REQUIRED");
          sql = "SELECT COUNT(*)" + cohort + " AND j.created_at>=? AND j.created_at<?";
          params.add(from.atStartOfDay());
          params.add(to.atStartOfDay());
        }
        case "publish_events", "unpublish_events" -> {
          sql =
              "SELECT COUNT(*) FROM fc_admin_audit_event e JOIN fc_job_post j ON j.id=e.resource_id"
                  + " WHERE "
                  + where
                  + " AND e.resource_type='JOB_POST' AND e.event_type IN "
                  + (metric.equals("publish_events")
                      ? "('PUBLISH','CREATE_AND_PUBLISH')"
                      : "('UNPUBLISH')");
          if (from != null) {
            sql += " AND e.created_at>=? AND e.created_at<?";
            params.add(from.atStartOfDay(AdminStore.ZONE).toInstant());
            params.add(to.atStartOfDay(AdminStore.ZONE).toInstant());
          }
        }
        case "current_favorites" -> {
          sql =
              "SELECT COUNT(*) FROM fc_job_favorite a JOIN fc_job_post j ON j.id=a.job_post_id"
                  + " WHERE "
                  + where;
        }
        case "active_applications", "applicant_users" -> {
          sql =
              "SELECT "
                  + (metric.equals("applicant_users") ? "COUNT(DISTINCT a.user_id)" : "COUNT(*)")
                  + " FROM fc_questionnaire_answer a JOIN fc_job_post j ON j.id=a.job_post_id WHERE"
                  + " "
                  + where
                  + " AND a.deleted_at IS NULL AND a.submission_status IN (1,2)";
        }
        case "applications_by_status", "review_results" -> {
          var r = new LinkedHashMap<String, Object>();
          if (metric.equals("applications_by_status")) {
            for (int s = 0; s < 4; s++) {
              var p = new ArrayList<>(args);
              p.add(s);
              r.put(
                  List.of("DRAFT", "SUBMITTED", "REVIEWED", "WITHDRAWN").get(s),
                  count(
                      "SELECT COUNT(*) FROM fc_questionnaire_answer a JOIN fc_job_post j ON"
                          + " j.id=a.job_post_id WHERE "
                          + where
                          + " AND a.deleted_at IS NULL AND a.submission_status=?",
                      p));
            }
          } else
            for (String s : List.of("passed", "failed", "unknown"))
              r.put(
                  s,
                  count(
                      "SELECT COUNT(*) FROM fc_questionnaire_answer a JOIN fc_job_post j ON"
                          + " j.id=a.job_post_id WHERE "
                          + where
                          + " AND a.deleted_at IS NULL AND a.submission_status=2 AND"
                          + " a.review_passed "
                          + (s.equals("unknown") ? "IS NULL" : s.equals("passed") ? "=1" : "=0"),
                      args));
          out.put(metric, r);
          continue;
        }
        default -> throw AdminAiException.invalid("UNKNOWN_METRIC");
      }
      out.put(metric, count(sql, params));
    }
    return out;
  }

  private long count(String sql, List<Object> args) {
    checkBudget();
    String bounded = sql.replaceFirst("SELECT", "SELECT /*+ MAX_EXECUTION_TIME(5000) */");
    long value =
        Optional.ofNullable(db.jdbc.queryForObject(bounded, Long.class, args.toArray())).orElse(0L);
    checkBudget();
    return value;
  }

  private void checkBudget() {
    Long deadline = queryDeadline.get();
    if (deadline != null && System.nanoTime() > deadline)
      throw new AdminAiException(504, "QUERY_TIMEOUT", "统计查询超出时间预算，请缩小条件");
  }

  public Map<String, Object> read(long actor, long id) {
    var row = db.required("SELECT * FROM fc_admin_analytics_query WHERE id=?", id);
    var query = db.map(row.get("query_json"));
    Map<String, Object> grant = null;
    for (Object metric : (List<?>) query.get("metrics"))
      grant = permissions.require(actor, permission(metric.toString()));
    if (AdminStore.number(row.get("operator_id")) != actor
        || AdminStore.number(grant.get("version")) != AdminStore.number(row.get("grant_version"))
        || audit.scopeEpoch() != AdminStore.number(row.get("scope_data_version")))
      throw AdminAiException.forbidden();
    if (!AdminStore.instant(row.get("expires_at")).isAfter(Instant.now()))
      throw new AdminAiException(410, "ANALYSIS_EXPIRED", "分析结果已过期");
    return db.map(row.get("result_json"));
  }
}
