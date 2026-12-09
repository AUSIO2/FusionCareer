package com.fusioncareer.adminai;

import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Call inside the same transaction as the referenced durable operation. */
@Component
@RequiredArgsConstructor
public class AdminDedup {
  private final AdminStore db;

  public Long find(long actor, String op, String key, Object body) {
    key = AdminStore.requiredText(key, 128);
    String hash = db.hash(body);
    db.jdbc.update(
        "INSERT IGNORE INTO fc_admin_request_dedup(actor_id,operation,idempotency_key,request_hash)"
            + " VALUES(?,?,?,?)",
        actor,
        op,
        key,
        hash);
    Map<String, Object> row =
        db.required(
            "SELECT * FROM fc_admin_request_dedup WHERE actor_id=? AND operation=? AND"
                + " idempotency_key=? FOR UPDATE",
            actor,
            op,
            key);
    if (!hash.equals(row.get("request_hash")))
      throw AdminAiException.conflict("IDEMPOTENCY_CONFLICT");
    return row.get("result_ref") == null ? null : AdminStore.number(row.get("result_ref"));
  }

  public void done(long actor, String op, String key, long ref, String state) {
    db.jdbc.update(
        "UPDATE fc_admin_request_dedup SET result_ref=?,result_status=? WHERE actor_id=? AND"
            + " operation=? AND idempotency_key=?",
        ref,
        state,
        actor,
        op,
        key);
  }
}
