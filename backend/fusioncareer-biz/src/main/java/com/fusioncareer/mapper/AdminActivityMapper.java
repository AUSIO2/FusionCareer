package com.fusioncareer.mapper;

import com.fusioncareer.dto.req.AdminActivityFilter;
import com.fusioncareer.dto.res.AdminActivityAiCounts;
import com.fusioncareer.dto.res.AdminActivityAiDailyResponse;
import com.fusioncareer.dto.res.AdminActivityCounts;
import com.fusioncareer.dto.res.AdminActivityDailyResponse;
import com.fusioncareer.entity.UserActivityLogEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/** Activity cohorts use event snapshots; retained AI messages use current account identity. */
@Mapper
public interface AdminActivityMapper {

    String EVENT_SCOPE = """
            ((event_type = 'LOGIN' AND source = 'SSO')
              OR (event_type = 'VISIT' AND source = 'WEB'))
            <if test="filter.studentOnly">
              AND user_role = 0 AND has_school_identity = 1
            </if>
            """;
    String DATE_RANGE = """
            AND created_at &gt;= #{filter.fromInclusive}
            AND created_at &lt; #{filter.toExclusive}
            """;
    String EVENT_TYPE = """
            <if test="filter.eventType != null">
              AND event_type = #{filter.eventType}
            </if>
            """;
    String COUNTS = """
            COALESCE(SUM(CASE WHEN event_type = 'VISIT' THEN 1 ELSE 0 END), 0) AS visit_count,
            COUNT(DISTINCT CASE WHEN event_type = 'VISIT' THEN user_id END) AS visitor_count,
            COALESCE(SUM(CASE WHEN event_type = 'LOGIN' THEN 1 ELSE 0 END), 0) AS login_count,
            COUNT(DISTINCT CASE WHEN event_type = 'LOGIN' THEN user_id END) AS login_user_count
            """;
    String AI_USER_SCOPE = """
            m.role = 1
            <if test="filter.studentOnly">
              AND u.role = 0 AND u.student_id IS NOT NULL AND TRIM(u.student_id) != ''
            </if>
            """;
    String AI_DATE_RANGE = """
            AND m.created_at &gt;= #{filter.fromInclusive}
            AND m.created_at &lt; #{filter.toExclusive}
            """;
    // The unique (user_id, epoch, request_id, role) key guarantees at most one reply.
    // Include every retained epoch, not just the current fc_ai_session epoch.
    String AI_ROUNDS_FROM = """
            FROM fc_ai_message m
            LEFT JOIN fc_user u ON u.id = m.user_id
            LEFT JOIN fc_ai_message a ON a.user_id = m.user_id AND a.epoch = m.epoch
              AND a.run_id = m.run_id AND a.request_id = m.request_id AND a.role = 2
              AND a.created_at &lt; #{filter.toExclusive}
            WHERE
            """;
    String AI_COUNTS = """
            COUNT(DISTINCT m.user_id) AS user_count,
            COUNT(DISTINCT m.user_id, m.epoch) AS session_count,
            COUNT(DISTINCT m.user_id, m.epoch, m.request_id) AS round_count,
            COALESCE(SUM(CASE WHEN a.status = 2 THEN 1 ELSE 0 END), 0) AS completed_round_count,
            COALESCE(SUM(CASE WHEN a.status = 4 THEN 1 ELSE 0 END), 0) AS cancelled_round_count,
            COALESCE(SUM(CASE WHEN a.status = 3 THEN 1 ELSE 0 END), 0) AS failed_round_count,
            COALESCE(SUM(CASE WHEN a.id IS NULL OR a.status IS NULL OR a.status NOT IN (2, 3, 4)
              THEN 1 ELSE 0 END), 0) AS unfinished_round_count
            """;

    @Select("<script>SELECT /*+ MAX_EXECUTION_TIME(15000) */ " + COUNTS
            + " FROM fc_user_activity_log WHERE " + EVENT_SCOPE + DATE_RANGE + "</script>")
    @Options(timeout = 15)
    AdminActivityCounts selectCounts(@Param("filter") AdminActivityFilter filter);

    @Select("<script>SELECT /*+ MAX_EXECUTION_TIME(15000) */ DATE(created_at) AS date, " + COUNTS
            + " FROM fc_user_activity_log WHERE " + EVENT_SCOPE + DATE_RANGE
            + " GROUP BY DATE(created_at) ORDER BY DATE(created_at) ASC</script>")
    @Options(timeout = 15)
    List<AdminActivityDailyResponse> selectDaily(@Param("filter") AdminActivityFilter filter);

    @Select("<script>SELECT /*+ MAX_EXECUTION_TIME(15000) */ MIN(created_at)"
            + " FROM fc_user_activity_log WHERE " + EVENT_SCOPE + "</script>")
    @Options(timeout = 15)
    LocalDateTime selectFirstRecordedAt(@Param("filter") AdminActivityFilter filter);

    @Select("<script>SELECT /*+ MAX_EXECUTION_TIME(15000) */ COUNT(*)"
            + " FROM fc_user_activity_log WHERE " + EVENT_SCOPE + DATE_RANGE + EVENT_TYPE + "</script>")
    @Options(timeout = 15)
    long countEvents(@Param("filter") AdminActivityFilter filter);

    @Select("""
            <script>SELECT /*+ MAX_EXECUTION_TIME(15000) */
              id, user_id, event_type, user_role, has_school_identity, source, created_at
            FROM fc_user_activity_log WHERE
            """ + EVENT_SCOPE + DATE_RANGE + EVENT_TYPE + """
            ORDER BY created_at DESC, id DESC
            LIMIT #{size} OFFSET #{offset}
            </script>
            """)
    @Options(timeout = 15)
    List<UserActivityLogEntity> selectEvents(
            @Param("filter") AdminActivityFilter filter,
            @Param("offset") long offset,
            @Param("size") int size);

    @Select("<script>SELECT /*+ MAX_EXECUTION_TIME(15000) */ " + AI_COUNTS
            + AI_ROUNDS_FROM + AI_USER_SCOPE + AI_DATE_RANGE + "</script>")
    @Options(timeout = 15)
    AdminActivityAiCounts selectAiCounts(@Param("filter") AdminActivityFilter filter);

    @Select("<script>SELECT /*+ MAX_EXECUTION_TIME(15000) */ DATE(m.created_at) AS date, " + AI_COUNTS
            + AI_ROUNDS_FROM + AI_USER_SCOPE + AI_DATE_RANGE
            + " GROUP BY DATE(m.created_at) ORDER BY DATE(m.created_at) ASC</script>")
    @Options(timeout = 15)
    List<AdminActivityAiDailyResponse> selectAiDaily(@Param("filter") AdminActivityFilter filter);

    @Select("""
            <script>SELECT /*+ MAX_EXECUTION_TIME(15000) */ MIN(m.created_at)
            FROM fc_ai_message m LEFT JOIN fc_user u ON u.id = m.user_id WHERE
            """ + AI_USER_SCOPE + "</script>")
    @Options(timeout = 15)
    LocalDateTime selectAiFirstRecordedAt(@Param("filter") AdminActivityFilter filter);
}
