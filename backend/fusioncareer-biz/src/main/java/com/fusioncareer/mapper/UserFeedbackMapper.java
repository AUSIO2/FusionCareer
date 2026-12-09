package com.fusioncareer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fusioncareer.entity.UserFeedbackEntity;
import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface UserFeedbackMapper extends BaseMapper<UserFeedbackEntity> {

    @Update("""
            <script>
            UPDATE fc_user_feedback
            SET version = version + 1,
                updated_at = #{updatedAt}
                <if test="status != null">, status = #{status}</if>
                <if test="priority != null">, priority = #{priority}</if>
                <if test="assign">, assignee_user_id = #{assigneeUserId}</if>
                <if test="incrementUserUnread">, user_unread_count = user_unread_count + 1</if>
                <if test="incrementAdminUnread">, admin_unread_count = admin_unread_count + 1</if>
                <if test="clearUserUnread">, user_unread_count = 0</if>
                <if test="clearAdminUnread">, admin_unread_count = 0</if>
                <if test="resolvedAt != null">, resolved_at = #{resolvedAt}</if>
                <if test="clearResolvedAt">, resolved_at = NULL</if>
                <if test="closedAt != null">, closed_at = #{closedAt}</if>
                <if test="clearClosedAt">, closed_at = NULL</if>
            WHERE id = #{id} AND version = #{expectedVersion}
            </script>
            """)
    int updateWithVersion(
            @Param("id") Long id,
            @Param("expectedVersion") Long expectedVersion,
            @Param("status") FeedbackStatus status,
            @Param("priority") FeedbackPriority priority,
            @Param("assign") boolean assign,
            @Param("assigneeUserId") Long assigneeUserId,
            @Param("incrementUserUnread") boolean incrementUserUnread,
            @Param("incrementAdminUnread") boolean incrementAdminUnread,
            @Param("clearUserUnread") boolean clearUserUnread,
            @Param("clearAdminUnread") boolean clearAdminUnread,
            @Param("resolvedAt") LocalDateTime resolvedAt,
            @Param("clearResolvedAt") boolean clearResolvedAt,
            @Param("closedAt") LocalDateTime closedAt,
            @Param("clearClosedAt") boolean clearClosedAt,
            @Param("updatedAt") LocalDateTime updatedAt);

    @Update("UPDATE fc_user_feedback SET user_unread_count = 0 WHERE id = #{id} AND user_id = #{userId}")
    int clearUserUnread(@Param("id") Long id, @Param("userId") Long userId);

    @Update("UPDATE fc_user_feedback SET admin_unread_count = 0 WHERE id = #{id}")
    int clearAdminUnread(@Param("id") Long id);
}
