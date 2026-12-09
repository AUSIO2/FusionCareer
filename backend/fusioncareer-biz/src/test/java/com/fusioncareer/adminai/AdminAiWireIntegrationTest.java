package com.fusioncareer.adminai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real Java -> isolated Python -> Java HTTP, with only the provider replaced by loopback. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "admin-ai.enabled=true",
      "admin-ai.propose-enabled=true",
      "admin-ai.apply-enabled=true",
      "admin-ai.analytics-enabled=true",
      "admin-ai.context-secret=wire-local-context-secret-32-characters",
      "admin-ai.service-token=" + AdminAiWireIntegrationTest.SERVICE_TOKEN
    })
@ActiveProfiles("test")
class AdminAiWireIntegrationTest {
  static final String SERVICE_TOKEN = "wire-local-admin-service-token-32-characters";
  private static final int PYTHON_PORT = freePort();

  @DynamicPropertySource
  static void pythonAddress(DynamicPropertyRegistry properties) {
    properties.add("admin-ai.agent-base-url", () -> "http://127.0.0.1:" + PYTHON_PORT);
  }

  @LocalServerPort int javaPort;
  @Autowired AdminStore db;
  @Autowired ObjectMapper mapper;
  @Autowired PlatformTransactionManager transactionManager;

  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
  private final AtomicReference<String> setId = new AtomicReference<>();
  private final AtomicReference<String> changeId = new AtomicReference<>();
  private final AtomicReference<Throwable> providerFailure = new AtomicReference<>();
  private final Set<String> requestedTools = ConcurrentHashMap.newKeySet();
  private long actor;
  private long job;
  private String keyword;

