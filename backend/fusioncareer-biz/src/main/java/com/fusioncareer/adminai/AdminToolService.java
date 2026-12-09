package com.fusioncareer.adminai;

import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AdminToolService {
  public static final List<String> TOOLS =
      List.of(
          "search_admin_jobs",
          "read_screening_candidates",
          "record_screening_findings",
          "query_admin_metrics",
          "propose_job_publication_change",
          "read_admin_change");

  public static List<String> available(Map<String, Object> grant) {
    var p = (List<?>) grant.getOrDefault("permissions", List.of());
    var tools = new ArrayList<String>();
    if (p.contains("admin.job.read"))
      tools.addAll(
          List.of("search_admin_jobs", "read_screening_candidates", "record_screening_findings"));
    if (p.contains("admin.analysis.job.read")
        || p.contains("admin.analysis.application.read")
        || p.contains("admin.analysis.favorite.read")) tools.add("query_admin_metrics");
    if (p.contains("admin.job.read")
        && p.contains("admin.change.read")
        && (p.contains("admin.job.publish.propose") || p.contains("admin.job.unpublish.propose")))
      tools.add("propose_job_publication_change");
    if (p.contains("admin.change.read") && p.contains("admin.job.read"))
      tools.add("read_admin_change");
    return tools;
  }

  private final AdminStore db;
  private final AdminContextService context;
  private final AdminScreeningService screening;
  private final AdminAnalyticsService analytics;
  private final AdminPublicationService publication;

  public Map<String, Object> execute(
      String token, String tool, String callId, Map<String, Object> args) {
    if (!TOOLS.contains(tool)) throw AdminAiException.invalid("UNKNOWN_TOOL");
    var c = context.verify(token, tool);
    long actor = c.actor();
    Map<String, Object> result;
    switch (tool) {
      case "search_admin_jobs" -> {
        db.fields(args, "filters");
        result = screening.create(actor, Map.of("filters", args.getOrDefault("filters", Map.of())));
        result.put(
            "items",
            screening.items(actor, AdminStore.number(result.get("setId")), 1, 20).get("items"));
      }
      case "read_screening_candidates" -> {
        db.fields(args, "setId", "itemIds", "page");
        long set = AdminStore.number(args.get("setId"));
        var requested = (List<?>) args.getOrDefault("itemIds", List.of());
        if (requested.size() > 20) throw AdminAiException.invalid("READ_LIMIT");
        var full = new ArrayList<Map<String, Object>>();
        if (requested.isEmpty())
          full.addAll(
              db.maps(
                  screening
                      .items(actor, set, (int) AdminStore.number(args.getOrDefault("page", 1)), 20)
                      .get("items")));
        else
          for (int p = 1; p <= 5; p++)
            full.addAll(db.maps(screening.items(actor, set, p, 100).get("items")));
        var items =
            full.stream()
                .filter(
                    i ->
                        requested.isEmpty()
                            || requested.stream()
                                .anyMatch(x -> x.toString().equals(i.get("jobId"))))
                .limit(20)
                .toList();
        result = Map.of("setId", Long.toString(set), "items", items);
      }
      case "record_screening_findings" -> result = screening.findings(actor, args);
      case "query_admin_metrics" -> result = analytics.query(actor, args);
      case "propose_job_publication_change" -> {
        var body = new LinkedHashMap<String, Object>(args);
        body.put(
            "idempotencyKey",
            db.hash(Map.of("run", c.run(), "callId", AdminStore.requiredText(callId, 128))));
        result = publication.propose(actor, body);
      }
      case "read_admin_change" -> {
        db.fields(args, "changeSetId");
        result = publication.read(actor, AdminStore.number(args.get("changeSetId")));
      }
      default -> throw AdminAiException.invalid("UNKNOWN_TOOL");
    }
    String dependencyType =
        tool.equals("query_admin_metrics")
            ? "query"
            : tool.contains("change") ? "change" : "screening";
    Object ref =
        result.get(
            dependencyType.equals("query")
                ? "queryId"
                : dependencyType.equals("change") ? "changeSetId" : "setId");
    if (ref == null) ref = args.get("setId");
    if (ref != null) addDependency(c, dependencyType, ref.toString());
    return result;
  }

  private void addDependency(AdminContextService.Context c, String type, String id) {
    var row =
        db.one(
            "SELECT dependencies_json FROM fc_admin_ai_message WHERE operator_id=? AND run_id=? AND"
                + " role='assistant'",
            c.actor(),
            c.run());
    if (row == null) return;
    var dependencies = db.map(row.get("dependencies_json"));
    var refs = new ArrayList<Map<String, Object>>(db.maps(dependencies.get("refs")));
    var item = Map.<String, Object>of("type", type, "id", id);
    if (!refs.contains(item)) refs.add(item);
    dependencies.put("refs", refs);
    db.jdbc.update(
        "UPDATE fc_admin_ai_message SET dependencies_json=? WHERE operator_id=? AND run_id=? AND"
            + " role='assistant' AND status='STREAMING'",
        db.json(dependencies),
        c.actor(),
        c.run());
  }
}
