package com.fusioncareer.dto.res;

import java.time.LocalDateTime;

/**
 * 用户收藏的岗位卡片。
 *
 * @param jobPostId 岗位 ID；使用字符串避免浏览器丢失 BIGINT 精度
 * @param savedPositionName 收藏时的岗位名称快照
 * @param savedCompanyName 收藏时的单位名称快照
 * @param available 岗位当前是否仍可访问
 * @param favoritedAt 收藏时间
 * @param job 当前可见岗位；不可见时固定为 null，避免泄露下线后的内容
 */
public record JobFavoriteResponse(
        String jobPostId,
        LocalDateTime favoritedAt,
        boolean available,
        String savedPositionName,
        String savedCompanyName,
        JobPostResponse job) {
}
