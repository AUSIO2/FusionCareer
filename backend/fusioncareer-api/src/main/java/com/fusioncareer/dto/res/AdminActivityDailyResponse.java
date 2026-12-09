package com.fusioncareer.dto.res;

import java.time.LocalDate;

public record AdminActivityDailyResponse(
        LocalDate date,
        long visitCount,
        long visitorCount,
        long loginCount,
        long loginUserCount) {
}
