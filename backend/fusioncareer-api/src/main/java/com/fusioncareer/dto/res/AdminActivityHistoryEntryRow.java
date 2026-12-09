package com.fusioncareer.dto.res;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Internal query projection; source windows are retained while building the response. */
public record AdminActivityHistoryEntryRow(
        LocalDate date,
        long requestCount,
        LocalDateTime observedFrom,
        LocalDateTime observedTo) {
}
