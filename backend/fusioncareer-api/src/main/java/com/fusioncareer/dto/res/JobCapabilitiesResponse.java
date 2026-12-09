package com.fusioncareer.dto.res;

/** 当前登录用户实际可用的岗位功能。 */
public record JobCapabilitiesResponse(
        boolean favoritesReadEnabled,
        boolean favoritesWriteEnabled,
        boolean labelsAdminEnabled,
        boolean labelsPublicEnabled) {
}
