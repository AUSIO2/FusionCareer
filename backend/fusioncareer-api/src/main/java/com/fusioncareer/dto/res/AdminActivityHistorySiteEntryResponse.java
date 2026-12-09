package com.fusioncareer.dto.res;

import java.time.LocalDateTime;
import java.util.List;

public record AdminActivityHistorySiteEntryResponse(
        long requestCount,
        LocalDateTime from,
        LocalDateTime to,
        List<AdminActivityHistorySiteDailyResponse> daily) {
}
