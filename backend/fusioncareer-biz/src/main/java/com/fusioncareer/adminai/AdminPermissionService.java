package com.fusioncareer.adminai;

import com.fusioncareer.entity.JobPostEntity;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminPermissionService {
  private final AdminStore db;
  private final AdminAiProperties properties;
  public static final Set<String> PERMISSIONS =
      Set.of(
          "admin.ai.use",
          "admin.job.content.write",
          "admin.job.read",
          "admin.analysis.job.read",
          "admin.analysis.application.read",
          "admin.analysis.favorite.read",
          "admin.job.publish.propose",
          "admin.job.unpublish.propose",
          "admin.job.publish.approve",
          "admin.job.unpublish.approve",
          "admin.change.read",
          "admin.job.import.publish");

  public void enabled() {
    if (!properties.isEnabled()) throw new AdminAiException(503, "ADMIN_AI_DISABLED", "管理AI尚未启用");
  }

  public Map<String, Object> requireCurrent(long actor, String permission) {
    lock(actor);
    return requireImpl(actor, permission, true);
  }

  public Map<String, Object> require(long actor, String permission) {
    return requireImpl(actor, permission, false);
  }

  private Map<String, Object> requireImpl(long actor, String permission, boolean current) {
    enabled();
    var u =
        db.one(
            "SELECT id,role,status FROM fc_user WHERE id=?" + (current ? " FOR UPDATE" : ""),
            actor);
    if (u == null
        || AdminStore.number(u.get("status")) != 1
        || AdminStore.number(u.get("role")) < 1) throw AdminAiException.forbidden();
    var g =
        db.one(
            "SELECT * FROM fc_admin_permission_grant WHERE user_id=?"
                + (current ? " FOR UPDATE" : ""),
            actor);
    if (g == null
        || AdminStore.number(g.get("enabled")) != 1
        || (g.get("valid_until") != null
            && !AdminStore.instant(g.get("valid_until")).isAfter(Instant.now())))
      throw AdminAiException.forbidden();
    var data = db.map(g.get("grant_json"));
    var permissions = (List<?>) data.getOrDefault("permissions", List.of());
    if (permission != null && !permissions.contains(permission)) throw AdminAiException.forbidden();
    data.put("version", g.get("version").toString());
    data.put("userId", Long.toString(actor));
    return data;
  }

  public boolean covers(Map<String, Object> grant, Map<String, Object> job) {
    var scope = (Map<?, ?>) grant.getOrDefault("scope", Map.of());
    if (Boolean.TRUE.equals(scope.get("global")) || "GLOBAL".equals(scope.get("type"))) return true;
    var sources = (List<?>) scope.get("sourceTypes");
    var categories = (List<?>) scope.get("jobCategories");
    return sources != null
        && categories != null
        && sources.stream().anyMatch(x -> Objects.equals(code(x), code(job.get("source_type"))))
        && categories.stream()
            .anyMatch(x -> Objects.equals(code(x), code(job.get("job_category"))));
  }

  private String code(Object x) {
    String s = AdminStore.text(x);
    return switch (s) {
      case "PLATFORM" -> "1";
      case "CRAWL" -> "2";
      case "ACADEMIC" -> "1";
      default -> {
        try {
          yield Integer.toString(com.fusioncareer.enums.JobCategory.valueOf(s).getCode());
        } catch (IllegalArgumentException e) {
          yield s;
        }
      }
    };
  }

  public void requireJob(long actor, String permission, Map<String, Object> job) {
    var g = require(actor, permission);
    if (!covers(g, job)) throw AdminAiException.forbidden();
  }

  public void requireJob(long actor, String permission, JobPostEntity job) {
    if (job == null) throw AdminAiException.forbidden();
    requireJob(
        actor,
        permission,
        Map.of(
            "source_type",
            job.getSourceType() == null ? -1 : job.getSourceType().getCode(),
            "job_category",
            job.getJobCategory() == null ? -1 : job.getJobCategory().getCode()));
  }

  public Map<String, Object> scope(long actor) {
    return (Map<String, Object>) require(actor, "admin.job.read").getOrDefault("scope", Map.of());
  }

  public void lock(long... actors) {
    Arrays.stream(actors)
        .distinct()
        .sorted()
        .forEach(
            a -> {
              db.required("SELECT id FROM fc_user WHERE id=? FOR UPDATE", a);
              db.one("SELECT user_id FROM fc_admin_permission_grant WHERE user_id=? FOR UPDATE", a);
            });
  }

  public Map<String, Object> readGrant(long actor, long target) {
    superadmin(actor);
    var g = db.one("SELECT * FROM fc_admin_permission_grant WHERE user_id=?", target);
    if (g == null)
      return Map.of(
          "userId",
          Long.toString(target),
          "version",
          "0",
          "permissions",
          List.of(),
          "scope",
          Map.of(),
          "enabled",
          false);
    var out = db.map(g.get("grant_json"));
    out.put("version", g.get("version").toString());
    out.put("enabled", AdminStore.number(g.get("enabled")) == 1);
    out.put(
        "validUntil",
        g.get("valid_until") == null ? null : AdminStore.instant(g.get("valid_until")).toString());
    out.put("userId", Long.toString(target));
    return out;
  }

  private void superadmin(long actor) {
    var u = db.required("SELECT role,status FROM fc_user WHERE id=?", actor);
    if (AdminStore.number(u.get("role")) != 2 || AdminStore.number(u.get("status")) != 1)
      throw AdminAiException.forbidden();
  }

  private void superadminCurrent(long actor) {
    var user = db.required("SELECT role,status FROM fc_user WHERE id=? FOR UPDATE", actor);
    if (AdminStore.number(user.get("role")) != 2 || AdminStore.number(user.get("status")) != 1)
      throw AdminAiException.forbidden();
  }

  @Transactional
  public Map<String, Object> updateGrant(long actor, long target, Map<String, Object> body) {
    superadmin(actor);
    db.fields(
        body, "expectedGrantVersion", "permissions", "scope", "enabled", "validUntil", "reason");
    AdminStore.requiredText(body.get("reason"), 1000);
    lock(actor, target);
    var targetAccount = db.required("SELECT role FROM fc_user WHERE id=? FOR UPDATE", target);
    if (!Set.of(1L, 2L).contains(AdminStore.number(targetAccount.get("role"))))
      throw AdminAiException.invalid("TARGET_IS_NOT_ADMIN");
    long expected = AdminStore.number(body.get("expectedGrantVersion"));
    var old = db.one("SELECT * FROM fc_admin_permission_grant WHERE user_id=? FOR UPDATE", target);
    if ((old == null ? 0 : AdminStore.number(old.get("version"))) != expected)
      throw AdminAiException.conflict("GRANT_VERSION_CONFLICT");
    var ps = (List<?>) body.getOrDefault("permissions", List.of());
    if (!PERMISSIONS.containsAll(ps)) throw AdminAiException.invalid("UNKNOWN_PERMISSION");
    var scope = (Map<?, ?>) body.getOrDefault("scope", Map.of());
    if (!Boolean.TRUE.equals(scope.get("global"))
        && !"GLOBAL".equals(scope.get("type"))
        && (!(scope.get("sourceTypes") instanceof List<?>)
            || !(scope.get("jobCategories") instanceof List<?>)))
      throw AdminAiException.invalid("INVALID_SCOPE");
    if (scope.keySet().stream()
        .anyMatch(k -> !Set.of("global", "type", "sourceTypes", "jobCategories").contains(k)))
      throw AdminAiException.invalid("INVALID_SCOPE");
    if (scope.get("sourceTypes") instanceof List<?> sources
        && sources.stream().anyMatch(x -> !Set.of("1", "2").contains(code(x))))
      throw AdminAiException.invalid("INVALID_SCOPE");
    if (scope.get("jobCategories") instanceof List<?> cats
        && cats.stream().anyMatch(x -> !Set.of("1", "2", "3", "4", "9").contains(code(x))))
      throw AdminAiException.invalid("INVALID_SCOPE");
    superadminCurrent(actor);
    String value = db.json(Map.of("permissions", ps, "scope", scope));
    Object until =
        body.get("validUntil") == null
            ? null
            : java.sql.Timestamp.from(Instant.parse(body.get("validUntil").toString()));
    if (old == null)
      db.jdbc.update(
          "INSERT INTO"
              + " fc_admin_permission_grant(user_id,grant_json,version,enabled,valid_until,updated_by)"
              + " VALUES(?,?,1,?,?,?)",
          target,
          value,
          Boolean.FALSE.equals(body.get("enabled")) ? 0 : 1,
          until,
          actor);
    else
      db.jdbc.update(
          "UPDATE fc_admin_permission_grant SET"
              + " grant_json=?,version=version+1,enabled=?,valid_until=?,updated_by=? WHERE"
              + " user_id=? AND version=?",
          value,
          Boolean.FALSE.equals(body.get("enabled")) ? 0 : 1,
          until,
          actor,
          target,
          expected);
    long nextVersion = expected + 1;
    db.jdbc.update(
        "INSERT INTO"
            + " fc_admin_audit_event(id,actor_id,origin,resource_type,resource_id,from_version,to_version,event_type,snapshot_json)"
            + " VALUES(?,?,'ACCESS','ADMIN_GRANT',?,?,?,'GRANT_CHANGED',?)",
        db.id(),
        actor,
        target,
        expected,
        nextVersion,
        db.encrypt(
            "grant:" + target + ":" + nextVersion,
            Map.of(
                "before", old == null ? Map.of() : db.map(old.get("grant_json")), "after", body)));
    db.jdbc.update(
        "UPDATE fc_admin_ai_session SET epoch=epoch+1,active_run_id=NULL,lease_until=NULL WHERE"
            + " operator_id=?",
        target);
    return readGrant(actor, target);
  }

  @Transactional
  public void invalidate(long userId) {
    if (!properties.isEnabled()) return;
    lock(userId);
    var previous =
        db.one("SELECT version FROM fc_admin_permission_grant WHERE user_id=? FOR UPDATE", userId);
    if (previous != null) {
      long from = AdminStore.number(previous.get("version"));
      db.jdbc.update(
          "INSERT INTO"
              + " fc_admin_audit_event(id,actor_id,origin,resource_type,resource_id,from_version,to_version,event_type,snapshot_json)"
              + " VALUES(?,NULL,'ACCOUNT_CHANGE','ADMIN_GRANT',?,?,?,'GRANT_INVALIDATED',?)",
          db.id(),
          userId,
          from,
          from + 1,
          db.encrypt(
              "grant:" + userId + ":" + (from + 1),
              Map.of("fromVersion", from, "toVersion", from + 1)));
    }
    db.jdbc.update(
        "UPDATE fc_admin_permission_grant SET version=version+1 WHERE user_id=?", userId);
    db.jdbc.update(
        "UPDATE fc_admin_ai_session SET epoch=epoch+1,active_run_id=NULL,lease_until=NULL WHERE"
            + " operator_id=?",
        userId);
  }
}
