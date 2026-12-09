package com.fusioncareer;

import com.fusioncareer.common.PageResult;
import com.fusioncareer.dto.req.AdminActivityFilter;
import com.fusioncareer.dto.res.AdminActivityAiCounts;
import com.fusioncareer.dto.res.AdminActivityAiDailyResponse;
import com.fusioncareer.dto.res.AdminActivityCounts;
import com.fusioncareer.dto.res.AdminActivityDailyResponse;
import com.fusioncareer.dto.res.AdminActivityEventResponse;
import com.fusioncareer.dto.res.AdminActivityHistoryLoginSnapshotResponse;
import com.fusioncareer.dto.res.AdminActivityHistoryResponse;
import com.fusioncareer.dto.res.AdminActivityHistorySiteEntryResponse;
import com.fusioncareer.dto.res.AdminActivitySummaryResponse;
import com.fusioncareer.entity.UserActivityLogEntity;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.AdminActivityMapper;
import com.fusioncareer.service.AdminActivityService;
import com.fusioncareer.service.AdminActivityHistoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminActivityServiceTest {

    @Mock private AdminActivityMapper mapper;
    @Mock private AdminActivityHistoryService historyService;
    private AdminActivityService service;

    @BeforeEach
    void prepare() {
        service = new AdminActivityService(mapper, historyService);
    }

    @Test
    void summaryUsesWholeWindowDistinctCountsAndIncludesTheWholeFutureEndDate() {
        LocalDate from = LocalDate.of(2090, 10, 16);
        LocalDate to = from.plusDays(1);
        when(mapper.selectCounts(any())).thenReturn(new AdminActivityCounts(4, 1, 3, 1));
        when(mapper.selectFirstRecordedAt(any())).thenReturn(from.minusDays(100).atStartOfDay());
        when(mapper.selectDaily(any())).thenReturn(List.of(
                new AdminActivityDailyResponse(from, 2, 1, 1, 1),
                new AdminActivityDailyResponse(to, 2, 1, 2, 1)));
        stubEmptyAi();

        AdminActivitySummaryResponse result = service.summary(from, to, "STUDENT");

        assertThat(result.visitorCount()).isEqualTo(1);
        assertThat(result.loginUserCount()).isEqualTo(1);
        assertThat(result.daily()).extracting(AdminActivityDailyResponse::visitorCount).containsExactly(1L, 1L);
        assertThat(result.firstRecordedAt()).isEqualTo(from.minusDays(100).atStartOfDay());
        ArgumentCaptor<AdminActivityFilter> filter = ArgumentCaptor.forClass(AdminActivityFilter.class);
        verify(mapper).selectCounts(filter.capture());
        assertThat(filter.getValue().getFromInclusive()).isEqualTo(from.atStartOfDay());
        assertThat(filter.getValue().getToExclusive()).isEqualTo(to.plusDays(1).atStartOfDay());
        assertThat(filter.getValue().isStudentOnly()).isTrue();
    }

    @Test
    void defaultsToShanghaiLastSevenDaysAndReturnsEmptyCounts() {
        when(mapper.selectCounts(any())).thenReturn(new AdminActivityCounts(0, 0, 0, 0));
        when(mapper.selectDaily(any())).thenReturn(List.of());
        stubEmptyAi();
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            LocalDate before = LocalDate.now(ZoneId.of("Asia/Shanghai"));
            AdminActivitySummaryResponse result = service.summary(null, null, null);
            LocalDate after = LocalDate.now(ZoneId.of("Asia/Shanghai"));

            assertThat(result.to()).isBetween(before, after);
            assertThat(result.from()).isEqualTo(result.to().minusDays(6));
            assertThat(result.cohort()).isEqualTo("STUDENT");
            assertThat(result.visitCount()).isZero();
            assertThat(result.visitorCount()).isZero();
            assertThat(result.loginCount()).isZero();
            assertThat(result.loginUserCount()).isZero();
            assertThat(result.firstRecordedAt()).isNull();
            assertThat(result.daily()).isEmpty();
            assertThat(result.ai().roundCount()).isZero();
            assertThat(result.ai().userCount()).isZero();
            assertThat(result.ai().sessionCount()).isZero();
            assertThat(result.ai().completedRoundCount()).isZero();
            assertThat(result.ai().cancelledRoundCount()).isZero();
            assertThat(result.ai().failedRoundCount()).isZero();
            assertThat(result.ai().unfinishedRoundCount()).isZero();
            assertThat(result.ai().firstRecordedAt()).isNull();
            assertThat(result.ai().daily()).isEmpty();
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    void exactly366InclusiveDaysAreAccepted() {
        when(mapper.selectCounts(any())).thenReturn(new AdminActivityCounts(0, 0, 0, 0));
        when(mapper.selectDaily(any())).thenReturn(List.of());
        stubEmptyAi();

        AdminActivitySummaryResponse result = service.summary(
                LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31), "ALL");

        assertThat(result.cohort()).isEqualTo("ALL");
        ArgumentCaptor<AdminActivityFilter> filter = ArgumentCaptor.forClass(AdminActivityFilter.class);
        verify(mapper).selectCounts(filter.capture());
        assertThat(filter.getValue().isStudentOnly()).isFalse();
    }

    @Test
    void invalidFiltersAreRejectedBeforeQueries() {
        LocalDate date = LocalDate.of(2026, 11, 24);
        invalid(() -> service.summary(date, date.minusDays(1), "STUDENT"));
        invalid(() -> service.summary(date, date.plusDays(366), "STUDENT"));
        invalid(() -> service.summary(date, date, "student"));
        invalid(() -> service.summary(date, date, ""));
        invalid(() -> service.summary(LocalDate.of(999, 1, 1), date, "ALL"));
        invalid(() -> service.summary(null, LocalDate.MAX, "ALL"));
        invalid(() -> service.events(date, date, "ALL", "MOCK", 1, 20));
        invalid(() -> service.events(date, date, "ALL", "", 1, 20));
        invalid(() -> service.events(date, date, "ALL", null, 0, 20));
        invalid(() -> service.events(date, date, "ALL", null, 1, 0));
        invalid(() -> service.events(date, date, "ALL", null, 1, 101));
        verifyNoInteractions(mapper, historyService);
    }

    @Test
    void aiTotalsAreIndependentOfActivityDatesAndDailyDistinctSums() {
        LocalDate from = LocalDate.of(2090, 10, 16);
        LocalDate to = from.plusDays(1);
        when(mapper.selectCounts(any())).thenReturn(new AdminActivityCounts(0, 0, 0, 0));
        when(mapper.selectDaily(any())).thenReturn(List.of());
        when(mapper.selectAiCounts(any())).thenReturn(new AdminActivityAiCounts(2, 3, 8, 2, 1, 1, 4));
        when(mapper.selectAiFirstRecordedAt(any())).thenReturn(from.minusYears(1).atStartOfDay());
        when(mapper.selectAiDaily(any())).thenReturn(List.of(
                new AdminActivityAiDailyResponse(from, 1, 1, 1, 1, 0, 0, 0),
                new AdminActivityAiDailyResponse(to, 2, 3, 7, 1, 1, 1, 4)));

        AdminActivitySummaryResponse result = service.summary(from, to, "ALL");

        assertThat(result.daily()).isEmpty();
        assertThat(result.ai().daily()).hasSize(2);
        assertThat(result.ai().userCount()).isEqualTo(2);
        assertThat(result.ai().sessionCount()).isEqualTo(3);
        assertThat(result.ai().roundCount()).isEqualTo(8);
        assertThat(result.ai().completedRoundCount()).isEqualTo(2);
        assertThat(result.ai().cancelledRoundCount()).isEqualTo(1);
        assertThat(result.ai().failedRoundCount()).isEqualTo(1);
        assertThat(result.ai().unfinishedRoundCount()).isEqualTo(4);
        assertThat(result.ai().firstRecordedAt()).isEqualTo(from.minusYears(1).atStartOfDay());
        ArgumentCaptor<AdminActivityFilter> filter = ArgumentCaptor.forClass(AdminActivityFilter.class);
        verify(mapper).selectAiCounts(filter.capture());
        assertThat(filter.getValue().isStudentOnly()).isFalse();
        assertThat(filter.getValue().getToExclusive()).isEqualTo(to.plusDays(1).atStartOfDay());
    }

    @Test
    void historicalSummariesAreReturnedSeparatelyWithoutInflatingLiveOrAiCounts() {
        LocalDate day = LocalDate.of(2026, 11, 24);
        when(mapper.selectCounts(any())).thenReturn(new AdminActivityCounts(7, 3, 5, 3));
        when(mapper.selectDaily(any())).thenReturn(List.of());
        stubEmptyAi();
        AdminActivityHistoryResponse history = new AdminActivityHistoryResponse(
                day.atTime(20, 38, 25, 906_000_000), false,
                new AdminActivityHistorySiteEntryResponse(1240, day.minusDays(37).atStartOfDay(),
                        day.atTime(11, 36), List.of()),
                List.of(new AdminActivityHistoryLoginSnapshotResponse("ALL", day.minusDays(39).atStartOfDay(),
                        day.atTime(11, 36), 261L, null, "PARTIAL", day.atTime(11, 36))), List.of());
        when(historyService.summary(any())).thenReturn(history);

        AdminActivitySummaryResponse result = service.summary(day, day, "ALL");

        assertThat(result.visitCount()).isEqualTo(7);
        assertThat(result.visitorCount()).isEqualTo(3);
        assertThat(result.loginCount()).isEqualTo(5);
        assertThat(result.loginUserCount()).isEqualTo(3);
        assertThat(result.ai().roundCount()).isZero();
        assertThat(result.history()).isSameAs(history);
        assertThat(result.history().loginSnapshots().get(0).loginUserCount()).isNull();
    }

    @Test
    void eventPagePreservesBigintIdsAsStringsAndPassesOnlyValidatedFilters() {
        LocalDate from = LocalDate.of(2026, 10, 16);
        LocalDate to = from.plusDays(29);
        UserActivityLogEntity event = new UserActivityLogEntity();
        event.setId(9_007_199_254_740_993L);
        event.setUserId(9_007_199_254_740_995L);
        event.setEventType("LOGIN");
        event.setUserRole(UserRole.NORMAL);
        event.setHasSchoolIdentity(true);
        event.setSource("SSO");
        event.setCreatedAt(to.atTime(23, 59));
        when(mapper.countEvents(any())).thenReturn(3L);
        when(mapper.selectEvents(any(), eq(2L), eq(2))).thenReturn(List.of(event));

        PageResult<AdminActivityEventResponse> page = service.events(from, to, "ALL", "LOGIN", 2, 2);

        assertThat(page.getTotal()).isEqualTo(3);
        assertThat(page.getTotalPages()).isEqualTo(2);
        assertThat(page.getList()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo("9007199254740993");
            assertThat(row.userId()).isEqualTo("9007199254740995");
            assertThat(row.userRole()).isEqualTo(UserRole.NORMAL);
        });
        ArgumentCaptor<AdminActivityFilter> filter = ArgumentCaptor.forClass(AdminActivityFilter.class);
        verify(mapper).selectEvents(filter.capture(), eq(2L), eq(2));
        assertThat(filter.getValue().getEventType()).isEqualTo("LOGIN");
        assertThat(filter.getValue().isStudentOnly()).isFalse();
        assertThat(filter.getValue().getToExclusive()).isEqualTo(from.plusDays(30).atStartOfDay());
    }

    @Test
    void outOfRangePagesReturnEmptyListWithoutOffsetOverflowOrUnneededQuery() {
        when(mapper.countEvents(any())).thenReturn(2L);

        PageResult<AdminActivityEventResponse> page = service.events(null, null, null, null, Integer.MAX_VALUE, 100);

        assertThat(page.getTotal()).isEqualTo(2);
        assertThat(page.getList()).isEmpty();
        verify(mapper, never()).selectEvents(any(), anyLong(), anyInt());
    }

    private void invalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ServiceException.class,
                error -> assertThat(error.getCode()).isEqualTo(ResultCode.VALIDATE_FAILED.getCode()));
    }

    private void stubEmptyAi() {
        when(mapper.selectAiCounts(any())).thenReturn(new AdminActivityAiCounts(0, 0, 0, 0, 0, 0, 0));
        when(mapper.selectAiDaily(any())).thenReturn(List.of());
    }
}
