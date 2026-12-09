package com.fusioncareer.adminai;

import cn.dev33.satoken.annotation.SaCheckRole;
import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.R;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@SaCheckRole("ADMIN")
@RequiredArgsConstructor
public class AdminAiController {
  private final AdminAiProperties config;
  private final AdminPermissionService permissions;
  private final AdminScreeningService screening;
  private final AdminPublicationService publication;
  private final AdminAnalyticsService analytics;
  private final AdminChatService chat;

  private long actor() {
    return StpUtil.getLoginIdAsLong();
  }

  @GetMapping("/admin/ai/capabilities")
  public R<?> capabilities() {
    var grant = permissions.require(actor(), null);
    var result = new LinkedHashMap<String, Object>();
    result.put("enabled", config.isEnabled());
    result.put(
        "configured",
        config.getServiceToken().length() >= 32 && config.getContextSecret().length() >= 32);
    result.put("proposeEnabled", config.isProposeEnabled());
    result.put("applyEnabled", config.isApplyEnabled());
    result.put("analyticsEnabled", config.isAnalyticsEnabled());
    result.put("permissions", grant.get("permissions"));
    result.put("scope", grant.get("scope"));
    result.put("grantVersion", grant.get("version"));
    result.put(
        "limits",
        Map.of(
            "maxBatchItems",
            Math.min(100, config.getMaxBatchItems()),
            "maxScreeningItems",
            Math.min(500, config.getMaxScreeningItems())));
    result.put("approvalMode", "SINGLE_ADMIN");
    result.put(
        "skills",
        List.of(
            Map.of(
                "skillId",
                "screening",
                "skillVersion",
                "1.0.0",
                "allowedTools",
                List.of(
                    "search_admin_jobs", "read_screening_candidates", "record_screening_findings")),
            Map.of(
                "skillId",
                "publication_proposal",
                "skillVersion",
                "1.0.0",
                "allowedTools",
                List.of("propose_job_publication_change", "read_admin_change")),
            Map.of(
                "skillId",
                "analytics",
                "skillVersion",
                "1.0.0",
                "allowedTools",
                List.of("query_admin_metrics"))));
    return R.success(result);
  }

  @GetMapping("/admin/ai/session")
  public R<?> session() {
    return R.success(chat.session(actor()));
  }

  @GetMapping("/admin/ai/messages")
  public R<?> messages(
      @RequestParam(required = false) Long beforeId, @RequestParam(defaultValue = "20") int size) {
    return R.success(chat.messages(actor(), beforeId, size));
  }

  @PostMapping(value = "/admin/ai/messages/stream", produces = "text/event-stream;charset=UTF-8")
  public SseEmitter stream(@RequestBody Map<String, Object> body) {
    return chat.stream(actor(), body);
  }

  @PostMapping("/admin/ai/run/cancel")
  public R<?> cancelRun() {
    return R.success(chat.cancel(actor()));
  }

  @PostMapping("/admin/ai/screening-sets")
  public R<?> screening(@RequestBody Map<String, Object> body) {
    return R.success(screening.create(actor(), body));
  }

  @GetMapping("/admin/ai/screening-sets/{id}")
  public R<?> screening(@PathVariable long id) {
    return R.success(screening.read(actor(), id));
  }

  @GetMapping("/admin/ai/screening-sets/{id}/items")
  public R<?> screeningItems(
      @PathVariable long id,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "20") int size) {
    return R.success(screening.items(actor(), id, page, size));
  }

  @PostMapping("/admin/change-sets")
  public R<?> propose(@RequestBody Map<String, Object> body) {
    return R.success(publication.propose(actor(), body));
  }

  @GetMapping("/admin/change-sets")
  public R<?> changes(
      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
    return R.success(publication.list(actor(), page, size));
  }

  @GetMapping("/admin/change-sets/{id}")
  public R<?> change(@PathVariable long id) {
    return R.success(publication.read(actor(), id));
  }

  @GetMapping("/admin/change-sets/{id}/items")
  public R<?> changeItems(@PathVariable long id) {
    var result = publication.read(actor(), id);
    return R.success(Map.of("items", result.get("items"), "total", result.get("itemCount")));
  }

  @PostMapping("/admin/change-sets/{id}/approvals")
  public R<?> approve(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return R.success(publication.approve(actor(), id, body));
  }

  @PostMapping("/admin/change-sets/{id}/cancel")
  public R<?> cancel(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return R.success(publication.cancel(actor(), id, body));
  }

  @GetMapping("/admin/change-sets/{id}/revert-preview")
  public R<?> revertPreview(@PathVariable long id) {
    return R.success(publication.revertPreview(actor(), id));
  }

  @PostMapping("/admin/change-sets/{id}/revert-proposals")
  public R<?> revert(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return R.success(publication.revert(actor(), id, body));
  }

  @GetMapping("/admin/change-sets/{id}/events")
  public R<?> events(@PathVariable long id) {
    return R.success(publication.events(actor(), id));
  }

  @GetMapping("/admin/ai/analytics/catalog")
  public R<?> catalog() {
    return R.success(analytics.catalog(actor()));
  }

  @PostMapping("/admin/ai/analytics/queries")
  public R<?> analytics(@RequestBody Map<String, Object> body) {
    return R.success(analytics.query(actor(), body));
  }

  @GetMapping("/admin/ai/analytics/queries/{id}")
  public R<?> analytics(@PathVariable long id) {
    return R.success(analytics.read(actor(), id));
  }

  @SaCheckRole("SUPERADMIN")
  @GetMapping("/admin/access/users/{id}/grant")
  public R<?> grant(@PathVariable long id) {
    return R.success(permissions.readGrant(actor(), id));
  }

  @SaCheckRole("SUPERADMIN")
  @PutMapping("/admin/access/users/{id}/grant")
  public R<?> grant(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return R.success(permissions.updateGrant(actor(), id, body));
  }
}
