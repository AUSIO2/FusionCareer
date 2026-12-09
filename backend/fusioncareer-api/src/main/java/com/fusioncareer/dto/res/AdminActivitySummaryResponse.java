package com.fusioncareer.dto.res;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record AdminActivitySummaryResponse(
        LocalDate from,
        LocalDate to,
        String cohort,
        long visitCount,
        long visitorCount,
        long loginCount,
        long loginUserCount,
        LocalDateTime firstRecordedAt,
        List<AdminActivityDailyResponse> daily,
        AdminActivityAiResponse ai,
        AdminActivityHistoryResponse history) {
}