  @Test
  @Timeout(90)
  void realWireKeepsProposalsPendingUntilSameHumanConfirmsAndReturnsAnalyticsReferences()
      throws Exception {
    Path agent = agentDirectory();
    Path python = agent.resolve(".venv/bin/python");
    assumeTrue(
        Files.isExecutable(python),
        "Cross-language smoke skipped: fusioncareer-agent/.venv/bin/python is absent");
    HttpServer provider = null;
    ExecutorService providerThreads = null;
    Process pythonProcess = null;
    Path pythonLog = Files.createTempFile("fusioncareer-admin-ai-wire-", ".log");
    String loginToken = null;
    try {
      committedFixture();
      loginToken = StpUtil.getStpLogic().createLoginSession(actor);
      provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      providerThreads =
          Executors.newCachedThreadPool(
              task -> {
                var thread = new Thread(task, "admin-wire-provider-stub");
                thread.setDaemon(true);
                return thread;
              });
      provider.setExecutor(providerThreads);
      provider.createContext("/v1/chat/completions", this::providerResponse);
      provider.start();
      ProcessBuilder launch =
          new ProcessBuilder(
                  python.toString(),
                  "-m",
                  "uvicorn",
                  "app.admin_ai.main:app",
                  "--host",
                  "127.0.0.1",
                  "--port",
                  Integer.toString(PYTHON_PORT),
                  "--log-level",
                  "warning")
              .directory(agent.toFile())
              .redirectErrorStream(true)
              .redirectOutput(pythonLog.toFile());
      // No inherited proxy, generic backend token, provider key, runtime or crawler environment.
      var environment = launch.environment();
      environment.clear();
      environment.put("ADMIN_AI_ENABLED", "true");
      environment.put("ADMIN_AI_PROPOSE_ENABLED", "true");
      environment.put("ADMIN_AI_SERVICE_TOKEN", SERVICE_TOKEN);
      environment.put("ADMIN_AI_BACKEND_BASE_URL", "http://127.0.0.1:" + javaPort);
      environment.put(
          "ADMIN_AI_LLM_BASE_URL", "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1");
      environment.put("ADMIN_AI_LLM_API_KEY", "local-wire-stub-only");
      environment.put("ADMIN_AI_LLM_MODEL", "wire-mock-model");
      environment.put("ADMIN_AI_RUN_TIMEOUT_SECONDS", "35");
      pythonProcess = launch.start();
      awaitPython(pythonProcess, pythonLog);

      var publicationEvents =
          stream(
              loginToken, Map.of("content", "wire-publish " + keyword, "requestId", requestId()));
      assertThat(providerFailure.get()).isNull();
      assertThat(names(publicationEvents))
          .as("events=%s; isolated Python log=%s", publicationEvents, Files.readString(pythonLog))
          .contains("screening_reference", "change_set_reference", "done")
          .doesNotContain("error");
      assertThat(
              publicationEvents.stream()
                  .filter(value -> value.name().equals("tool_result"))
                  .allMatch(value -> value.data().path("succeeded").asBoolean()))
          .isTrue();
      assertThat(
              db.jdbc.queryForObject(
                  "SELECT COUNT(*) FROM fc_admin_screening_item i JOIN fc_admin_screening_set s "
                      + "ON s.id=i.set_id WHERE s.operator_id=? AND i.findings_json IS NOT NULL",
                  Integer.class,
                  actor))
          .isEqualTo(1);
      JsonNode reference = event(publicationEvents, "change_set_reference");
      assertThat(reference.path("status").asText()).isEqualTo("PENDING_REVIEW");
      assertThat(reference.path("requiresHumanConfirmation").asBoolean()).isTrue();
      changeId.set(reference.path("changeSetId").asText());
      assertThat(jobStatus()).isZero();
      assertThat(
              db.jdbc.queryForObject("SELECT version FROM fc_job_post WHERE id=?", Long.class, job))
          .isZero();

      var pending = request("GET", "/admin/change-sets/" + changeId.get(), loginToken, null);
      assertThat(pending.path("status").asText()).isEqualTo("PENDING_REVIEW");
      var approved =
          request(
              "POST",
              "/admin/change-sets/" + changeId.get() + "/approvals",
              loginToken,
              Map.of(
                  "planHash",
                  pending.path("planHash").asText(),
                  "decision",
                  "APPROVE",
                  "comment",
                  "同一管理员明确确认",
                  "idempotencyKey",
                  requestId()));
      assertThat(approved.path("status").asText()).isEqualTo("APPLIED");
      assertThat(jobStatus()).isEqualTo(1);
      assertThat(
              db.jdbc.queryForObject(
                  "SELECT reviewer_id FROM fc_admin_approval WHERE change_set_id=?",
                  Long.class,
                  Long.parseLong(changeId.get())))
          .isEqualTo(actor);

      var readEvents =
          stream(
              loginToken,
              Map.of(
                  "content",
                  "wire-read " + keyword,
                  "requestId",
                  requestId(),
                  "skillId",
                  "publication_proposal"));
      assertThat(names(readEvents))
          .contains("change_set_reference", "done")
          .doesNotContain("error");
      assertThat(event(readEvents, "change_set_reference").path("status").asText())
          .isEqualTo("APPLIED");

      var analysisEvents =
          stream(
              loginToken,
              Map.of(
                  "content",
                  "wire-analysis " + keyword,
                  "requestId",
                  requestId(),
                  "skillId",
                  "analytics"));
      assertThat(names(analysisEvents))
          .contains("analytics_reference", "done")
          .doesNotContain("error");
      String query = event(analysisEvents, "analytics_reference").path("queryId").asText();
      var analysis = request("GET", "/admin/ai/analytics/queries/" + query, loginToken, null);
      assertThat(analysis.path("totals").path("visible_jobs").asLong()).isEqualTo(1);
      assertThat(requestedTools).containsExactlyInAnyOrderElementsOf(AdminToolService.TOOLS);
      assertThat(providerFailure.get()).isNull();
      assertThat(jobStatus()).isEqualTo(1);
    } finally {
      if (pythonProcess != null) {
        pythonProcess.destroy();
        if (!pythonProcess.waitFor(5, TimeUnit.SECONDS)) {
          pythonProcess.destroyForcibly();
          pythonProcess.waitFor(5, TimeUnit.SECONDS);
        }
      }
      if (provider != null) provider.stop(0);
      if (providerThreads != null) providerThreads.shutdownNow();
      if (loginToken != null) StpUtil.getStpLogic().logout(actor);
      if (actor != 0) cleanupFixture();
      Files.deleteIfExists(pythonLog);
    }
  }

