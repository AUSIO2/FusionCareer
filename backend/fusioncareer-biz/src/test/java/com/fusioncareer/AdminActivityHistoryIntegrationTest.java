package com.fusioncareer;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fusioncareer.entity.UserActivityLogEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.mapper.UserActivityLogMapper;
import com.fusioncareer.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdminActivityHistoryIntegrationTest {

    private static final LocalDate DAY = LocalDate.of(2094, 10, 24);
    private static final LocalDateTime ORIGINAL_START = LocalDateTime.of(2094, 10, 16, 0, 0);
    private static final LocalDateTime ORIGINAL_END = LocalDateTime.of(2094, 11, 24, 11, 36, 29, 297_000_000);
    private static final String SOURCE_SHA = "a".repeat(64);

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserService users;
    @Autowired private UserActivityLogMapper activityMapper;

    private final List<Long> actors = new ArrayList<>();

    @AfterEach
    void cleanupTokens() {
        actors.forEach(StpUtil::logout);
        // All inserted fixture rows are rolled back by the test transaction.
    }

    @Test
    void noMatchingEvidenceReturnsNullSiteEntryAndEmptyListsWithCollectionStart() throws Exception {
        LocalDate empty = LocalDate.of(2098, 1, 2);
        JsonNode history = summary(token(user(UserRole.SUPERADMIN)), empty, empty, "ALL").path("history");

        assertThat(history.path("siteEntry").isNull()).isTrue();
        assertThat(history.path("loginSnapshots").isEmpty()).isTrue();
        assertThat(history.path("loginDailySnapshots").isEmpty()).isTrue();
        assertThat(history.path("loginDetailsRecovered").asBoolean()).isFalse();
        assertThat(LocalDateTime.parse(history.path("collectionStartedAt").asText()))
                .isEqualTo(LocalDateTime.of(2026, 11, 24, 20, 38, 25, 906_000_000));
    }

    @Test
    void siteEntryUsesSelectedDaysAndActualBoundsIndependentlyOfAccountCohort() throws Exception {
        LocalDateTime firstObserved = DAY.atTime(23, 19, 10, 123_456_000);
        LocalDateTime lastObserved = DAY.plusDays(1).atTime(20, 38, 25);
        site(DAY.minusDays(1), 999, DAY.minusDays(1).atStartOfDay(), DAY.atStartOfDay());
        site(DAY, 12, firstObserved, DAY.plusDays(1).atStartOfDay());
        site(DAY.plusDays(1), 18, DAY.plusDays(1).atStartOfDay(), lastObserved);
        site(DAY.plusDays(2), 999, DAY.plusDays(2).atStartOfDay(), DAY.plusDays(3).atStartOfDay());
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode student = summary(token, DAY, DAY.plusDays(1), "STUDENT");
        JsonNode all = summary(token, DAY, DAY.plusDays(1), "ALL");
        JsonNode site = student.path("history").path("siteEntry");
        assertThat(site).isEqualTo(all.path("history").path("siteEntry"));
        assertThat(site.path("requestCount").asLong()).isEqualTo(30);
        assertThat(site.path("requestCount").isTextual()).isTrue();
        assertThat(LocalDateTime.parse(site.path("from").asText())).isEqualTo(firstObserved);
        assertThat(LocalDateTime.parse(site.path("to").asText())).isEqualTo(lastObserved);
        assertThat(site.path("daily").size()).isEqualTo(2);
        assertThat(site.path("daily").get(0).path("date").asText()).isEqualTo(DAY.toString());
        assertThat(site.path("daily").get(1).path("requestCount").asLong()).isEqualTo(18);
        assertThat(LocalDateTime.parse(site.path("daily").get(0).path("from").asText())).isEqualTo(firstObserved);
        assertThat(LocalDateTime.parse(site.path("daily").get(0).path("to").asText())).isEqualTo(DAY.plusDays(1).atStartOfDay());
        assertThat(LocalDateTime.parse(site.path("daily").get(1).path("from").asText())).isEqualTo(DAY.plusDays(1).atStartOfDay());
        assertThat(LocalDateTime.parse(site.path("daily").get(1).path("to").asText())).isEqualTo(lastObserved);
        assertThat(student.path("visitCount").asLong()).isZero();
        assertThat(student.path("visitorCount").asLong()).isZero();
    }

    @Test
    void partialFirstAndLastHistoryDaysExposeExactImportedIntervalsForCsv() throws Exception {
        LocalDate first = LocalDate.of(2026, 10, 18);
        LocalDate last = LocalDate.of(2026, 11, 24);
        site(first, 12, first.atTime(23, 19, 10), first.plusDays(1).atStartOfDay());
        site(last, 18, last.atStartOfDay(), last.atTime(20, 38, 25));
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode daily = summary(token, first, last, "ALL").path("history").path("siteEntry").path("daily");

        assertThat(daily.size()).isEqualTo(2);
        assertThat(daily.get(0).path("from").asText()).isEqualTo("2026-10-18T23:19:10");
        assertThat(daily.get(0).path("to").asText()).isEqualTo("2026-10-19T00:00:00");
        assertThat(daily.get(1).path("from").asText()).isEqualTo("2026-11-24T00:00:00");
        assertThat(daily.get(1).path("to").asText()).isEqualTo("2026-11-24T20:38:25");
    }

    @Test
    void periodSnapshotsKeepOriginalWindowsNullsAndCaptureVersionsWithoutAddingToLiveCounts() throws Exception {
        snapshot("STUDENT", "PERIOD", ORIGINAL_START, ORIGINAL_START.plusDays(15),
                null, 98L, ORIGINAL_END);
        snapshot("STUDENT", "PERIOD", ORIGINAL_START, ORIGINAL_START.plusDays(30),
                null, 147L, ORIGINAL_END);
        snapshot("STUDENT", "PERIOD", ORIGINAL_START, ORIGINAL_END, 225L, 155L, ORIGINAL_END);
        snapshot("ALL", "PERIOD", ORIGINAL_START, ORIGINAL_END, 261L, null, ORIGINAL_END);
        snapshot("ALL", "PERIOD", ORIGINAL_START, ORIGINAL_END, 269L, null, ORIGINAL_END.plusDays(1));
        // Adjacent, non-overlapping periods must be excluded.
        snapshot("ALL", "PERIOD", DAY.minusDays(2).atStartOfDay(), DAY.atStartOfDay(),
                900L, 900L, ORIGINAL_END);
        snapshot("ALL", "PERIOD", DAY.plusDays(1).atStartOfDay(), DAY.plusDays(2).atStartOfDay(),
                900L, 900L, ORIGINAL_END);
        UserEntity actor = user(UserRole.NORMAL);
        liveEvent(actor, "LOGIN", "SSO", DAY.atTime(9, 0));
        liveEvent(actor, "VISIT", "WEB", DAY.atTime(9, 1));
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode studentSummary = summary(token, DAY, DAY, "STUDENT");
        JsonNode student = studentSummary.path("history").path("loginSnapshots");
        assertThat(student.size()).isEqualTo(3);
        assertThat(student.get(0).path("loginCount").isNull()).isTrue();
        assertThat(student.get(0).path("loginUserCount").asLong()).isEqualTo(98);
        assertThat(student.get(1).path("loginUserCount").asLong()).isEqualTo(147);
        assertThat(student.get(2).path("loginCount").asLong()).isEqualTo(225);
        assertThat(LocalDateTime.parse(student.get(0).path("from").asText())).isEqualTo(ORIGINAL_START);
        assertThat(LocalDateTime.parse(student.get(0).path("to").asText())).isEqualTo(ORIGINAL_START.plusDays(15));
        assertThat(studentSummary.path("loginCount").asLong()).isEqualTo(1);
        assertThat(studentSummary.path("loginUserCount").asLong()).isEqualTo(1);
        assertThat(studentSummary.path("visitCount").asLong()).isEqualTo(1);
        assertThat(studentSummary.path("ai").path("roundCount").asLong()).isZero();

        JsonNode allSummary = summary(token, DAY, DAY, "ALL");
        JsonNode all = allSummary.path("history").path("loginSnapshots");
        assertThat(all.size()).isEqualTo(2);
        assertThat(all.get(0).path("loginCount").asLong()).isEqualTo(261);
        assertThat(all.get(1).path("loginCount").asLong()).isEqualTo(269);
        for (JsonNode row : all) {
            assertThat(row.path("cohort").asText()).isEqualTo("ALL");
            assertThat(row.path("loginUserCount").isNull()).isTrue();
            assertThat(row.path("coverageStatus").asText()).isEqualTo("PARTIAL");
            assertThat(LocalDateTime.parse(row.path("from").asText())).isEqualTo(ORIGINAL_START);
            assertThat(LocalDateTime.parse(row.path("to").asText())).isEqualTo(ORIGINAL_END);
        }
        assertThat(allSummary.path("loginCount").asLong()).isEqualTo(1);
        assertThat(allSummary.path("loginUserCount").asLong()).isEqualTo(1);
        assertThat(allSummary.path("history").path("loginDetailsRecovered").asBoolean()).isFalse();
        JsonNode events = data(mvc.perform(get("/admin/activity/events").header("Fusion-Token", token)
                        .param("from", DAY.toString()).param("to", DAY.toString()).param("cohort", "ALL"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(events.path("total").asLong()).isEqualTo(2);
    }

    @Test
    void dailySnapshotsRespectDayAndCohortAndRetainNullableUvAndCaptureOrder() throws Exception {
        snapshot("STUDENT", "DAY", DAY.minusDays(1).atStartOfDay(), DAY.atStartOfDay(),
                null, 999L, ORIGINAL_END);
        snapshot("STUDENT", "DAY", DAY.atStartOfDay(), DAY.plusDays(1).atStartOfDay(),
                null, 10L, ORIGINAL_END);
        snapshot("STUDENT", "DAY", DAY.atStartOfDay(), DAY.plusDays(1).atStartOfDay(),
                null, null, ORIGINAL_END.plusDays(1));
        snapshot("STUDENT", "DAY", DAY.plusDays(1).atStartOfDay(), DAY.plusDays(2).atStartOfDay(),
                null, 999L, ORIGINAL_END);
        snapshot("ALL", "DAY", DAY.atStartOfDay(), DAY.plusDays(1).atStartOfDay(),
                null, 20L, ORIGINAL_END);
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode studentHistory = summary(token, DAY, DAY, "STUDENT").path("history");
        JsonNode daily = studentHistory.path("loginDailySnapshots");
        assertThat(studentHistory.path("loginSnapshots").isEmpty()).isTrue();
        assertThat(daily.size()).isEqualTo(2);
        assertThat(daily.get(0).path("date").asText()).isEqualTo(DAY.toString());
        assertThat(daily.get(0).path("loginUserCount").asLong()).isEqualTo(10);
        assertThat(daily.get(1).path("loginUserCount").isNull()).isTrue();
        assertThat(daily.get(0).path("coverageStatus").asText()).isEqualTo("PARTIAL");
        assertThat(LocalDateTime.parse(daily.get(0).path("capturedAt").asText())).isEqualTo(ORIGINAL_END);
        assertThat(LocalDateTime.parse(daily.get(1).path("capturedAt").asText())).isEqualTo(ORIGINAL_END.plusDays(1));
        JsonNode all = summary(token, DAY, DAY, "ALL").path("history").path("loginDailySnapshots");
        assertThat(all.size()).isEqualTo(1);
        assertThat(all.get(0).path("loginUserCount").asLong()).isEqualTo(20);
    }

    @Test
    void naturalKeysPreventDuplicateHistoricalRowsFromBeingCountedTwice() throws Exception {
        site(DAY, 12, DAY.atStartOfDay(), DAY.plusDays(1).atStartOfDay());
        assertThatThrownBy(() -> site(DAY, 12, DAY.atStartOfDay(), DAY.plusDays(1).atStartOfDay()))
                .isInstanceOf(DuplicateKeyException.class);
        snapshot("ALL", "PERIOD", ORIGINAL_START, ORIGINAL_END, 261L, null, ORIGINAL_END);
        assertThatThrownBy(() -> snapshot("ALL", "PERIOD", ORIGINAL_START, ORIGINAL_END,
                261L, null, ORIGINAL_END)).isInstanceOf(DuplicateKeyException.class);

        JsonNode history = summary(token(user(UserRole.SUPERADMIN)), DAY, DAY, "ALL").path("history");
        assertThat(history.path("siteEntry").path("requestCount").asLong()).isEqualTo(12);
        assertThat(history.path("loginSnapshots").size()).isEqualTo(1);
    }

    private void site(LocalDate day, long count, LocalDateTime from, LocalDateTime to) {
        jdbc.update("""
                INSERT INTO fc_history_site_entry_daily
                  (day, request_count, observed_from, observed_to, source_sha256, import_batch)
                VALUES (?, ?, ?, ?, ?, ?)
                """, day, count, from, to, SOURCE_SHA, "history-integration-test");
    }

    private void snapshot(String cohort, String grain, LocalDateTime from, LocalDateTime to,
                          Long count, Long users, LocalDateTime capturedAt) {
        jdbc.update("""
                INSERT INTO fc_history_login_snapshot
                  (snapshot_key, cohort, grain, period_start, period_end, login_count,
                   login_user_count, captured_at, source_sha256, import_batch)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID().toString().replace("-", "").repeat(2), cohort, grain,
                from, to, count, users, capturedAt, SOURCE_SHA, "history-integration-test");
    }

    private void liveEvent(UserEntity actor, String type, String source, LocalDateTime at) {
        UserActivityLogEntity event = new UserActivityLogEntity();
        event.setEventId(UUID.randomUUID().toString());
        event.setEventType(type);
        event.setUserId(actor.getId());
        event.setUserRole(UserRole.NORMAL);
        event.setHasSchoolIdentity(true);
        event.setSource(source);
        event.setCreatedAt(at);
        activityMapper.insertEvent(event);
    }

    private UserEntity user(UserRole role) {
        UserEntity user = new UserEntity();
        user.setUsername("history-test-" + UUID.randomUUID().toString().substring(0, 8));
        user.setRole(role);
        user.setStatus(UserStatus.NORMAL);
        users.save(user);
        actors.add(user.getId());
        return user;
    }

    private String token(UserEntity user) {
        return StpUtil.getStpLogic().createLoginSession(user.getId());
    }

    private JsonNode summary(String token, LocalDate from, LocalDate to, String cohort) throws Exception {
        return data(mvc.perform(get("/admin/activity/summary").header("Fusion-Token", token)
                        .param("from", from.toString()).param("to", to.toString()).param("cohort", cohort))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode data(String response) throws Exception {
        return json.readTree(response).path("data");
    }
}
