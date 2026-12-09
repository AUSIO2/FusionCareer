package com.fusioncareer.dto.res;

public record AdminActivityCounts(
        long visitCount,
        long visitorCount,
        long loginCount,
        long loginUserCount) {
}
