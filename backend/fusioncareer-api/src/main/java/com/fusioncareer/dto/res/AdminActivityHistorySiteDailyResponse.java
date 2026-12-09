package com.fusioncareer.dto.res;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record AdminActivityHistorySiteDailyResponse(
        LocalDate date,
        long requestCount,
        LocalDateTime from,
        LocalDateTime to) {
}
