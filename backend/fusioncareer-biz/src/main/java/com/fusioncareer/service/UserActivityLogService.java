package com.fusioncareer.service;

import com.fusioncareer.entity.UserActivityLogEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.UserActivityLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserActivityLogService {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final UserActivityLogMapper activityMapper;
    private final UserService userService;

    /** Login accounting must not prevent an otherwise successful login. */
    public void recordLogin(UserEntity user, String source) {
        try {
            requireActiveUser(user);
            if (!"SSO".equals(source) && !"MOCK".equals(source)) {
                throw ServiceException.of(ResultCode.VALIDATE_FAILED, "登录事件来源无效");
            }
            activityMapper.insertEvent(event(user, "LOGIN", UUID.randomUUID().toString(), source));
        } catch (RuntimeException error) {
            log.warn("Login activity recording failed: {}", error.getClass().getSimpleName());
        }
    }

    public void recordVisit(long userId, String eventId) {
        String canonicalEventId = canonicalEventId(eventId);
        if (userId <= 0) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "用户账号不可用");
        }
        UserEntity user = userService.getById(userId);
        requireActiveUser(user);
        activityMapper.insertEvent(event(user, "VISIT", canonicalEventId, "WEB"));
    }

    private String canonicalEventId(String value) {
        if (value == null || value.length() != 36) {
            throw invalidEventId();
        }
        try {
            String canonical = UUID.fromString(value).toString();
            if (!canonical.equalsIgnoreCase(value)) {
                throw invalidEventId();
            }
            return canonical;
        } catch (IllegalArgumentException error) {
            throw invalidEventId();
        }
    }

    private ServiceException invalidEventId() {
        return ServiceException.of(ResultCode.VALIDATE_FAILED, "eventId 必须是标准 UUID");
    }

    private void requireActiveUser(UserEntity user) {
        if (user == null || user.getId() == null || user.getId() <= 0
                || user.getStatus() != UserStatus.NORMAL || user.getRole() == null) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "用户账号不可用");
        }
    }

    private UserActivityLogEntity event(UserEntity user, String eventType, String eventId, String source) {
        UserActivityLogEntity event = new UserActivityLogEntity();
        event.setEventId(eventId);
        event.setEventType(eventType);
        event.setUserId(user.getId());
        event.setUserRole(user.getRole());
        event.setHasSchoolIdentity(user.getStudentId() != null && !user.getStudentId().isBlank());
        event.setSource(source);
        event.setCreatedAt(LocalDateTime.now(SHANGHAI));
        return event;
    }
}
