package com.fusioncareer;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fusioncareer.entity.UserActivityLogEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.mapper.UserActivityLogMapper;
import com.fusioncareer.service.UserActivityLogService;
import com.fusioncareer.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserActivityLogIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private UserService users;
    @Autowired private UserActivityLogService activityService;
    @Autowired private UserActivityLogMapper activityMapper;

    private final List<Long> actors = new ArrayList<>();

    @AfterEach
    void cleanupOwnUsersAndEvents() {
        if (!actors.isEmpty()) {
            actors.forEach(StpUtil::logout);
            activityMapper.delete(new LambdaQueryWrapper<UserActivityLogEntity>()
                    .in(UserActivityLogEntity::getUserId, actors));
            users.removeByIds(actors);
        }
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(post("/user/activity/visit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("eventId", UUID.randomUUID().toString()))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ResultCode.USER_NOT_LOGGED_IN.getCode()));
    }

    @Test
    void repeatedVisitAndUuidCaseProduceOneEventForAuthenticatedUser() throws Exception {
        UserEntity user = user(UserRole.NORMAL, true);
        UserEntity other = user(UserRole.NORMAL, true);
        String token = token(user);
        String eventId = "f0f0ab12-1234-4abc-89de-0123456789ab";

        mvc.perform(post("/user/activity/visit").header("Fusion-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("eventId", eventId, "userId", other.getId()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        visit(token, eventId.toUpperCase(Locale.ROOT)).andExpect(status().isOk());

        assertThat(events(user)).singleElement().satisfies(event -> {
            assertThat(event.getEventId()).isEqualTo(eventId);
            assertThat(event.getEventType()).isEqualTo("VISIT");
            assertThat(event.getSource()).isEqualTo("WEB");
            assertThat(event.getUserRole()).isEqualTo(UserRole.NORMAL);
            assertThat(event.getHasSchoolIdentity()).isTrue();
            assertThat(event.getCreatedAt()).isNotNull();
        });
        assertThat(events(other)).isEmpty();
    }

    @Test
    void differentUsersCanReuseTheSameEventId() throws Exception {
        UserEntity first = user(UserRole.NORMAL, true);
        UserEntity second = user(UserRole.NORMAL, true);
        String eventId = UUID.randomUUID().toString();

        visit(token(first), eventId).andExpect(status().isOk());
        visit(token(second), eventId).andExpect(status().isOk());

        assertThat(events(first)).hasSize(1);
        assertThat(events(second)).hasSize(1);
    }

    @Test
    void retryPreservesOriginalRoleIdentityAndTimeWhileNextVisitUsesCurrentSnapshot() throws Exception {
        UserEntity user = user(UserRole.NORMAL, true);
        String token = token(user);
        String firstEventId = UUID.randomUUID().toString();
        visit(token, firstEventId).andExpect(status().isOk());
        UserActivityLogEntity original = events(user).get(0);

        user.setRole(UserRole.ADMIN);
        user.setStudentId(" ");
        users.updateById(user);
        visit(token, firstEventId).andExpect(status().isOk());
        visit(token, UUID.randomUUID().toString()).andExpect(status().isOk());

        List<UserActivityLogEntity> recorded = events(user);
        assertThat(recorded).hasSize(2);
        assertThat(recorded.get(0).getId()).isEqualTo(original.getId());
        assertThat(recorded.get(0).getCreatedAt()).isEqualTo(original.getCreatedAt());
        assertThat(recorded.get(0).getUserRole()).isEqualTo(UserRole.NORMAL);
        assertThat(recorded.get(0).getHasSchoolIdentity()).isTrue();
        assertThat(recorded.get(1).getUserRole()).isEqualTo(UserRole.ADMIN);
        assertThat(recorded.get(1).getHasSchoolIdentity()).isFalse();
    }

    @Test
    void invalidAndMissingUuidReturnValidationFailureWithoutWriting() throws Exception {
        UserEntity user = user(UserRole.NORMAL, true);
        String token = token(user);
        for (String body : List.of("null", "{}", "{\"eventId\":null}",
                "{\"eventId\":\"1-1-1-1-1\"}", "{\"eventId\":\"not-a-uuid\"}")) {
            mvc.perform(post("/user/activity/visit").header("Fusion-Token", token)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(ResultCode.VALIDATE_FAILED.getCode()));
        }
        mvc.perform(post("/user/activity/visit").header("Fusion-Token", token)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ResultCode.VALIDATE_FAILED.getCode()));
        assertThat(events(user)).isEmpty();
    }

    @Test
    void disabledAccountCannotRecordVisitWithExistingToken() throws Exception {
        UserEntity user = user(UserRole.NORMAL, true);
        String token = token(user);
        user.setStatus(UserStatus.DISABLED);
        users.updateById(user);

        visit(token, UUID.randomUUID().toString()).andExpect(status().isForbidden());
        assertThat(events(user)).isEmpty();
    }

    @Test
    void loginEventsPreserveSourceAndCountEachSuccessfulLogin() {
        UserEntity user = user(UserRole.NORMAL, true);

        activityService.recordLogin(user, "SSO");
        activityService.recordLogin(user, "MOCK");

        assertThat(events(user)).hasSize(2)
                .extracting(UserActivityLogEntity::getSource).containsExactly("SSO", "MOCK");
        assertThat(events(user)).allSatisfy(event -> assertThat(event.getEventType()).isEqualTo("LOGIN"));
    }

    @Test
    void concurrentRetriesPersistOneVisit() throws Exception {
        UserEntity user = user(UserRole.NORMAL, true);
        String eventId = UUID.randomUUID().toString();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> writes = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                writes.add(pool.submit(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(error);
                    }
                    activityService.recordVisit(user.getId(), eventId);
                }));
            }
            start.countDown();
            for (Future<?> write : writes) {
                write.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }
        assertThat(events(user)).hasSize(1);
    }

    private ResultActions visit(String token, String eventId) throws Exception {
        return mvc.perform(post("/user/activity/visit").header("Fusion-Token", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("eventId", eventId))));
    }

    private String token(UserEntity user) {
        return StpUtil.getStpLogic().createLoginSession(user.getId());
    }

    private List<UserActivityLogEntity> events(UserEntity user) {
        return activityMapper.selectList(new LambdaQueryWrapper<UserActivityLogEntity>()
                .eq(UserActivityLogEntity::getUserId, user.getId())
                .orderByAsc(UserActivityLogEntity::getId));
    }

    private UserEntity user(UserRole role, boolean schoolIdentity) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UserEntity user = new UserEntity();
        user.setUsername("activity-integration-" + suffix);
        user.setStudentId(schoolIdentity ? "activity-" + suffix : null);
        user.setRole(role);
        user.setStatus(UserStatus.NORMAL);
        users.save(user);
        actors.add(user.getId());
        return user;
    }
}
