package com.fusioncareer.adminai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AdminContextService {
  private final AdminStore db;
  private final AdminAiProperties config;
  private final AdminPermissionService permissions;

  public record Context(long actor, String run, long epoch, String request) {}

  private byte[] sign(String payload) {
    if (config.getContextSecret() == null
        || config.getContextSecret().getBytes(StandardCharsets.UTF_8).length < 32)
      throw new AdminAiException(503, "ADMIN_CONTEXT_UNCONFIGURED", "管理上下文签名密钥未配置");
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(
          new SecretKeySpec(
              config.getContextSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public String issue(long actor, String run, long epoch, String request) {
    var grant = permissions.require(actor, "admin.ai.use");
    var claims =
        Map.of(
            "aud",
            "admin-ai-tools",
            "operatorId",
            Long.toString(actor),
            "runId",
            run,
            "epoch",
            Long.toString(epoch),
            "requestId",
            request,
            "grantVersion",
            grant.get("version"),
            "toolScopes",
            AdminToolService.available(grant),
            "iat",
            Instant.now().getEpochSecond(),
            "exp",
            Instant.now().plusSeconds(300).getEpochSecond());
    String payload =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(db.json(claims).getBytes(StandardCharsets.UTF_8));
    return payload + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sign(payload));
  }

  public Context verify(String token, String tool) {
    try {
      if (token == null || token.length() > 8192) throw AdminAiException.forbidden();
      String[] parts = token.split("\\.", 2);
      if (parts.length != 2
          || !MessageDigest.isEqual(sign(parts[0]), Base64.getUrlDecoder().decode(parts[1])))
        throw AdminAiException.forbidden();
      var c = db.map(new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8));
      if (!"admin-ai-tools".equals(c.get("aud"))
          || AdminStore.number(c.get("exp")) < Instant.now().getEpochSecond()
          || AdminStore.number(c.get("iat")) > Instant.now().plusSeconds(30).getEpochSecond()
          || tool != null && !((List<?>) c.get("toolScopes")).contains(tool))
        throw AdminAiException.forbidden();
      long actor = AdminStore.number(c.get("operatorId")),
          epoch = AdminStore.number(c.get("epoch"));
      var grant = permissions.require(actor, "admin.ai.use");
      var session = db.required("SELECT * FROM fc_admin_ai_session WHERE operator_id=?", actor);
      String run = c.get("runId").toString();
      if (!Objects.equals(grant.get("version"), c.get("grantVersion"))
          || AdminStore.number(session.get("epoch")) != epoch
          || !run.equals(session.get("active_run_id"))
          || session.get("lease_until") == null
          || !AdminStore.instant(session.get("lease_until")).isAfter(Instant.now()))
        throw AdminAiException.forbidden();
      return new Context(actor, run, epoch, c.get("requestId").toString());
    } catch (AdminAiException e) {
      throw e;
    } catch (Exception e) {
      throw AdminAiException.forbidden();
    }
  }

  public void requireService(String token) {
    String expected = config.getServiceToken();
    if (expected == null || expected.length() < 32)
      throw new AdminAiException(503, "ADMIN_SERVICE_UNCONFIGURED", "管理服务凭证未配置");
    if (token == null
        || !MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8)))
      throw AdminAiException.forbidden();
  }
}
