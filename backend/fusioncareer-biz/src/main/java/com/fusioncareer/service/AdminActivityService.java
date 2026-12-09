package com.fusioncareer.service;

import com.fusioncareer.common.PageResult;
import com.fusioncareer.dto.req.AdminActivityFilter;
import com.fusioncareer.dto.res.AdminActivityAiCounts;
import com.fusioncareer.dto.res.AdminActivityAiResponse;
import com.fusioncareer.dto.res.AdminActivityCounts;
import com.fusioncareer.dto.res.AdminActivityEventResponse;
import com.fusioncareer.dto.res.AdminActivitySummaryResponse;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.AdminActivityMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AdminActivityService {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final LocalDate FIRST_DATABASE_DATE = LocalDate.of(1000, 1, 1);
    private static final LocalDate LAST_QUERY_DATE = LocalDate.of(9999, 12, 30);

    private final AdminActivityMapper activityMapper;
    private final AdminActivityHistoryService historyService;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public AdminActivitySummaryResponse summary(LocalDate from, LocalDate to, String cohort) {
        AdminActivityFilter filter = filter(from, to, cohort, null);
        AdminActivityCounts counts = activityMapper.selectCounts(filter);
        AdminActivityAiCounts ai = activityMapper.selectAiCounts(filter);
        AdminActivityAiResponse aiResponse = new AdminActivityAiResponse(
                ai.userCount(), ai.sessionCount(), ai.roundCount(), ai.completedRoundCount(),
                ai.cancelledRoundCount(), ai.failedRoundCount(), ai.unfinishedRoundCount(),
                activityMapper.selectAiFirstRecordedAt(filter), List.copyOf(activityMapper.selectAiDaily(filter)));
        return new AdminActivitySummaryResponse(
                filter.getFrom(), filter.getTo(), filter.getCohort(),
                counts.visitCount(), counts.visitorCount(), counts.loginCount(), counts.loginUserCount(),
                activityMapper.selectFirstRecordedAt(filter), List.copyOf(activityMapper.selectDaily(filter)), aiResponse,
                historyService.summary(filter));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public PageResult<AdminActivityEventResponse> events(
            LocalDate from, LocalDate to, String cohort, String eventType, int page, int size) {
        if (page < 1 || size < 1 || size > 100) {
            throw invalid("page 必须大于等于 1，size 必须在 1 至 100 之间");
        }
        AdminActivityFilter filter = filter(from, to, cohort, eventType);
        long total = activityMapper.countEvents(filter);
        PageResult<AdminActivityEventResponse> result = new PageResult<>(total, page, size);
        long offset = ((long) page - 1L) * size;
        if (offset < total) {
            result.addAll(activityMapper.selectEvents(filter, offset, size).stream()
                    .map(event -> new AdminActivityEventResponse(
                            event.getId().toString(), event.getUserId().toString(), event.getEventType(),
                            event.getUserRole(), event.getHasSchoolIdentity(), event.getSource(), event.getCreatedAt()))
                    .toList());
        }
        return result;
    }

    private AdminActivityFilter filter(LocalDate from, LocalDate to, String cohort, String eventType) {
        String selectedCohort = cohort == null ? "STUDENT" : cohort;
        if (!"STUDENT".equals(selectedCohort) && !"ALL".equals(selectedCohort)) {
            throw invalid("cohort 必须是 STUDENT 或 ALL");
        }
        if (eventType != null && !"LOGIN".equals(eventType) && !"VISIT".equals(eventType)) {
            throw invalid("eventType 必须是 LOGIN 或 VISIT");
        }
        LocalDate selectedTo = to == null ? LocalDate.now(SHANGHAI) : to;
        if (selectedTo.isBefore(FIRST_DATABASE_DATE) || selectedTo.isAfter(LAST_QUERY_DATE)) {
            throw invalid("日期超出数据库支持范围");
        }
        LocalDate selectedFrom = from == null ? selectedTo.minusDays(6) : from;
        if (selectedFrom.isBefore(FIRST_DATABASE_DATE) || selectedFrom.isAfter(selectedTo)
                || ChronoUnit.DAYS.between(selectedFrom, selectedTo) + 1 > 366) {
            throw invalid("日期范围须按先后顺序填写，且最多包含 366 天");
        }
        return new AdminActivityFilter(selectedFrom, selectedTo, selectedCohort,
                "STUDENT".equals(selectedCohort), selectedFrom.atStartOfDay(), selectedTo.plusDays(1).atStartOfDay(), eventType);
    }

    private ServiceException invalid(String message) {
        return ServiceException.of(ResultCode.VALIDATE_FAILED, message);
    }
}
