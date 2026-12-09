package com.fusioncareer.dto.res;

import java.time.LocalDateTime;
import java.util.List;

public record AdminActivityAiResponse(
        long userCount,
        long sessionCount,
        long roundCount,
        long completedRoundCount,
        long cancelledRoundCount,
        long failedRoundCount,
        long unfinishedRoundCount,
        LocalDateTime firstRecordedAt,
        List<AdminActivityAiDailyResponse> daily) {
}
