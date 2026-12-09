package com.fusioncareer;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fusioncareer.entity.AiMessageEntity;
import com.fusioncareer.entity.UserActivityLogEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.enums.AiMessageRole;
import com.fusioncareer.enums.AiMessageStatus;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.mapper.AiMessageMapper;
import com.fusioncareer.mapper.AiSessionMapper;
import com.fusioncareer.mapper.UserActivityLogMapper;
import com.fusioncareer.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdminActivityIntegrationTest {

    private static final LocalDate FROM = LocalDate.of(2090, 10, 16);
    private static final LocalDate TO = FROM.plusDays(1);

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private UserService users;
    @Autowired private UserActivityLogMapper activityMapper;
    @Autowired private AiMessageMapper aiMessages;
    @Autowired private AiSessionMapper aiSessions;

    private final List<Long> actors = new ArrayList<>();

    @AfterEach
    void cleanupTokens() {
        actors.forEach(StpUtil::logout);
        // Test-managed transaction rolls back only this test's users and events.
    }

    @Test
    void anonymousRequestsAreRejectedBeforeInvalidFiltersAreProcessed() throws Exception {
        for (String endpoint : List.of("summary", "events")) {
            mvc.perform(get("/admin/activity/" + endpoint).param("cohort", "INVALID"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value(ResultCode.USER_NOT_LOGGED_IN.getCode()));
        }
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"NORMAL", "ADMIN"})
    void onlySuperAdminCanReadEitherEndpoint(UserRole role) throws Exception {
        String token = token(user(role));
        for (String endpoint : List.of("summary", "events")) {
            mvc.perform(get("/admin/activity/" + endpoint).header("Fusion-Token", token)
                            .param("cohort", "INVALID"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(ResultCode.FORBIDDEN.getCode()));
        }
    }

    @Test
    void summaryDeduplicatesAcrossDaysUsesSnapshotsAndExcludesMockAndInvalidSources() throws Exception {
        Fixture data = fixture();
        String token = token(user(UserRole.SUPERADMIN));
        // Historical NORMAL events remain in STUDENT after the live account is promoted.
        data.first().setRole(UserRole.ADMIN);
        users.updateById(data.first());

        JsonNode student = response(mvc.perform(get("/admin/activity/summary")
                        .header("Fusion-Token", token).param("from", FROM.toString()).param("to", TO.toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andReturn());

        assertThat(student.path("cohort").asText()).isEqualTo("STUDENT");
        assertThat(student.path("visitCount").asLong()).isEqualTo(3);
        assertThat(student.path("visitorCount").asLong()).isEqualTo(2);
        assertThat(student.path("loginCount").asLong()).isEqualTo(3);
        assertThat(student.path("loginUserCount").asLong()).isEqualTo(2);
        assertThat(student.path("visitCount").isTextual()).isTrue();
        assertThat(student.path("firstRecordedAt").asText()).startsWith("1001-01-01");
        JsonNode daily = student.path("daily");
        assertThat(daily.size()).isEqualTo(2);
        assertThat(daily.get(0).path("date").asText()).isEqualTo(FROM.toString());
        assertThat(daily.get(1).path("date").asText()).isEqualTo(TO.toString());
        assertThat(daily.get(0).path("visitorCount").asLong()).isEqualTo(1);
        assertThat(daily.get(1).path("visitorCount").asLong()).isEqualTo(2);
        assertThat(daily.get(0).path("loginUserCount").asLong()).isEqualTo(1);
        assertThat(daily.get(1).path("loginUserCount").asLong()).isEqualTo(2);

        JsonNode all = summary(token, FROM, TO, "ALL");
        assertThat(all.path("visitCount").asLong()).isEqualTo(5);
        assertThat(all.path("visitorCount").asLong()).isEqualTo(4);
        assertThat(all.path("loginCount").asLong()).isEqualTo(5);
        assertThat(all.path("loginUserCount").asLong()).isEqualTo(4);
        assertThat(all.path("firstRecordedAt").asText()).startsWith("1000-01-02");
    }

    @Test
    void eventFilterAndPaginationReturnOnlyAllowedSourcesAndStringIds() throws Exception {
        fixture();
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode page = events(token, FROM, TO, "STUDENT", "LOGIN", 1, 2);
        assertThat(page.path("total").asLong()).isEqualTo(3);
        assertThat(page.path("totalPages").asInt()).isEqualTo(2);
        assertThat(page.path("list").size()).isEqualTo(2);
        for (JsonNode row : page.path("list")) {
            assertThat(row.path("id").isTextual()).isTrue();
            assertThat(row.path("userId").isTextual()).isTrue();
            assertThat(row.path("eventType").asText()).isEqualTo("LOGIN");
            assertThat(row.path("source").asText()).isEqualTo("SSO");
            assertThat(row.path("userRole").asText()).isEqualTo("NORMAL");
            assertThat(row.path("hasSchoolIdentity").asBoolean()).isTrue();
            assertThat(row.has("eventId")).isFalse();
        }
        JsonNode second = events(token, FROM, TO, "STUDENT", "LOGIN", 2, 2);
        assertThat(second.path("list").size()).isEqualTo(1);
        assertThat(second.path("list").get(0).path("id").asText())
                .isNotEqualTo(page.path("list").get(1).path("id").asText());
        assertThat(events(token, FROM, TO, "STUDENT", "LOGIN", 3, 2).path("list").isEmpty()).isTrue();
        assertThat(events(token, FROM, TO, "ALL", "VISIT", 1, 100).path("total").asLong()).isEqualTo(5);
        assertThat(events(token, FROM, TO, "STUDENT", null, 1, 100).path("total").asLong()).isEqualTo(6);
    }

    @Test
    void stableEventOrderUsesDescendingIdWhenTimestampsMatch() throws Exception {
        UserEntity actor = user(UserRole.NORMAL);
        LocalDate date = LocalDate.of(2091, 5, 6);
        long firstId = event(actor, "VISIT", "WEB", date.atTime(12, 0), UserRole.NORMAL, true);
        long secondId = event(actor, "VISIT", "WEB", date.atTime(12, 0), UserRole.NORMAL, true);
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode first = events(token, date, date, "STUDENT", null, 1, 1);
        JsonNode second = events(token, date, date, "STUDENT", null, 2, 1);
        assertThat(first.path("list").get(0).path("id").asText()).isEqualTo(Long.toString(secondId));
        assertThat(second.path("list").get(0).path("id").asText()).isEqualTo(Long.toString(firstId));
    }

    @Test
    void first15And30DaysIncludeEndOfDayButExcludeTheFollowingMidnight() throws Exception {
        UserEntity first = user(UserRole.NORMAL);
        UserEntity second = user(UserRole.NORMAL);
        UserEntity third = user(UserRole.NORMAL);
        event(first, "LOGIN", "SSO", FROM.plusDays(14).atTime(23, 59, 59, 999_000_000), UserRole.NORMAL, true);
        event(second, "LOGIN", "SSO", FROM.plusDays(15).atStartOfDay(), UserRole.NORMAL, true);
        event(first, "LOGIN", "SSO", FROM.plusDays(29).atTime(23, 59, 59, 999_000_000), UserRole.NORMAL, true);
        event(third, "LOGIN", "SSO", FROM.plusDays(30).atStartOfDay(), UserRole.NORMAL, true);
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode first15 = summary(token, FROM, FROM.plusDays(14), "STUDENT");
        JsonNode first30 = summary(token, FROM, FROM.plusDays(29), "STUDENT");
        assertThat(first15.path("loginCount").asLong()).isEqualTo(1);
        assertThat(first15.path("loginUserCount").asLong()).isEqualTo(1);
        assertThat(first30.path("loginCount").asLong()).isEqualTo(3);
        assertThat(first30.path("loginUserCount").asLong()).isEqualTo(2);
        assertThat(events(token, FROM, FROM.plusDays(14), "STUDENT", "LOGIN", 1, 20)
                .path("total").asLong()).isEqualTo(1);
        assertThat(events(token, FROM, FROM.plusDays(29), "STUDENT", "LOGIN", 1, 20)
                .path("total").asLong()).isEqualTo(3);
    }

    @Test
    void emptyWindowHasZeroCountsAndNoDailyRowsButEarliestRecordIsOutsideWindow() throws Exception {
        UserEntity actor = user(UserRole.NORMAL);
        event(actor, "LOGIN", "SSO", LocalDate.of(1001, 1, 1).atStartOfDay(), UserRole.NORMAL, true);
        LocalDate date = LocalDate.of(2093, 2, 8);
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode result = summary(token, date, date, "STUDENT");
        for (String key : List.of("visitCount", "visitorCount", "loginCount", "loginUserCount")) {
            assertThat(result.path(key).asLong()).isZero();
        }
        assertThat(result.path("daily").isEmpty()).isTrue();
        assertThat(result.path("firstRecordedAt").asText()).startsWith("1001-01-01");
        JsonNode page = events(token, date, date, "STUDENT", null, 1, 20);
        assertThat(page.path("total").asLong()).isZero();
        assertThat(page.path("list").isEmpty()).isTrue();
    }

    @Test
    void invalidDateRangeCohortEventTypeAndPaginationReturn400() throws Exception {
        String token = token(user(UserRole.SUPERADMIN));
        List<Map<String, String>> invalidSummary = List.of(
                Map.of("from", "not-a-date"),
                Map.of("from", "2026-02-30"),
                Map.of("from", "2026-11-25", "to", "2026-11-24"),
                Map.of("from", "2024-01-01", "to", "2025-01-01"),
                Map.of("cohort", "ADMIN"), Map.of("cohort", ""),
                Map.of("to", "9999-12-31"));
        for (Map<String, String> invalid : invalidSummary) {
            for (String endpoint : List.of("summary", "events")) {
                var request = get("/admin/activity/" + endpoint).header("Fusion-Token", token);
                invalid.forEach(request::param);
                mvc.perform(request).andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value(ResultCode.VALIDATE_FAILED.getCode()));
            }
        }
        for (Map<String, String> invalid : List.of(
                Map.of("eventType", "MOCK"), Map.of("eventType", ""),
                Map.of("page", "0"), Map.of("page", "bad"),
                Map.of("size", "0"), Map.of("size", "101"))) {
            var request = get("/admin/activity/events").header("Fusion-Token", token);
            invalid.forEach(request::param);
            mvc.perform(request).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(ResultCode.VALIDATE_FAILED.getCode()));
        }
    }

    @Test
    void aiSummaryIncludesAllEpochsDeduplicatesAcrossDaysAndClassifiesReplies() throws Exception {
        UserEntity first = aiStudent();
        UserEntity second = aiStudent();
        UserEntity admin = aiStudent();
        admin.setRole(UserRole.ADMIN);
        users.updateById(admin);
        UserEntity noIdentity = user(UserRole.NORMAL);
        noIdentity.setStudentId("  ");
        users.updateById(noIdentity);
        UserEntity orphan = user(UserRole.NORMAL);
        users.removeById(orphan.getId());
        aiRound(orphan.getId(), 99, LocalDate.of(1000, 1, 1).atStartOfDay(), null, null);
        aiRound(first.getId(), 99, LocalDate.of(1001, 1, 1).atStartOfDay(), null, null);
        aiRound(first.getId(), 1, FROM.atStartOfDay(), AiMessageStatus.COMPLETED, FROM.atStartOfDay());
        aiRound(first.getId(), 1, TO.atTime(9, 0), AiMessageStatus.COMPLETED, TO.atTime(9, 1));
        aiRound(first.getId(), 2, TO.atTime(10, 0), AiMessageStatus.CANCELLED, TO.atTime(10, 1));
        aiRound(second.getId(), 1, TO.atTime(11, 0), AiMessageStatus.FAILED, TO.atTime(11, 1));
        aiRound(second.getId(), 1, TO.atTime(12, 0), null, null);
        aiRound(second.getId(), 1, TO.atTime(13, 0), AiMessageStatus.PENDING, TO.atTime(13, 0));
        aiRound(second.getId(), 1, TO.atTime(14, 0), AiMessageStatus.STREAMING, TO.atTime(14, 0));
        // The USER belongs to this window; a reply created at next midnight does not.
        aiRound(second.getId(), 1, TO.atTime(23, 59, 59, 999_000_000),
                AiMessageStatus.COMPLETED, TO.plusDays(1).atStartOfDay());
        aiRound(first.getId(), 3, TO.plusDays(1).atStartOfDay(), AiMessageStatus.COMPLETED,
                TO.plusDays(1).atStartOfDay());
        aiRound(first.getId(), 3, FROM.minusDays(1).atTime(23, 59, 59, 999_000_000),
                AiMessageStatus.COMPLETED, FROM.atStartOfDay());
        aiRound(admin.getId(), 1, FROM.atTime(8, 0), AiMessageStatus.COMPLETED, FROM.atTime(8, 1));
        aiRound(noIdentity.getId(), 1, FROM.atTime(8, 30), AiMessageStatus.CANCELLED, FROM.atTime(8, 31));
        aiRound(orphan.getId(), 1, FROM.atTime(9, 0), AiMessageStatus.FAILED, FROM.atTime(9, 1));
        // A session row without any USER message must not contribute to AI usage.
        aiSessions.createSession(aiStudent().getId());
        String token = token(user(UserRole.SUPERADMIN));

        JsonNode summary = summary(token, FROM, TO, "STUDENT");
        assertThat(summary.path("daily").isEmpty()).isTrue();
        JsonNode ai = summary.path("ai");
        assertAiCounts(ai, 2, 3, 8, 2, 1, 1, 4);
        assertThat(ai.path("roundCount").isTextual()).isTrue();
        assertThat(ai.path("firstRecordedAt").asText()).startsWith("1001-01-01");
        assertThat(ai.path("daily").size()).isEqualTo(2);
        assertThat(ai.path("daily").get(0).path("date").asText()).isEqualTo(FROM.toString());
        assertThat(ai.path("daily").get(1).path("date").asText()).isEqualTo(TO.toString());
        assertAiCounts(ai.path("daily").get(0), 1, 1, 1, 1, 0, 0, 0);
        assertAiCounts(ai.path("daily").get(1), 2, 3, 7, 1, 1, 1, 4);

        JsonNode all = summary(token, FROM, TO, "ALL").path("ai");
        assertAiCounts(all, 5, 6, 11, 3, 2, 2, 4);
        assertThat(all.path("firstRecordedAt").asText()).startsWith("1000-01-01");
    }

    @Test
    void aiStudentFilterUsesCurrentAccountRoleWhileAllRetainsItsMessages() throws Exception {
        UserEntity actor = aiStudent();
        aiRound(actor.getId(), 1, FROM.atTime(10, 0), AiMessageStatus.COMPLETED, FROM.atTime(10, 1));
        String token = token(user(UserRole.SUPERADMIN));
        assertAiCounts(summary(token, FROM, FROM, "STUDENT").path("ai"), 1, 1, 1, 1, 0, 0, 0);

        actor.setRole(UserRole.ADMIN);
        users.updateById(actor);

        JsonNode student = summary(token, FROM, FROM, "STUDENT").path("ai");
        assertAiCounts(student, 0, 0, 0, 0, 0, 0, 0);
        assertThat(student.path("daily").isEmpty()).isTrue();
        assertAiCounts(summary(token, FROM, FROM, "ALL").path("ai"), 1, 1, 1, 1, 0, 0, 0);
    }

    @Test
    void aiFirst15And30DayWindowsUseUserMessageTimeAndFullEndDay() throws Exception {
        UserEntity first = aiStudent();
        UserEntity second = aiStudent();
        LocalDateTime end15 = FROM.plusDays(14).atTime(23, 59, 59, 999_000_000);
        LocalDateTime start16 = FROM.plusDays(15).atStartOfDay();
        LocalDateTime end30 = FROM.plusDays(29).atTime(23, 59, 59, 999_000_000);
        LocalDateTime start31 = FROM.plusDays(30).atStartOfDay();
        aiRound(first.getId(), 1, end15, AiMessageStatus.COMPLETED, end15);
        aiRound(second.getId(), 1, start16, AiMessageStatus.COMPLETED, start16);
        aiRound(first.getId(), 2, end30, AiMessageStatus.CANCELLED, end30);
        aiRound(second.getId(), 2, start31, AiMessageStatus.COMPLETED, start31);
        String token = token(user(UserRole.SUPERADMIN));

        assertAiCounts(summary(token, FROM, FROM.plusDays(14), "STUDENT").path("ai"), 1, 1, 1, 1, 0, 0, 0);
        assertAiCounts(summary(token, FROM, FROM.plusDays(29), "STUDENT").path("ai"), 2, 3, 3, 2, 1, 0, 0);
    }

    @Test
    void aiRepliesMustMatchBothRequestAndRunToCompleteARound() throws Exception {
        UserEntity actor = aiStudent();
        AiMessageEntity message = aiRound(actor.getId(), 1, FROM.atTime(10, 0), null, null);
        aiMessage(actor.getId(), 1, AiMessageRole.ASSISTANT, AiMessageStatus.COMPLETED,
                UUID.randomUUID().toString(), message.getRequestId(), FROM.atTime(10, 1));
        aiMessage(actor.getId(), 1, AiMessageRole.ASSISTANT, AiMessageStatus.COMPLETED,
                message.getRunId(), UUID.randomUUID().toString(), FROM.atTime(10, 2));
        String token = token(user(UserRole.SUPERADMIN));

        assertAiCounts(summary(token, FROM, FROM, "STUDENT").path("ai"), 1, 1, 1, 0, 0, 0, 1);
    }

    private void assertAiCounts(JsonNode ai, long users, long sessions, long rounds,
                                long completed, long cancelled, long failed, long unfinished) {
        assertThat(ai.path("userCount").asLong()).isEqualTo(users);
        assertThat(ai.path("sessionCount").asLong()).isEqualTo(sessions);
        assertThat(ai.path("roundCount").asLong()).isEqualTo(rounds);
        assertThat(ai.path("completedRoundCount").asLong()).isEqualTo(completed);
        assertThat(ai.path("cancelledRoundCount").asLong()).isEqualTo(cancelled);
        assertThat(ai.path("failedRoundCount").asLong()).isEqualTo(failed);
        assertThat(ai.path("unfinishedRoundCount").asLong()).isEqualTo(unfinished);
        assertThat(completed + cancelled + failed + unfinished).isEqualTo(rounds);
    }

    private UserEntity aiStudent() {
        UserEntity user = user(UserRole.NORMAL);
        user.setStudentId("activity-ai-" + UUID.randomUUID().toString().substring(0, 8));
        users.updateById(user);
        return user;
    }

    private AiMessageEntity aiRound(long userId, long epoch, LocalDateTime createdAt,
                                    AiMessageStatus replyStatus, LocalDateTime replyCreatedAt) {
        String runId = UUID.randomUUID().toString();
        String requestId = UUID.randomUUID().toString();
        AiMessageEntity message = aiMessage(userId, epoch, AiMessageRole.USER, AiMessageStatus.COMPLETED,
                runId, requestId, createdAt);
        if (replyStatus != null) {
            aiMessage(userId, epoch, AiMessageRole.ASSISTANT, replyStatus, runId, requestId, replyCreatedAt);
        }
        return message;
    }

    private AiMessageEntity aiMessage(long userId, long epoch, AiMessageRole role, AiMessageStatus status,
                                     String runId, String requestId, LocalDateTime createdAt) {
        AiMessageEntity message = new AiMessageEntity();
        message.setUserId(userId);
        message.setEpoch(epoch);
        message.setRole(role);
        message.setStatus(status);
        message.setRunId(runId);
        message.setRequestId(requestId);
        message.setContent("activity-statistics-test");
        message.setAttachmentIds("[]");
        message.setCreatedAt(createdAt);
        message.setUpdatedAt(createdAt);
        aiMessages.insert(message);
        return message;
    }

    private Fixture fixture() {
        UserEntity first = user(UserRole.NORMAL);
        UserEntity second = user(UserRole.NORMAL);
        UserEntity admin = user(UserRole.ADMIN);
        UserEntity noIdentity = user(UserRole.NORMAL);
        event(first, "LOGIN", "MOCK", LocalDate.of(1000, 1, 1).atStartOfDay(), UserRole.NORMAL, true);
        event(admin, "LOGIN", "SSO", LocalDate.of(1000, 1, 2).atStartOfDay(), UserRole.ADMIN, true);
        event(first, "LOGIN", "SSO", LocalDate.of(1001, 1, 1).atStartOfDay(), UserRole.NORMAL, true);
        event(first, "VISIT", "WEB", FROM.atStartOfDay(), UserRole.NORMAL, true);
        event(first, "VISIT", "WEB", TO.atTime(23, 59, 59, 999_000_000), UserRole.NORMAL, true);
        event(first, "LOGIN", "SSO", FROM.atTime(9, 0), UserRole.NORMAL, true);
        event(first, "LOGIN", "SSO", TO.atTime(10, 0), UserRole.NORMAL, true);
        event(second, "VISIT", "WEB", TO.atTime(12, 0), UserRole.NORMAL, true);
        event(second, "LOGIN", "SSO", TO.atTime(11, 0), UserRole.NORMAL, true);
        event(second, "VISIT", "WEB", TO.plusDays(1).atStartOfDay(), UserRole.NORMAL, true);
        event(first, "LOGIN", "MOCK", FROM.atTime(12, 0), UserRole.NORMAL, true);
        event(first, "VISIT", "SSO", FROM.atTime(13, 0), UserRole.NORMAL, true);
        event(first, "LOGIN", "WEB", FROM.atTime(14, 0), UserRole.NORMAL, true);
        event(first, "OTHER", "WEB", FROM.atTime(15, 0), UserRole.NORMAL, true);
        event(admin, "LOGIN", "SSO", FROM.atTime(10, 0), UserRole.ADMIN, true);
        event(admin, "VISIT", "WEB", TO.atTime(9, 0), UserRole.ADMIN, true);
        event(noIdentity, "LOGIN", "SSO", FROM.atTime(11, 0), UserRole.NORMAL, false);
        event(noIdentity, "VISIT", "WEB", TO.atTime(10, 0), UserRole.NORMAL, false);
        return new Fixture(first);
    }

    private JsonNode summary(String token, LocalDate from, LocalDate to, String cohort) throws Exception {
        return response(mvc.perform(get("/admin/activity/summary").header("Fusion-Token", token)
                        .param("from", from.toString()).param("to", to.toString()).param("cohort", cohort))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "private, no-store"))
                .andReturn());
    }

    private JsonNode events(String token, LocalDate from, LocalDate to, String cohort,
                            String eventType, int page, int size) throws Exception {
        var request = get("/admin/activity/events").header("Fusion-Token", token)
                .param("from", from.toString()).param("to", to.toString()).param("cohort", cohort)
                .param("page", Integer.toString(page)).param("size", Integer.toString(size));
        if (eventType != null) request.param("eventType", eventType);
        return response(mvc.perform(request).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store")).andReturn());
    }

    private JsonNode response(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private String token(UserEntity user) {
        return StpUtil.getStpLogic().createLoginSession(user.getId());
    }

    private UserEntity user(UserRole role) {
        UserEntity user = new UserEntity();
        user.setUsername("activity-query-" + UUID.randomUUID().toString().substring(0, 8));
        user.setRole(role);
        user.setStatus(UserStatus.NORMAL);
        users.save(user);
        actors.add(user.getId());
        return user;
    }

    private long event(UserEntity user, String type, String source, LocalDateTime createdAt,
                       UserRole roleSnapshot, boolean identitySnapshot) {
        UserActivityLogEntity event = new UserActivityLogEntity();
        event.setEventId(UUID.randomUUID().toString());
        event.setEventType(type);
        event.setUserId(user.getId());
        event.setUserRole(roleSnapshot);
        event.setHasSchoolIdentity(identitySnapshot);
        event.setSource(source);
        event.setCreatedAt(createdAt);
        activityMapper.insertEvent(event);
        return event.getId();
    }

    private record Fixture(UserEntity first) {
    }
}
