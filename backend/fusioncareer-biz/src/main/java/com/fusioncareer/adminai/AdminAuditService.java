package com.fusioncareer.adminai;

import com.fusioncareer.entity.JobPostEntity;
import com.fusioncareer.enums.JobPostStatus;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminAuditService {
  private final AdminStore db;
  private final AdminAiProperties properties;

  @Transactional
  public void recordJobMutation(
      Long actor, String origin, JobPostEntity before, JobPostEntity after, Long changeSetId) {
    if (!properties.isEnabled()) return;
    JobPostEntity target = after == null ? before : after;
    if (target == null) return;
    Long from = before == null ? null : before.getVersion();
    Long to = after == null ? (from == null ? 0 : from + 1) : after.getVersion();
    String type =
        before == null
            ? (after.getStatus() == JobPostStatus.PUBLISHED ? "CREATE_AND_PUBLISH" : "CREATE")
            : after == null
                ? "DELETE"
                : before.getStatus() != after.getStatus()
                    ? (after.getStatus() == JobPostStatus.PUBLISHED
                        ? "PUBLISH"
                        : after.getStatus() == JobPostStatus.OFFLINE
                            ? "UNPUBLISH"
                            : "STATE_CHANGED")
                    : "UPDATE";
    String aad = "event:" + target.getId() + ":" + to;
    db.jdbc.update(
        "INSERT INTO"
            + " fc_admin_audit_event(id,actor_id,origin,resource_id,from_version,to_version,change_set_id,event_type,snapshot_json)"
            + " VALUES(?,?,?,?,?,?,?,?,?)",
        db.id(),
        actor,
        origin,
        target.getId(),
        from,
        to,
        changeSetId,
        type,
        db.encrypt(
            aad,
            Map.of(
                "before",
                before == null ? Map.of("exists", false) : before,
                "after",
                after == null ? Map.of("exists", false) : after)));
    if (before != null
        && (after == null
            || !Objects.equals(before.getSourceType(), after.getSourceType())
            || !Objects.equals(before.getJobCategory(), after.getJobCategory())
            || !Objects.equals(before.getRecordKind(), after.getRecordKind()))) bumpScopeEpoch();
  }

  public void bumpScopeEpoch() {
    db.jdbc.update(
        "UPDATE fc_admin_authorization_epoch SET scope_data_version=scope_data_version+1 WHERE"
            + " id=1");
  }

  public long scopeEpoch() {
    return AdminStore.number(
        db.required("SELECT scope_data_version FROM fc_admin_authorization_epoch WHERE id=1")
            .get("scope_data_version"));
  }
}
