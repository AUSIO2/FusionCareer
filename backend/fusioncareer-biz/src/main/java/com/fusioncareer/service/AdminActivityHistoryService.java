package com.fusioncareer.service;

import com.fusioncareer.dto.req.AdminActivityFilter;
import com.fusioncareer.dto.res.AdminActivityHistoryEntryRow;
import com.fusioncareer.dto.res.AdminActivityHistoryResponse;
import com.fusioncareer.dto.res.AdminActivityHistorySiteDailyResponse;
import com.fusioncareer.dto.res.AdminActivityHistorySiteEntryResponse;
import com.fusioncareer.mapper.AdminActivityHistoryMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class AdminActivityHistoryService {

    private final AdminActivityHistoryMapper historyMapper;
    private final LocalDateTime collectionStartedAt;

    public AdminActivityHistoryService(
            AdminActivityHistoryMapper historyMapper,
            @Value("${user-activity.collection-started-at:2026-11-24T20:38:25.906}") String collectionStartedAt) {
        this.historyMapper = historyMapper;
        this.collectionStartedAt = LocalDateTime.parse(collectionStartedAt);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public AdminActivityHistoryResponse summary(AdminActivityFilter filter) {
        List<AdminActivityHistoryEntryRow> entries = historyMapper.selectSiteEntries(filter);
        AdminActivityHistorySiteEntryResponse siteEntry = null;
        if (!entries.isEmpty()) {
            long count = 0;
            LocalDateTime from = entries.get(0).observedFrom();
            LocalDateTime to = entries.get(0).observedTo();
            for (AdminActivityHistoryEntryRow entry : entries) {
                count = Math.addExact(count, entry.requestCount());
                if (entry.observedFrom().isBefore(from)) from = entry.observedFrom();
                if (entry.observedTo().isAfter(to)) to = entry.observedTo();
            }
            siteEntry = new AdminActivityHistorySiteEntryResponse(count, from, to,
                    entries.stream().map(entry -> new AdminActivityHistorySiteDailyResponse(
                            entry.date(), entry.requestCount(), entry.observedFrom(), entry.observedTo())).toList());
        }
        return new AdminActivityHistoryResponse(collectionStartedAt, false, siteEntry,
                List.copyOf(historyMapper.selectLoginSnapshots(filter)),
                List.copyOf(historyMapper.selectLoginDailySnapshots(filter)));
    }
}
