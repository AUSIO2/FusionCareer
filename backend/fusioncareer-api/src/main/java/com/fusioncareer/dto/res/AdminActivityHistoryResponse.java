package com.fusioncareer.dto.res;

import java.time.LocalDateTime;
import java.util.List;

public record AdminActivityHistoryResponse(
        LocalDateTime collectionStartedAt,
        boolean loginDetailsRecovered,
        AdminActivityHistorySiteEntryResponse siteEntry,
        List<AdminActivityHistoryLoginSnapshotResponse> loginSnapshots,
        List<AdminActivityHistoryLoginDailyResponse> loginDailySnapshots) {
}
