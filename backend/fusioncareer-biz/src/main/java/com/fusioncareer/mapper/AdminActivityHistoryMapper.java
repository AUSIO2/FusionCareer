package com.fusioncareer.mapper;

import com.fusioncareer.dto.req.AdminActivityFilter;
import com.fusioncareer.dto.res.AdminActivityHistoryEntryRow;
import com.fusioncareer.dto.res.AdminActivityHistoryLoginDailyResponse;
import com.fusioncareer.dto.res.AdminActivityHistoryLoginSnapshotResponse;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** Original historical aggregates are returned separately from observed user events. */
@Mapper
public interface AdminActivityHistoryMapper {

    @Select("""
            SELECT /*+ MAX_EXECUTION_TIME(15000) */
              day AS date, request_count, observed_from, observed_to
            FROM fc_history_site_entry_daily
            WHERE day >= #{filter.from} AND day <= #{filter.to}
            ORDER BY day ASC
            """)
    @Options(timeout = 15)
    List<AdminActivityHistoryEntryRow> selectSiteEntries(@Param("filter") AdminActivityFilter filter);

    @Select("""
            SELECT /*+ MAX_EXECUTION_TIME(15000) */
              cohort, period_start AS `from`, period_end AS `to`,
              login_count, login_user_count, coverage_status, captured_at
            FROM fc_history_login_snapshot
            WHERE grain = 'PERIOD' AND cohort = #{filter.cohort}
              AND period_start < #{filter.toExclusive}
              AND period_end > #{filter.fromInclusive}
            ORDER BY period_start ASC, period_end ASC, captured_at ASC, snapshot_key ASC
            """)
    @Options(timeout = 15)
    List<AdminActivityHistoryLoginSnapshotResponse> selectLoginSnapshots(@Param("filter") AdminActivityFilter filter);

    @Select("""
            SELECT /*+ MAX_EXECUTION_TIME(15000) */
              DATE(period_start) AS date, login_user_count, coverage_status, captured_at
            FROM fc_history_login_snapshot
            WHERE grain = 'DAY' AND cohort = #{filter.cohort}
              AND period_start >= #{filter.fromInclusive}
              AND period_start < #{filter.toExclusive}
            ORDER BY period_start ASC, captured_at ASC, period_end ASC, snapshot_key ASC
            """)
    @Options(timeout = 15)
    List<AdminActivityHistoryLoginDailyResponse> selectLoginDailySnapshots(@Param("filter") AdminActivityFilter filter);
}
