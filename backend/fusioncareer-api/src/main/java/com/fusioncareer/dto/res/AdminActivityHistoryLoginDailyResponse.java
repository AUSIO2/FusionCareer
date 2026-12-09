package com.fusioncareer.dto.res;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record AdminActivityHistoryLoginDailyResponse(
        LocalDate date,
        Long loginUserCount,
        String coverageStatus,
        LocalDateTime capturedAt) {
}
