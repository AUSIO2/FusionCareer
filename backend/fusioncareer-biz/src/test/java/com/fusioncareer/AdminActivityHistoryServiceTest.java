package com.fusioncareer;

import com.fusioncareer.dto.req.AdminActivityFilter;
import com.fusioncareer.dto.res.AdminActivityHistoryEntryRow;
import com.fusioncareer.dto.res.AdminActivityHistoryLoginDailyResponse;
import com.fusioncareer.dto.res.AdminActivityHistoryLoginSnapshotResponse;
import com.fusioncareer.dto.res.AdminActivityHistoryResponse;
import com.fusioncareer.mapper.AdminActivityHistoryMapper;
import com.fusioncareer.service.AdminActivityHistoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminActivityHistoryServiceTest {

    @Mock private AdminActivityHistoryMapper mapper;
    private AdminActivityHistoryService service;

    @BeforeEach
    void prepare() {
        service = new AdminActivityHistoryService(mapper, "2026-11-24T20:38:25.906");
    }

    @Test
    void noEvidenceReturnsNullSiteEntryAndEmptySnapshotLists() {
        AdminActivityHistoryResponse result = service.summary(filter("STUDENT"));

        assertThat(result.collectionStartedAt()).isEqualTo(LocalDateTime.of(2026, 11, 24, 20, 38, 25, 906_000_000));
        assertThat(result.loginDetailsRecovered()).isFalse();
        assertThat(result.siteEntry()).isNull();
        assertThat(result.loginSnapshots()).isEmpty();
        assertThat(result.loginDailySnapshots()).isEmpty();
    }

    @Test
    void siteEntriesSumOnlyReturnedDaysAndKeepTheirActualObservationBounds() {
        LocalDate first = LocalDate.of(2026, 10, 18);
        LocalDate last = LocalDate.of(2026, 11, 24);
        LocalDateTime observedFrom = first.atTime(23, 19, 10);
        LocalDateTime observedTo = last.atTime(20, 38, 25);
        when(mapper.selectSiteEntries(any())).thenReturn(List.of(
                new AdminActivityHistoryEntryRow(first, 12, observedFrom, first.plusDays(1).atStartOfDay()),
                new AdminActivityHistoryEntryRow(last, 18, last.atStartOfDay(), observedTo)));

        AdminActivityHistoryResponse result = service.summary(new AdminActivityFilter(
                first, last, "ALL", false, first.atStartOfDay(), last.plusDays(1).atStartOfDay(), null));

        assertThat(result.siteEntry().requestCount()).isEqualTo(30);
        assertThat(result.siteEntry().from()).isEqualTo(observedFrom);
        assertThat(result.siteEntry().to()).isEqualTo(observedTo);
        assertThat(result.siteEntry().daily()).extracting(row -> row.date()).containsExactly(first, last);
        assertThat(result.siteEntry().daily()).extracting(row -> row.requestCount()).containsExactly(12L, 18L);
        assertThat(result.siteEntry().daily().get(0).from()).isEqualTo(LocalDateTime.of(2026, 10, 18, 23, 19, 10));
        assertThat(result.siteEntry().daily().get(0).to()).isEqualTo(LocalDateTime.of(2026, 10, 19, 0, 0));
        assertThat(result.siteEntry().daily().get(1).from()).isEqualTo(LocalDateTime.of(2026, 11, 24, 0, 0));
        assertThat(result.siteEntry().daily().get(1).to()).isEqualTo(LocalDateTime.of(2026, 11, 24, 20, 38, 25));
    }

    @Test
    void snapshotWindowsNullableCountsAndCaptureTimesRemainUnchanged() {
        LocalDateTime start = LocalDateTime.of(2026, 10, 16, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 11, 24, 11, 36, 29, 297_000_000);
        AdminActivityHistoryLoginSnapshotResponse unknownUsers = new AdminActivityHistoryLoginSnapshotResponse(
                "ALL", start, end, 261L, null, "PARTIAL", end);
        AdminActivityHistoryLoginSnapshotResponse unknownLogins = new AdminActivityHistoryLoginSnapshotResponse(
                "ALL", start, start.plusDays(15), null, 98L, "PARTIAL", end);
        AdminActivityHistoryLoginDailyResponse day = new AdminActivityHistoryLoginDailyResponse(
                start.toLocalDate(), null, "PARTIAL", end);
        when(mapper.selectLoginSnapshots(any())).thenReturn(List.of(unknownUsers, unknownLogins));
        when(mapper.selectLoginDailySnapshots(any())).thenReturn(List.of(day));

        AdminActivityHistoryResponse result = service.summary(filter("ALL"));

        assertThat(result.loginSnapshots()).containsExactly(unknownUsers, unknownLogins);
        assertThat(result.loginSnapshots().get(0).loginUserCount()).isNull();
        assertThat(result.loginSnapshots().get(1).loginCount()).isNull();
        assertThat(result.loginSnapshots().get(0).from()).isEqualTo(start);
        assertThat(result.loginSnapshots().get(0).to()).isEqualTo(end);
        assertThat(result.loginDailySnapshots()).containsExactly(day);
        assertThat(result.loginDailySnapshots().get(0).loginUserCount()).isNull();
        assertThat(result.loginSnapshots()).allSatisfy(row -> assertThat(row.coverageStatus()).isEqualTo("PARTIAL"));
        assertThat(result.loginDailySnapshots().get(0).coverageStatus()).isEqualTo("PARTIAL");
    }

    @Test
    void configuredCollectionStartCanBeOverriddenWithoutChangingEvidence() {
        AdminActivityHistoryService overridden = new AdminActivityHistoryService(mapper, "2027-01-02T03:04:05.006");

        assertThat(overridden.summary(filter("ALL")).collectionStartedAt())
                .isEqualTo(LocalDateTime.of(2027, 1, 2, 3, 4, 5, 6_000_000));
    }

    private AdminActivityFilter filter(String cohort) {
        LocalDate day = LocalDate.of(2026, 10, 19);
        return new AdminActivityFilter(day, day, cohort, "STUDENT".equals(cohort),
                day.atStartOfDay(), day.plusDays(1).atStartOfDay(), null);
    }
}
