package com.fusioncareer.adminai;

import com.fusioncareer.common.R;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/admin-ai/tools")
public class AdminToolController {
  private final AdminContextService contexts;
  private final AdminToolService tools;

  @PostMapping("/{toolName}")
  public R<?> execute(
      @PathVariable String toolName,
      @RequestHeader("X-Admin-AI-Service-Token") String service,
      @RequestHeader("X-Admin-Agent-Context") String context,
      @RequestHeader("X-Admin-Tool-Call-Id") String callId,
      @RequestBody Map<String, Object> args,
      @RequestHeader HttpHeaders headers) {
    contexts.requireService(service);
    var metadata = new LinkedHashMap<String, Object>();
    for (String field :
        java.util.List.of(
            "Skill-Id",
            "Skill-Version",
            "Instruction-Hash",
            "Tool-Contract-Version",
            "Prompt-Version",
            "Model-Version")) {
      String value = headers.getFirst("X-Admin-" + field);
      if (value != null) {
        if (value.length() > 200) throw AdminAiException.invalid("INVALID_PROVENANCE");
        metadata.put(field, value);
      }
    }
    String skill = AdminStore.text(metadata.get("Skill-Id"));
    if (!skill.isEmpty()
        && !java.util.Set.of("screening", "publication_proposal", "analytics").contains(skill))
      throw AdminAiException.invalid("INVALID_SKILL");
    metadata.put("runCallId", callId);
    return R.success(
        AdminProvenance.with(metadata, () -> tools.execute(context, toolName, callId, args)));
  }
}