  private void committedFixture() {
    actor = db.id();
    job = db.id();
    keyword = "wire" + UUID.randomUUID().toString().replace("-", "");
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            ignored -> {
              db.jdbc.update(
                  "INSERT INTO fc_user(id,username,role,status) VALUES(?,?,1,1)",
                  actor,
                  "wire-admin-" + actor);
              db.jdbc.update(
                  "INSERT INTO fc_admin_permission_grant(user_id,grant_json,enabled,version)"
                      + " VALUES(?,?,1,1)",
                  actor,
                  db.json(
                      Map.of(
                          "permissions",
                          AdminPermissionService.PERMISSIONS,
                          "scope",
                          Map.of("global", true))));
              db.jdbc.update(
                  "INSERT INTO fc_job_post(id,source_type,company_name,position_name,job_category,"
                      + "recruit_type,status,version,record_kind,application_deadline) "
                      + "VALUES(?,1,?,'真实跨语言测试岗位',4,1,0,0,'NORMAL',?)",
                  job,
                  keyword,
                  LocalDate.now(AdminStore.ZONE).plusDays(30));
            });
  }

  private void cleanupFixture() {
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            ignored -> {
              db.jdbc.update(
                  "DELETE FROM fc_admin_approval WHERE change_set_id IN "
                      + "(SELECT id FROM fc_admin_change_set WHERE proposed_by=?)",
                  actor);
              db.jdbc.update("DELETE FROM fc_admin_audit_event WHERE actor_id=?", actor);
              db.jdbc.update("DELETE FROM fc_admin_change_item WHERE job_id=?", job);
              db.jdbc.update("DELETE FROM fc_admin_change_set WHERE proposed_by=?", actor);
              db.jdbc.update("DELETE FROM fc_admin_request_dedup WHERE actor_id=?", actor);
              db.jdbc.update(
                  "DELETE FROM fc_admin_screening_item WHERE set_id IN "
                      + "(SELECT id FROM fc_admin_screening_set WHERE operator_id=?)",
                  actor);
              db.jdbc.update("DELETE FROM fc_admin_screening_set WHERE operator_id=?", actor);
              db.jdbc.update("DELETE FROM fc_admin_analytics_query WHERE operator_id=?", actor);
              db.jdbc.update("DELETE FROM fc_admin_ai_message WHERE operator_id=?", actor);
              db.jdbc.update("DELETE FROM fc_admin_ai_session WHERE operator_id=?", actor);
              db.jdbc.update("DELETE FROM fc_admin_permission_grant WHERE user_id=?", actor);
              db.jdbc.update("DELETE FROM fc_job_post WHERE id=?", job);
              db.jdbc.update("DELETE FROM fc_user WHERE id=?", actor);
            });
  }

  private int jobStatus() {
    return db.jdbc.queryForObject("SELECT status FROM fc_job_post WHERE id=?", Integer.class, job);
  }

  private List<WireEvent> stream(String login, Object body) throws Exception {
    var response =
        http.send(
            HttpRequest.newBuilder(javaUri("/admin/ai/messages/stream"))
                .timeout(Duration.ofSeconds(45))
                .header("Content-Type", "application/json")
                .header("Fusion-Token", login)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    var events = new ArrayList<WireEvent>();
    String name = "message";
    var data = new StringBuilder();
    for (String line : (response.body() + "\n\n").split("\\r?\\n", -1)) {
      if (line.isBlank()) {
        if (!data.isEmpty()) events.add(new WireEvent(name, mapper.readTree(data.toString())));
        name = "message";
        data.setLength(0);
      } else if (line.startsWith("event:")) name = line.substring(6).trim();
      else if (line.startsWith("data:")) data.append(line.substring(5).trim());
    }
    return events;
  }

  private JsonNode request(String method, String path, String login, Object body) throws Exception {
    var builder =
        HttpRequest.newBuilder(javaUri(path))
            .timeout(Duration.ofSeconds(15))
            .header("Fusion-Token", login);
    if (body == null) builder.method(method, HttpRequest.BodyPublishers.noBody());
    else
      builder
          .header("Content-Type", "application/json")
          .method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
    var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    var envelope = mapper.readTree(response.body());
    assertThat(envelope.path("code").asInt()).as(response.body()).isEqualTo(200);
    return envelope.path("data");
  }

  private URI javaUri(String path) {
    return URI.create("http://127.0.0.1:" + javaPort + path);
  }

  private void awaitPython(Process process, Path log) throws Exception {
    long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
    while (System.nanoTime() < deadline && process.isAlive()) {
      try {
        var response =
            http.send(
                HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + PYTHON_PORT + "/api/health"))
                    .timeout(Duration.ofSeconds(1))
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200
            && "admin-ai".equals(mapper.readTree(response.body()).path("role").asText())) return;
      } catch (IOException ignored) {
        // Only the loopback health check is retried while uvicorn starts.
      }
      Thread.sleep(100);
    }
    throw new AssertionError("Isolated Python failed to start: " + Files.readString(log));
  }

  private void providerResponse(HttpExchange exchange) throws IOException {
    try {
      assertThat(exchange.getRemoteAddress().getAddress().isLoopbackAddress()).isTrue();
      JsonNode request = mapper.readTree(exchange.getRequestBody());
      if (request.path("stream").asBoolean()) {
        var last = lastMessage(request, "tool");
        if (last != null && last.path("tool_call_id").asText().equals("wire-propose"))
          changeId.set(
              mapper
                  .readTree(last.path("content").asText())
                  .path("untrustedData")
                  .path("changeSetId")
                  .asText());
        String text = "本地模拟模型：请查看服务端结果卡；提案须真人确认。";
        String chunk =
            "data: "
                + mapper.writeValueAsString(
                    Map.of(
                        "id",
                        "wire-stream",
                        "object",
                        "chat.completion.chunk",
                        "created",
                        0,
                        "model",
                        "wire-mock-model",
                        "choices",
                        List.of(Map.of("index", 0, "delta", Map.of("content", text)))))
                + "\n\ndata: "
                + mapper.writeValueAsString(
                    Map.of(
                        "id",
                        "wire-stream",
                        "object",
                        "chat.completion.chunk",
                        "created",
                        0,
                        "model",
                        "wire-mock-model",
                        "choices",
                        List.of(Map.of("index", 0, "delta", Map.of(), "finish_reason", "stop"))))
                + "\n\ndata: [DONE]\n\n";
        respond(exchange, "text/event-stream", chunk);
        return;
      }
      var user = lastMessage(request, "user");
      String input = user == null ? "" : user.path("content").asText();
      var last = lastMessageAfterUser(request, "tool");
      String priorCall = last == null ? "" : last.path("tool_call_id").asText();
      String tool;
      Object arguments;
      String callId;
      if (input.startsWith("wire-analysis")) {
        tool = last == null ? "query_admin_metrics" : null;
        arguments =
            Map.of("metrics", List.of("visible_jobs"), "filters", Map.of("keyword", keyword));
        callId = "wire-analytics";
      } else if (input.startsWith("wire-read")) {
        tool = last == null ? "read_admin_change" : null;
        arguments = Map.of("changeSetId", changeId.get());
        callId = "wire-read";
      } else if (last == null) {
        tool = "search_admin_jobs";
        arguments = Map.of("filters", Map.of("keyword", keyword, "status", "OFFLINE"));
        callId = "wire-search";
      } else if (priorCall.equals("wire-search")) {
        var data = mapper.readTree(last.path("content").asText()).path("untrustedData");
        setId.set(data.path("setId").asText());
        assertThat(setId.get()).matches("[0-9]+");
        tool = "read_screening_candidates";
        arguments = Map.of("setId", setId.get(), "itemIds", List.of(Long.toString(job)));
        callId = "wire-candidates";
      } else if (priorCall.equals("wire-candidates")) {
        tool = "record_screening_findings";
        arguments =
            Map.of(
                "setId",
                setId.get(),
                "findings",
                List.of(
                    Map.of(
                        "jobId",
                        Long.toString(job),
                        "resourceVersion",
                        "0",
                        "verdict",
                        "RECOMMEND_PUBLISH",
                        "score",
                        90.0,
                        "reason",
                        "本地固定测试建议",
                        "evidence",
                        List.of())));
        callId = "wire-findings";
      } else if (priorCall.equals("wire-findings")) {
        tool = "propose_job_publication_change";
        arguments =
            Map.of(
                "command",
                "PUBLISH",
                "screeningSetId",
                setId.get(),
                "items",
                List.of(Map.of("jobId", Long.toString(job), "expectedVersion", "0")),
                "reason",
                "用户明确选择并提交发布提案");
        callId = "wire-propose";
      } else {
        tool = null;
        arguments = Map.of();
        callId = "unused";
      }
      var message = new java.util.LinkedHashMap<String, Object>();
      message.put("role", "assistant");
      message.put("content", "");
      if (tool != null) {
        requestedTools.add(tool);
        message.put(
            "tool_calls",
            List.of(
                Map.of(
                    "id",
                    callId,
                    "type",
                    "function",
                    "function",
                    Map.of("name", tool, "arguments", mapper.writeValueAsString(arguments)))));
      }
      respond(
          exchange,
          "application/json",
          mapper.writeValueAsString(
              Map.of(
                  "id",
                  "wire-plan",
                  "object",
                  "chat.completion",
                  "created",
                  0,
                  "model",
                  "wire-mock-model",
                  "choices",
                  List.of(
                      Map.of(
                          "index",
                          0,
                          "message",
                          message,
                          "finish_reason",
                          tool == null ? "stop" : "tool_calls")))));
    } catch (Throwable failure) {
      providerFailure.compareAndSet(null, failure);
      byte[] body =
          "{\"error\":{\"message\":\"local provider stub failed\",\"type\":\"test_error\"}}"
              .getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(500, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    }
  }

  private void respond(HttpExchange exchange, String contentType, String value) throws IOException {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", contentType + ";charset=utf-8");
    exchange.sendResponseHeaders(200, bytes.length);
    try (var output = exchange.getResponseBody()) {
      output.write(bytes);
    }
    exchange.close();
  }

  private JsonNode lastMessage(JsonNode request, String role) {
    var messages = request.path("messages");
    for (int i = messages.size() - 1; i >= 0; i--)
      if (role.equals(messages.get(i).path("role").asText())) return messages.get(i);
    return null;
  }

  private JsonNode lastMessageAfterUser(JsonNode request, String role) {
    var messages = request.path("messages");
    for (int i = messages.size() - 1; i >= 0; i--) {
      String kind = messages.get(i).path("role").asText();
      if (kind.equals("user")) return null;
      if (kind.equals(role)) return messages.get(i);
    }
    return null;
  }

  private JsonNode event(List<WireEvent> events, String name) {
    return events.stream()
        .filter(value -> value.name().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError("Missing SSE event " + name + ": " + events))
        .data();
  }

  private List<String> names(List<WireEvent> events) {
    return events.stream().map(WireEvent::name).toList();
  }

  private String requestId() {
    return UUID.randomUUID().toString();
  }

  private static int freePort() {
    try (var socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException error) {
      throw new IllegalStateException(error);
    }
  }

  private static Path agentDirectory() {
    Path base = Path.of("").toAbsolutePath();
    for (Path candidate :
        List.of(base.resolve("fusioncareer-agent"), base.resolve("../fusioncareer-agent")))
      if (Files.isDirectory(candidate.resolve("app/admin_ai"))) return candidate.normalize();
    return base.resolve("../fusioncareer-agent").normalize();
  }

  private record WireEvent(String name, JsonNode data) {}
}
