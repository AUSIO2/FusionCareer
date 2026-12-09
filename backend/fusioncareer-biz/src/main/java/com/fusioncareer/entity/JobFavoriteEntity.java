package com.fusioncareer.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户岗位收藏；数据库主键为 (user_id, job_post_id)。
 */
@Data
@TableName("fc_job_favorite")
public class JobFavoriteEntity implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long userId;
    private Long jobPostId;
    private String positionNameSnapshot;
    private String companyNameSnapshot;
    private LocalDateTime createdAt;
}
