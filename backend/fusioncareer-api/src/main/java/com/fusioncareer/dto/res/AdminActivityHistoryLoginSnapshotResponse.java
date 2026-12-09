package com.fusioncareer.dto.res;

import java.time.LocalDateTime;

public record AdminActivityHistoryLoginSnapshotResponse(
        String cohort,
        LocalDateTime from,
        LocalDateTime to,
        Long loginCount,
        Long loginUserCount,
        String coverageStatus,
        LocalDateTime capturedAt) {
}
