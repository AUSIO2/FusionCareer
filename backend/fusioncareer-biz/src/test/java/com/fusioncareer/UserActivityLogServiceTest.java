package com.fusioncareer;

import com.fusioncareer.entity.UserActivityLogEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.UserActivityLogMapper;
import com.fusioncareer.service.UserActivityLogService;
import com.fusioncareer.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserActivityLogServiceTest {

    @Mock private UserActivityLogMapper mapper;
    @Mock private UserService users;
    private UserActivityLogService service;

    @BeforeEach
    void createService() {
        service = new UserActivityLogService(mapper, users);
    }

    @Test
    void recordLoginUsesProvidedSnapshotAndDistinctEventsWithoutUserLookup() {
        UserEntity user = user(UserRole.NORMAL, "school-identity");

        service.recordLogin(user, "SSO");
        service.recordLogin(user, "SSO");

        ArgumentCaptor<UserActivityLogEntity> events = ArgumentCaptor.forClass(UserActivityLogEntity.class);
        verify(mapper, times(2)).insertEvent(events.capture());
        assertThat(events.getAllValues()).allSatisfy(event -> {
            assertThat(event.getUserId()).isEqualTo(user.getId());
            assertThat(event.getEventType()).isEqualTo("LOGIN");
            assertThat(event.getSource()).isEqualTo("SSO");
            assertThat(event.getUserRole()).isEqualTo(UserRole.NORMAL);
            assertThat(event.getHasSchoolIdentity()).isTrue();
            assertThat(UUID.fromString(event.getEventId()).toString()).isEqualTo(event.getEventId());
        });
        assertThat(events.getAllValues().get(0).getEventId())
                .isNotEqualTo(events.getAllValues().get(1).getEventId());
        verifyNoInteractions(users);
    }

    @Test
    void mockLoginRetainsItsSource() {
        service.recordLogin(user(UserRole.ADMIN, null), "MOCK");

        ArgumentCaptor<UserActivityLogEntity> event = ArgumentCaptor.forClass(UserActivityLogEntity.class);
        verify(mapper).insertEvent(event.capture());
        assertThat(event.getValue().getSource()).isEqualTo("MOCK");
        assertThat(event.getValue().getUserRole()).isEqualTo(UserRole.ADMIN);
        assertThat(event.getValue().getHasSchoolIdentity()).isFalse();
        verifyNoInteractions(users);
    }

    @Test
    void loginStorageFailureDoesNotInterruptLogin() {
        when(mapper.insertEvent(any())).thenThrow(new DataAccessResourceFailureException("storage unavailable"));

        assertThatCode(() -> service.recordLogin(user(UserRole.NORMAL, "school"), "SSO"))
                .doesNotThrowAnyException();
        verifyNoInteractions(users);
    }

    @Test
    void visitNormalizesUuidAndUsesServerUserSnapshot() {
        UserEntity user = user(UserRole.SUPERADMIN, "  ");
        when(users.getById(7L)).thenReturn(user);
        String eventId = "f0f0ab12-1234-4abc-89de-0123456789ab";

        service.recordVisit(7L, eventId.toUpperCase(Locale.ROOT));

        ArgumentCaptor<UserActivityLogEntity> event = ArgumentCaptor.forClass(UserActivityLogEntity.class);
        verify(mapper).insertEvent(event.capture());
        assertThat(event.getValue().getEventId()).isEqualTo(eventId);
        assertThat(event.getValue().getUserId()).isEqualTo(7L);
        assertThat(event.getValue().getEventType()).isEqualTo("VISIT");
        assertThat(event.getValue().getSource()).isEqualTo("WEB");
        assertThat(event.getValue().getUserRole()).isEqualTo(UserRole.SUPERADMIN);
        assertThat(event.getValue().getHasSchoolIdentity()).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "1-1-1-1-1", "not-a-uuid",
            "f0f0ab1212344abc89de0123456789ab",
            " f0f0ab12-1234-4abc-89de-0123456789ab",
            "g0f0ab12-1234-4abc-89de-0123456789ab"})
    void invalidUuidIsRejectedBeforeAnyDatabaseCall(String eventId) {
        assertThatThrownBy(() -> service.recordVisit(7L, eventId))
                .isInstanceOfSatisfying(ServiceException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ResultCode.VALIDATE_FAILED.getCode()));
        verifyNoInteractions(users, mapper);
    }

    @Test
    void disabledAccountIsRejected() {
        UserEntity user = user(UserRole.NORMAL, "school");
        user.setStatus(UserStatus.DISABLED);
        when(users.getById(7L)).thenReturn(user);

        assertThatThrownBy(() -> service.recordVisit(7L, UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(ServiceException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ResultCode.FORBIDDEN.getCode()));
        verifyNoInteractions(mapper);
    }

    @Test
    void missingAccountIsRejected() {
        when(users.getById(7L)).thenReturn(null);

        assertThatThrownBy(() -> service.recordVisit(7L, UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(ServiceException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ResultCode.FORBIDDEN.getCode()));
        verifyNoInteractions(mapper);
    }

    @Test
    void visitStorageFailurePropagatesForRetry() {
        when(users.getById(7L)).thenReturn(user(UserRole.NORMAL, "school"));
        RuntimeException failure = new DataAccessResourceFailureException("storage unavailable");
        when(mapper.insertEvent(any())).thenThrow(failure);

        assertThatThrownBy(() -> service.recordVisit(7L, UUID.randomUUID().toString())).isSameAs(failure);
    }

    @Test
    void eventTimeUsesShanghaiWhenJvmDefaultIsUtc() {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            ZoneId shanghai = ZoneId.of("Asia/Shanghai");
            LocalDateTime before = LocalDateTime.now(shanghai);

            service.recordLogin(user(UserRole.NORMAL, "school"), "SSO");

            LocalDateTime after = LocalDateTime.now(shanghai);
            ArgumentCaptor<UserActivityLogEntity> event = ArgumentCaptor.forClass(UserActivityLogEntity.class);
            verify(mapper).insertEvent(event.capture());
            assertThat(event.getValue().getCreatedAt()).isBetween(before, after);
        } finally {
            TimeZone.setDefault(original);
        }
    }

    private UserEntity user(UserRole role, String schoolIdentity) {
        UserEntity user = new UserEntity();
        user.setId(7L);
        user.setUsername("activity-unit-test");
        user.setRole(role);
        user.setStatus(UserStatus.NORMAL);
        user.setStudentId(schoolIdentity);
        return user;
    }
}
