package com.fusioncareer.dto.res;

public record AdminActivityAiCounts(
        long userCount,
        long sessionCount,
        long roundCount,
        long completedRoundCount,
        long cancelledRoundCount,
        long failedRoundCount,
        long unfinishedRoundCount) {
}
