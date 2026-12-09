package com.fusioncareer.adminai;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs against the dedicated test MySQL; fixtures must commit before worker transactions begin. */
@SpringBootTest(
    properties = {
      "admin-ai.enabled=true",
      "admin-ai.propose-enabled=true",
      "admin-ai.apply-enabled=true",
      "admin-ai.analytics-enabled=true",
      "admin-ai.context-secret=local-admin-context-32-bytes-for-test",
      "admin-ai.service-token=local-admin-service-token-32-bytes-for-test"
    })
@ActiveProfiles("test")
class AdminAiConcurrencyTest {
  @Autowired AdminStore db;
  @Autowired AdminPublicationService publication;
  @Autowired AdminPermissionService permissions;
  @Autowired PlatformTransactionManager transactionManager;

  private long actor;
  private final List<Long> jobs = new ArrayList<>();
  private ExecutorService workers;

  @BeforeEach
  void fixture() {
    actor = db.id();
    workers = Executors.newFixedThreadPool(2);
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              db.jdbc.update(
                  "INSERT INTO fc_user(id,username,role,status) VALUES(?,?,1,1)",
                  actor,
                  "concurrency-" + actor);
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
              for (int i = 0; i < 2; i++) {
                long id = db.id();
                jobs.add(id);
                db.jdbc.update(
                    "INSERT INTO"
                        + " fc_job_post(id,source_type,company_name,position_name,job_category,recruit_type,status,version,record_kind,application_deadline)"
                        + " VALUES(?,1,'并发验证单位','并发验证岗位',4,1,0,0,'NORMAL',?)",
                    id,
                    LocalDate.now(AdminStore.ZONE).plusDays(30));
              }
            });
  }

  @AfterEach
  void cleanup() throws InterruptedException {
    workers.shutdownNow();
    assertThat(workers.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              for (var set :
                  db.jdbc.queryForList(
                      "SELECT id FROM fc_admin_change_set WHERE proposed_by=?", actor)) {
                long id = AdminStore.number(set.get("id"));
                db.jdbc.update("DELETE FROM fc_admin_approval WHERE change_set_id=?", id);
                db.jdbc.update("DELETE FROM fc_admin_change_item WHERE change_set_id=?", id);
                db.jdbc.update("DELETE FROM fc_admin_change_set WHERE id=?", id);
              }
              db.jdbc.update("DELETE FROM fc_admin_request_dedup WHERE actor_id=?", actor);
              for (long job : jobs) {
                db.jdbc.update(
                    "DELETE FROM fc_admin_audit_event WHERE resource_type='JOB_POST' AND"
                        + " resource_id=?",
                    job);
                db.jdbc.update("DELETE FROM fc_job_post WHERE id=?", job);
              }
              db.jdbc.update(
                  "DELETE FROM fc_admin_audit_event WHERE resource_type='ADMIN_GRANT' AND"
                      + " resource_id=?",
                  actor);
              db.jdbc.update("DELETE FROM fc_admin_permission_grant WHERE user_id=?", actor);
              db.jdbc.update("DELETE FROM fc_user WHERE id=?", actor);
            });
  }

  private Map<String, Object> propose(String key) {
    return publication.propose(
        actor,
        Map.of(
            "command",
            "PUBLISH",
            "items",
            jobs.stream()
                .map(id -> Map.of("jobId", Long.toString(id), "expectedVersion", "0"))
                .toList(),
            "reason",
            "真实数据库并发验证",
            "idempotencyKey",
            key));
  }

  private Map<String, Object> approve(Map<String, Object> plan, String key) {
    return publication.approve(
        actor,
        AdminStore.number(plan.get("changeSetId")),
        Map.of(
            "planHash",
            plan.get("planHash"),
            "decision",
            "APPROVE",
            "comment",
            "确认",
            "idempotencyKey",
            key));
  }

  private Callable<Map<String, Object>> startTogether(
      CyclicBarrier barrier, Callable<Map<String, Object>> action) {
    return () -> {
      barrier.await(5, TimeUnit.SECONDS);
      return action.call();
    };
  }

  private void assertAppliedExactlyOnce() {
    for (long id : jobs) {
      var row = db.required("SELECT status,version FROM fc_job_post WHERE id=?", id);
      assertThat(AdminStore.number(row.get("status"))).isEqualTo(1L);
      assertThat(AdminStore.number(row.get("version"))).isEqualTo(1L);
      assertThat(
              db.jdbc.queryForObject(
                  "SELECT COUNT(*) FROM fc_admin_audit_event WHERE resource_type='JOB_POST'"
                      + " AND resource_id=?",
                  Integer.class,
                  id))
          .isEqualTo(1);
    }
  }

  @Test
  void concurrentDuplicateApprovalReturnsSameResultAndWritesOnlyOnce() throws Exception {
    var plan = propose("proposal");
    var barrier = new CyclicBarrier(2);
    var a = workers.submit(startTogether(barrier, () -> approve(plan, "same-approval")));
    var b = workers.submit(startTogether(barrier, () -> approve(plan, "same-approval")));
    assertThat(a.get(15, TimeUnit.SECONDS).get("status")).isEqualTo("APPLIED");
    assertThat(b.get(15, TimeUnit.SECONDS).get("status")).isEqualTo("APPLIED");
    assertAppliedExactlyOnce();
    assertThat(
            db.jdbc.queryForObject(
                "SELECT COUNT(*) FROM fc_admin_approval WHERE change_set_id=?",
                Integer.class,
                AdminStore.number(plan.get("changeSetId"))))
        .isEqualTo(1);
  }

  @Test
  void overlappingPlansHaveOneAppliedAndOneStale() throws Exception {
    var first = propose("first");
    var second = propose("second");
    var barrier = new CyclicBarrier(2);
    var a = workers.submit(startTogether(barrier, () -> approve(first, "approve-first")));
    var b = workers.submit(startTogether(barrier, () -> approve(second, "approve-second")));
    assertThat(
            List.of(
                a.get(15, TimeUnit.SECONDS).get("status"),
                b.get(15, TimeUnit.SECONDS).get("status")))
        .containsExactlyInAnyOrder("APPLIED", "STALE");
    assertAppliedExactlyOnce();
  }

  private Object terminalOrConflict(Callable<Map<String, Object>> call) throws Exception {
    try {
      return call.call().get("status");
    } catch (AdminAiException expected) {
      assertThat(expected.status).isEqualTo(409);
      return "CONFLICT";
    }
  }

  @Test
  void cancelAndApproveRaceHasOneConsistentTerminalOutcome() throws Exception {
    var plan = propose("proposal");
    long id = AdminStore.number(plan.get("changeSetId"));
    var barrier = new CyclicBarrier(2);
    var approval =
        workers.submit(
            () -> {
              barrier.await(5, TimeUnit.SECONDS);
              return terminalOrConflict(() -> approve(plan, "approve"));
            });
    var cancellation =
        workers.submit(
            () -> {
              barrier.await(5, TimeUnit.SECONDS);
              return terminalOrConflict(
                  () ->
                      publication.cancel(
                          actor,
                          id,
                          Map.of(
                              "expectedPlanHash",
                              plan.get("planHash"),
                              "idempotencyKey",
                              "cancel",
                              "reason",
                              "取消")));
            });
    var outcomes =
        List.of(approval.get(15, TimeUnit.SECONDS), cancellation.get(15, TimeUnit.SECONDS));
    String state =
        db.jdbc.queryForObject(
            "SELECT status FROM fc_admin_change_set WHERE id=?", String.class, id);
    assertThat(state).isIn("APPLIED", "CANCELLED");
    assertThat(outcomes).containsExactlyInAnyOrder(state, "CONFLICT");
    if (state.equals("APPLIED")) assertAppliedExactlyOnce();
    else {
      for (long job : jobs) {
        assertThat(
                db.jdbc.queryForObject(
                    "SELECT version FROM fc_job_post WHERE id=?", Long.class, job))
            .isZero();
        assertThat(
                db.jdbc.queryForObject(
                    "SELECT status FROM fc_job_post WHERE id=?", Integer.class, job))
            .isZero();
      }
    }
  }

  @Test
  void grantRevocationCommittedFirstPreventsApproval() throws Exception {
    var plan = propose("proposal");
    var grantLocked = new CountDownLatch(1);
    var approvalStarted = new CountDownLatch(1);
    var revoked = new CountDownLatch(1);
    var revocation =
        workers.submit(
            () -> {
              new TransactionTemplate(transactionManager)
                  .executeWithoutResult(
                      status -> {
                        db.required(
                            "SELECT user_id FROM fc_admin_permission_grant WHERE user_id=? FOR"
                                + " UPDATE",
                            actor);
                        grantLocked.countDown();
                        try {
                          if (!approvalStarted.await(5, TimeUnit.SECONDS))
                            throw new AssertionError("approval did not start");
                        } catch (InterruptedException interrupted) {
                          Thread.currentThread().interrupt();
                          throw new IllegalStateException(interrupted);
                        }
                        db.jdbc.update(
                            "UPDATE fc_admin_permission_grant SET enabled=0,version=version+1 WHERE"
                                + " user_id=?",
                            actor);
                      });
              revoked.countDown();
            });
    var approval =
        workers.submit(
            () -> {
              try {
                if (!grantLocked.await(5, TimeUnit.SECONDS))
                  throw new AssertionError("grant lock unavailable");
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
              }
              assertThatThrownBy(
                      () ->
                          new TransactionTemplate(transactionManager)
                              .executeWithoutResult(
                                  tx -> {
                                    // Establish a REPEATABLE READ snapshot before revocation
                                    // commits. The later
                                    // execution guard must use a locking current read rather than
                                    // this old snapshot.
                                    permissions.require(actor, "admin.job.publish.approve");
                                    approvalStarted.countDown();
                                    try {
                                      if (!revoked.await(5, TimeUnit.SECONDS))
                                        throw new AssertionError("revocation did not commit");
                                    } catch (InterruptedException interrupted) {
                                      Thread.currentThread().interrupt();
                                      throw new IllegalStateException(interrupted);
                                    }
                                    approve(plan, "approve-after-revoke");
                                  }))
                  .isInstanceOf(AdminAiException.class);
            });
    revocation.get(15, TimeUnit.SECONDS);
    approval.get(15, TimeUnit.SECONDS);
    for (long job : jobs)
      assertThat(
              db.jdbc.queryForObject("SELECT version FROM fc_job_post WHERE id=?", Long.class, job))
          .isZero();
    assertThat(
            db.jdbc.queryForObject(
                "SELECT status FROM fc_admin_change_set WHERE id=?",
                String.class,
                AdminStore.number(plan.get("changeSetId"))))
        .isEqualTo("PENDING_REVIEW");
  }
}
