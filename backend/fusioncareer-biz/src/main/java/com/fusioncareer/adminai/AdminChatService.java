package com.fusioncareer.adminai;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminChatService {
  private final AdminStore db;
  private final AdminPermissionService permissions;
  private final AdminAiProperties config;
  private final AdminContextService contexts;
  private final AdminScreeningService screening;
  private final AdminPublicationService publication;
  private final AdminAnalyticsService analytics;
  private final PlatformTransactionManager txManager;
  private final Map<String, CompletableFuture<?>> streams = new ConcurrentHashMap<>();
  private final Map<String, InputStream> upstreamBodies = new ConcurrentHashMap<>();

  public Map<String, Object> session(long actor) {
    var grant = permissions.require(actor, "admin.ai.use");
    var r = db.one("SELECT * FROM fc_admin_ai_session WHERE operator_id=?", actor);
    if (r != null
        && r.get("active_run_id") != null
        && r.get("lease_until") != null
        && !AdminStore.instant(r.get("lease_until")).isAfter(Instant.now())) {
      String expiredRun = r.get("active_run_id").toString();
      boolean recovered =
          Boolean.TRUE.equals(
              new TransactionTemplate(txManager)
                  .execute(
                      tx -> {
                        if (db.jdbc.update(
                                "UPDATE fc_admin_ai_session SET active_run_id=NULL,lease_until=NULL"
                                    + " WHERE operator_id=? AND active_run_id=? AND"
                                    + " lease_until<=CURRENT_TIMESTAMP",
                                actor,
                                expiredRun)
                            != 1) return false;
                        db.jdbc.update(
                            "UPDATE fc_admin_ai_message SET status='FAILED' WHERE operator_id=? AND"
                                + " run_id=? AND role='assistant' AND status='STREAMING'",
                            actor,
                            expiredRun);
                        return true;
                      }));
      if (recovered) abort(actor, expiredRun);
      r = db.one("SELECT * FROM fc_admin_ai_session WHERE operator_id=?", actor);
    }
    var out = new LinkedHashMap<String, Object>();
    out.put("epoch", r == null ? "1" : r.get("epoch").toString());
    out.put("activeRunId", r == null ? null : r.get("active_run_id"));
    out.put("activeRun", r == null ? null : r.get("active_run_id"));
    out.put("grantVersion", grant.get("version"));
    return out;
  }

  private boolean dependenciesAllowed(long actor, Object value) {
    try {
      var deps = db.map(value);
      for (var ref : db.maps(deps.get("refs"))) {
        long id = AdminStore.number(ref.get("id"));
        switch (ref.get("type").toString()) {
          case "screening" -> screening.read(actor, id);
          case "change" -> publication.read(actor, id);
          case "query" -> analytics.read(actor, id);
          default -> {
            return false;
          }
        }
      }
      return true;
    } catch (AdminAiException e) {
      return false;
    }
  }

  public Map<String, Object> messages(long actor, Long before, int size) {
    var grant = permissions.require(actor, "admin.ai.use");
    size = Math.min(50, Math.max(1, size));
    var session = db.one("SELECT epoch FROM fc_admin_ai_session WHERE operator_id=?", actor);
    long epoch = session == null ? 1 : AdminStore.number(session.get("epoch"));
    var rows =
        db.jdbc.queryForList(
            "SELECT * FROM fc_admin_ai_message WHERE operator_id=? AND epoch=? AND id<? ORDER BY id"
                + " DESC LIMIT ?",
            actor,
            epoch,
            before == null ? Long.MAX_VALUE : before,
            size + 1);
    boolean more = rows.size() > size;
    if (more) rows = rows.subList(0, size);
    var result = new ArrayList<Map<String, Object>>();
    for (var r : rows) {
      if (!Objects.equals(r.get("grant_version").toString(), grant.get("version"))
          || !dependenciesAllowed(actor, r.get("dependencies_json"))) continue;
      var item = new LinkedHashMap<String, Object>();
      item.put("id", r.get("id").toString());
      item.put("role", r.get("role"));
      item.put("content", r.get("content"));
      item.put("status", r.get("status"));
      item.put("runId", r.get("run_id"));
      item.put("requestId", r.get("request_id"));
      item.put("dependencies", db.map(r.get("dependencies_json")));
      result.add(item);
    }
    var out = new LinkedHashMap<String, Object>();
    out.put("items", result);
    out.put("messages", result);
    out.put("hasMore", more);
    out.put(
        "nextBeforeId",
        more && !rows.isEmpty() ? rows.get(rows.size() - 1).get("id").toString() : null);
    return out;
  }

  public SseEmitter stream(long actor, Map<String, Object> body) {
    db.fields(body, "clientRequestId", "requestId", "content", "message", "skillId");
    String
        request =
            AdminStore.requiredText(
                body.getOrDefault("clientRequestId", body.get("requestId")), 64),
        input = AdminStore.requiredText(body.getOrDefault("content", body.get("message")), 8000);
    contexts.requireService(config.getServiceToken());
    if (config.getContextSecret().length() < 32)
      throw new AdminAiException(503, "ADMIN_CONTEXT_UNCONFIGURED", "管理上下文签名未配置");
    var tx = new TransactionTemplate(txManager);
    var run =
        tx.execute(
            status -> {
              var grant = permissions.require(actor, "admin.ai.use");
              db.jdbc.update(
                  "INSERT IGNORE INTO fc_admin_ai_session(operator_id,grant_version) VALUES(?,?)",
                  actor,
                  AdminStore.number(grant.get("version")));
              var s =
                  db.required(
                      "SELECT * FROM fc_admin_ai_session WHERE operator_id=? FOR UPDATE", actor);
              long epoch = AdminStore.number(s.get("epoch"));
              if (AdminStore.number(s.get("grant_version"))
                  != AdminStore.number(grant.get("version"))) {
                epoch++;
                db.jdbc.update(
                    "UPDATE fc_admin_ai_session SET"
                        + " epoch=?,grant_version=?,active_run_id=NULL,lease_until=NULL WHERE"
                        + " operator_id=?",
                    epoch,
                    AdminStore.number(grant.get("version")),
                    actor);
                s.put("active_run_id", null);
              }
              var prior =
                  db.one(
                      "SELECT * FROM fc_admin_ai_message WHERE operator_id=? AND epoch=? AND"
                          + " request_id=? AND role='user'",
                      actor,
                      epoch,
                      request);
              if (prior != null) {
                if (!input.equals(prior.get("content")))
                  throw AdminAiException.conflict("IDEMPOTENCY_CONFLICT");
                var answer =
                    db.required(
                        "SELECT * FROM fc_admin_ai_message WHERE operator_id=? AND epoch=? AND"
                            + " request_id=? AND role='assistant'",
                        actor,
                        epoch,
                        request);
                if ("STREAMING".equals(answer.get("status")))
                  throw AdminAiException.conflict("RUN_ACTIVE");
                return Map.<String, Object>of(
                    "replay",
                    true,
                    "answer",
                    answer,
                    "runId",
                    answer.get("run_id"),
                    "epoch",
                    epoch);
              }
              if (s.get("active_run_id") != null
                  && s.get("lease_until") != null
                  && AdminStore.instant(s.get("lease_until")).isAfter(Instant.now()))
                throw AdminAiException.conflict("RUN_ACTIVE");
              if (s.get("active_run_id") != null)
                db.jdbc.update(
                    "UPDATE fc_admin_ai_message SET status='FAILED' WHERE operator_id=? AND"
                        + " run_id=? AND status='STREAMING'",
                    actor,
                    s.get("active_run_id"));
              String runId = UUID.randomUUID().toString();
              long answer = db.id();
              db.jdbc.update(
                  "UPDATE fc_admin_ai_session SET active_run_id=?,lease_until=? WHERE"
                      + " operator_id=?",
                  runId,
                  Timestamp.from(Instant.now().plusSeconds(config.getRunLeaseSeconds())),
                  actor);
              for (String role : List.of("user", "assistant"))
                db.jdbc.update(
                    "INSERT INTO"
                        + " fc_admin_ai_message(id,operator_id,epoch,run_id,request_id,role,status,content,dependencies_json,grant_version)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?)",
                    role.equals("assistant") ? answer : db.id(),
                    actor,
                    epoch,
                    runId,
                    request,
                    role,
                    role.equals("assistant") ? "STREAMING" : "COMPLETED",
                    role.equals("user") ? input : "",
                    "{}",
                    AdminStore.number(grant.get("version")));
              return Map.<String, Object>of(
                  "replay",
                  false,
                  "runId",
                  runId,
                  "epoch",
                  epoch,
                  "answerId",
                  Long.toString(answer));
            });
    var emitter = new SseEmitter(200000L);
    String runId = run.get("runId").toString();
    long epoch = AdminStore.number(run.get("epoch"));
    if (Boolean.TRUE.equals(run.get("replay"))) {
      var a = (Map<?, ?>) run.get("answer");
      if (!dependenciesAllowed(actor, a.get("dependencies_json")))
        throw AdminAiException.forbidden();
      send(emitter, "start", Map.of("runId", runId));
      send(
          emitter,
          "done",
          Map.of("runId", runId, "content", a.get("content"), "status", a.get("status")));
      emitter.complete();
      return emitter;
    }
    String token = contexts.issue(actor, runId, epoch, request);
    var payload = new LinkedHashMap<String, Object>();
    payload.put("requestId", request);
    payload.put("runId", runId);
    payload.put("assistantMessageId", run.get("answerId"));
    // IDs/versions use string serialization globally; the strict Python wire epoch is an integer.
    payload.put("epoch", Math.toIntExact(epoch));
    payload.put("input", input);
    payload.put(
        "toolScopes", AdminToolService.available(permissions.require(actor, "admin.ai.use")));
    if (body.get("skillId") != null) {
      if (!Set.of("screening", "publication_proposal", "analytics").contains(body.get("skillId")))
        throw AdminAiException.invalid("INVALID_SKILL");
      payload.put("skillId", body.get("skillId"));
    }
    var history =
        db.maps(messages(actor, null, 12).get("messages")).stream()
            .filter(m -> !runId.equals(m.get("runId")) && "COMPLETED".equals(m.get("status")))
            .map(
                m -> {
                  String content = AdminStore.text(m.get("content"));
                  return Map.of(
                      "role",
                      m.get("role"),
                      "content",
                      content.substring(0, Math.min(8000, content.length())));
                })
            .toList();
    var ordered = new ArrayList<>(history);
    Collections.reverse(ordered);
    int historyChars =
        ordered.stream().mapToInt(m -> AdminStore.text(m.get("content")).length()).sum();
    while (!ordered.isEmpty() && historyChars + input.length() > 24000) {
      historyChars -= AdminStore.text(ordered.remove(0).get("content")).length();
    }
    payload.put("history", ordered);
    var future = CompletableFuture.runAsync(() -> upstream(actor, runId, token, payload, emitter));
    streams.put(runId, future);
    future.whenComplete((a, e) -> streams.remove(runId, future));
    emitter.onTimeout(() -> abort(actor, runId));
    emitter.onError(error -> abort(actor, runId));
    emitter.onCompletion(
        () -> {
          if (active(actor, runId)) abort(actor, runId);
        });
    return emitter;
  }

  private boolean active(long actor, String run) {
    var s = db.one("SELECT active_run_id FROM fc_admin_ai_session WHERE operator_id=?", actor);
    return s != null && run.equals(s.get("active_run_id"));
  }

  private void upstream(
      long actor, String run, String token, Map<String, Object> payload, SseEmitter emitter) {
    var content = new StringBuilder();
    boolean completed = false;
    try {
      var http =
          HttpClient.newBuilder()
              .version(HttpClient.Version.HTTP_1_1)
              .connectTimeout(Duration.ofSeconds(5))
              .build();
      var request =
          HttpRequest.newBuilder(
                  URI.create(
                      config.getAgentBaseUrl().replaceAll("/$", "")
                          + "/api/internal/admin-chat/stream"))
              .timeout(Duration.ofSeconds(180))
              .header("Content-Type", "application/json")
              .header("X-Admin-AI-Service-Token", config.getAgentServiceToken())
              .header("X-Admin-Agent-Context", token)
              .POST(HttpRequest.BodyPublishers.ofString(db.json(payload)))
              .build();
      var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
      upstreamBodies.put(run, response.body());
      if (response.statusCode() != 200)
        throw new IOException("upstream status " + response.statusCode());
      try (var lines =
          new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
        String event = "message", line;
        var data = new StringBuilder();
        while ((line = lines.readLine()) != null) {
          if (!active(actor, run)) break;
          if (line.isBlank()) {
            if (!data.isEmpty()) {
              var parsed = db.map(data);
              contexts.verify(token, null);
              var currentMessage =
                  db.one(
                      "SELECT dependencies_json FROM fc_admin_ai_message WHERE operator_id=? AND"
                          + " run_id=? AND role=\'assistant\'",
                      actor,
                      run);
              if (currentMessage == null
                  || !dependenciesAllowed(actor, currentMessage.get("dependencies_json")))
                throw AdminAiException.forbidden();
              if (event.equals("delta")) content.append(AdminStore.text(parsed.get("text")));
              if (event.equals("done")) {
                if (parsed.get("content") != null) {
                  content.setLength(0);
                  content.append(parsed.get("content"));
                }
                finish(actor, run, "COMPLETED", content.toString());
                completed = true;
              }
              if (event.equals("error")) {
                finish(actor, run, "FAILED", content.toString());
                completed = true;
              }
              send(emitter, event, parsed);
            }
            event = "message";
            data.setLength(0);
          } else if (line.startsWith("event:")) event = line.substring(6).trim();
          else if (line.startsWith("data:")) data.append(line.substring(5).trim());
        }
      }
      if (!completed && active(actor, run)) throw new IOException("incomplete stream");
      emitter.complete();
    } catch (Exception error) {
      log.warn("Management AI run {} ended: {}", run, error.toString());
      finish(actor, run, "FAILED", content.toString());
      send(
          emitter,
          "error",
          Map.of(
              "runId",
              run,
              "reason",
              "ADMIN_AGENT_UNAVAILABLE",
              "message",
              "管理AI连接中断，请查询已生成的提案",
              "retryable",
              true));
      emitter.complete();
    } finally {
      var body = upstreamBodies.remove(run);
      if (body != null)
        try {
          body.close();
        } catch (IOException ignored) {
        }
    }
  }

  private void finish(long actor, String run, String status, String content) {
    new TransactionTemplate(txManager)
        .executeWithoutResult(
            tx -> {
              if (db.jdbc.update(
                      "UPDATE fc_admin_ai_session SET active_run_id=NULL,lease_until=NULL WHERE"
                          + " operator_id=? AND active_run_id=?",
                      actor,
                      run)
                  == 1)
                db.jdbc.update(
                    "UPDATE fc_admin_ai_message SET status=?,content=? WHERE operator_id=? AND"
                        + " run_id=? AND role='assistant' AND status='STREAMING'",
                    status,
                    content,
                    actor,
                    run);
            });
  }

  public Map<String, Object> cancel(long actor) {
    permissions.require(actor, "admin.ai.use");
    var session =
        db.one("SELECT active_run_id FROM fc_admin_ai_session WHERE operator_id=?", actor);
    if (session != null && session.get("active_run_id") != null)
      abort(actor, session.get("active_run_id").toString());
    return session(actor);
  }

  private void abort(long actor, String expectedRun) {
    var body = upstreamBodies.remove(expectedRun);
    if (body != null)
      try {
        body.close();
      } catch (IOException ignored) {
      }
    var future = streams.remove(expectedRun);
    if (future != null) future.cancel(true);
    new TransactionTemplate(txManager)
        .executeWithoutResult(
            tx -> {
              var s =
                  db.one("SELECT * FROM fc_admin_ai_session WHERE operator_id=? FOR UPDATE", actor);
              if (s != null && expectedRun.equals(s.get("active_run_id"))) {
                db.jdbc.update(
                    "UPDATE fc_admin_ai_message SET status='CANCELLED' WHERE operator_id=? AND"
                        + " run_id=? AND role='assistant' AND status='STREAMING'",
                    actor,
                    s.get("active_run_id"));
                db.jdbc.update(
                    "UPDATE fc_admin_ai_session SET active_run_id=NULL,lease_until=NULL WHERE"
                        + " operator_id=?",
                    actor);
              }
            });
  }

  private void send(SseEmitter emitter, String event, Object value) {
    try {
      synchronized (emitter) {
        emitter.send(SseEmitter.event().name(event).data(db.json(value)));
      }
    } catch (Exception ignored) {
    }
  }
}
