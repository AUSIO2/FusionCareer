package com.fusioncareer.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fusioncareer.entity.UserActivityLogEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;

@Mapper
public interface UserActivityLogMapper extends BaseMapper<UserActivityLogEntity> {

    @Insert("""
            INSERT INTO fc_user_activity_log (
                event_id, event_type, user_id, user_role,
                has_school_identity, source, created_at
            ) VALUES (
                #{eventId}, #{eventType}, #{userId}, #{userRole.code},
                #{hasSchoolIdentity}, #{source}, #{createdAt}
            )
            ON DUPLICATE KEY UPDATE id = id
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertEvent(UserActivityLogEntity event);
}
