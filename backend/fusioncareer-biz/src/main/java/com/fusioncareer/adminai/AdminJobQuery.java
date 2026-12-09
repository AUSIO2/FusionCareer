package com.fusioncareer.adminai;

import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AdminJobQuery {
  private final AdminStore db;
  private final AdminPermissionService permissions;

  public record Query(String where, List<Object> args) {}

  public Query build(long actor, String permission, Map<String, Object> filters) {
    return build(actor, permission, filters, LocalDate.now(AdminStore.ZONE));
  }

  public Query build(
      long actor, String permission, Map<String, Object> filters, LocalDate businessDate) {
    var grant = permissions.require(actor, permission);
    db.fields(
        filters,
        "status",
        "sourceType",
        "jobCategory",
        "jobSubCategory",
        "recruitType",
        "workMode",
        "keyword",
        "provinceCode",
        "cityCode",
        "validOnly",
        "createdFrom",
        "createdTo");
    StringBuilder sql = new StringBuilder(" j.record_kind='NORMAL'");
    List<Object> args = new ArrayList<>();
    var scope = (Map<?, ?>) grant.getOrDefault("scope", Map.of());
    if (!Boolean.TRUE.equals(scope.get("global")) && !"GLOBAL".equals(scope.get("type"))) {
      for (String[] field :
          new String[][] {{"sourceTypes", "source_type"}, {"jobCategories", "job_category"}}) {
        var values = (List<?>) scope.getOrDefault(field[0], null);
        if (values == null || values.isEmpty()) {
          sql.append(" AND 1=0");
          continue;
        }
        sql.append(" AND j.")
            .append(field[1])
            .append(" IN (")
            .append(String.join(",", Collections.nCopies(values.size(), "?")))
            .append(")");
        values.forEach(v -> args.add(enumCode(field[1], v)));
      }
    }
    for (String[] f :
        new String[][] {
          {"status", "status"},
          {"sourceType", "source_type"},
          {"jobCategory", "job_category"},
          {"jobSubCategory", "job_sub_category"},
          {"recruitType", "recruit_type"},
          {"workMode", "work_mode"},
          {"provinceCode", "province_code"}
        })
      if (filters.get(f[0]) != null) {
        sql.append(" AND j.").append(f[1]).append("=?");
        args.add(enumCode(f[1], filters.get(f[0])));
      }
    if (filters.get("cityCode") != null) {
      String code = filters.get("cityCode").toString();
      if (!code.matches("[0-9]{6}")) throw AdminAiException.invalid("INVALID_CITY_CODE");
      sql.append(" AND JSON_CONTAINS(j.city_codes,JSON_QUOTE(?))");
      args.add(code);
    }
    if (filters.get("keyword") != null) {
      String k = AdminStore.requiredText(filters.get("keyword"), 200);
      sql.append(
          " AND (LOCATE(?,j.company_name)>0 OR LOCATE(?,j.position_name)>0 OR"
              + " LOCATE(?,j.job_desc)>0)");
      args.addAll(List.of(k, k, k));
    }
    if (Boolean.TRUE.equals(filters.get("validOnly"))) {
      LocalDate today = businessDate;
      sql.append(
          " AND (j.application_deadline IS NULL OR j.application_deadline>=?) AND (j.work_end_date"
              + " IS NULL OR j.work_end_date>=?)");
      args.add(today);
      args.add(today);
    }
    if (filters.get("createdFrom") != null) {
      sql.append(" AND j.created_at>=?");
      args.add(LocalDate.parse(filters.get("createdFrom").toString()).atStartOfDay());
    }
    if (filters.get("createdTo") != null) {
      sql.append(" AND j.created_at<?");
      args.add(LocalDate.parse(filters.get("createdTo").toString()).atStartOfDay());
    }
    return new Query(sql.toString(), args);
  }

  public static Object enumCode(String field, Object v) {
    String s = v.toString();
    if (field.equals("recruit_type")) {
      try {
        return com.fusioncareer.enums.RecruitType.valueOf(s).getCode();
      } catch (IllegalArgumentException ignored) {
        try {
          int code = Integer.parseInt(s);
          if (code >= 1 && code <= 7) return code;
        } catch (NumberFormatException invalid) {
        }
        throw AdminAiException.invalid("INVALID_RECRUIT_TYPE");
      }
    }
    if (field.equals("work_mode")) {
      try {
        return com.fusioncareer.enums.WorkMode.valueOf(s).getCode();
      } catch (IllegalArgumentException ignored) {
        try {
          int code = Integer.parseInt(s);
          if (code >= 1 && code <= 3) return code;
        } catch (NumberFormatException invalid) {
        }
        throw AdminAiException.invalid("INVALID_WORK_MODE");
      }
    }
    if (field.equals("job_sub_category")) {
      for (var value : com.fusioncareer.enums.JobSubCategory.values())
        if (value.name().equals(s) || String.valueOf(value.getCode()).equals(s))
          return value.getCode();
      throw AdminAiException.invalid("INVALID_JOB_SUB_CATEGORY");
    }
    if (field.equals("status"))
      return switch (s) {
        case "OFFLINE" -> 0;
        case "PUBLISHED" -> 1;
        case "EXPIRED" -> 2;
        case "RECYCLED" -> 3;
        default -> Integer.parseInt(s);
      };
    if (field.equals("source_type"))
      return switch (s) {
        case "PLATFORM" -> 1;
        case "CRAWL" -> 2;
        default -> Integer.parseInt(s);
      };
    if (field.equals("job_category")) {
      try {
        return com.fusioncareer.enums.JobCategory.valueOf(s).getCode();
      } catch (IllegalArgumentException e) {
        return Integer.parseInt(s);
      }
    }
    return v;
  }

  public List<String> publishErrors(Map<String, Object> job) {
    var r = new ArrayList<String>();
    for (String f :
        List.of("company_name", "position_name", "job_category", "recruit_type", "source_type"))
      if (job.get(f) == null || job.get(f).toString().isBlank())
        r.add("REQUIRED_" + f.toUpperCase());
    LocalDate today = LocalDate.now(AdminStore.ZONE);
    for (String f : List.of("application_deadline", "work_end_date"))
      if (job.get(f) != null
          && LocalDate.parse(job.get(f).toString().substring(0, 10)).isBefore(today))
        r.add("EXPIRED_" + f.toUpperCase());
    if (!"NORMAL".equals(job.get("record_kind"))) r.add("NOT_NORMAL_RECORD");
    if (job.get("recycle_reason") != null || job.get("recycled_at") != null)
      r.add("RECYCLE_METADATA_PRESENT");
    return r;
  }

  public String questionnaireDigest(long job) {
    var rows =
        db.jdbc.queryForList(
            "SELECT id,sort_order,title,question_type,options,required,placeholder FROM"
                + " fc_job_post_question WHERE job_post_id=? ORDER BY id",
            job);
    return db.hash(rows);
  }
}
