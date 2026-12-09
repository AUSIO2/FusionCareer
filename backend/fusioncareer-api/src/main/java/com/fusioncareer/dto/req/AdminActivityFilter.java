package com.fusioncareer.dto.req;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
public class AdminActivityFilter {
    private final LocalDate from;
    private final LocalDate to;
    private final String cohort;
    private final boolean studentOnly;
    private final LocalDateTime fromInclusive;
    private final LocalDateTime toExclusive;
    private final String eventType;
}
