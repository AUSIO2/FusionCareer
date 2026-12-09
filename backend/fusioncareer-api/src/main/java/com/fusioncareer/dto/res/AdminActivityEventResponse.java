package com.fusioncareer.dto.res;

import com.fusioncareer.enums.UserRole;

import java.time.LocalDateTime;

public record AdminActivityEventResponse(
        String id,
        String userId,
        String eventType,
        UserRole userRole,
        Boolean hasSchoolIdentity,
        String source,
        LocalDateTime createdAt) {
}
