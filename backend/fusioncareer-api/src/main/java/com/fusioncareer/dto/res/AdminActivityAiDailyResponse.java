package com.fusioncareer.dto.res;

import java.time.LocalDate;

public record AdminActivityAiDailyResponse(
        LocalDate date,
        long userCount,
        long sessionCount,
        long roundCount,
        long completedRoundCount,
        long cancelledRoundCount,
        long failedRoundCount,
        long unfinishedRoundCount) {
}
