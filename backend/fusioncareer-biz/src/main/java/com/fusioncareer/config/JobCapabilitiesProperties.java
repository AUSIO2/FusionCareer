package com.fusioncareer.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashSet;
import java.util.Set;

/** 岗位收藏和标签的灰度开关。 */
@Data
@Configuration
@ConfigurationProperties(prefix = "job-features")
public class JobCapabilitiesProperties {

    private boolean favoritesReadEnabled = false;
    private boolean favoritesWriteEnabled = false;
    private boolean labelsAdminEnabled = false;
    private boolean labelsPublicEnabled = false;
    private Set<Long> pilotUserIds = new LinkedHashSet<>();

    /** 白名单为空表示不限制账号；非空时仅对白名单账号开放已开启的功能。 */
    public boolean isEnabledFor(long userId) {
        return pilotUserIds == null || pilotUserIds.isEmpty() || pilotUserIds.contains(userId);
    }

    public boolean favoritesReadEnabledFor(long userId) {
        return favoritesReadEnabled && isEnabledFor(userId);
    }

    public boolean favoritesWriteEnabledFor(long userId) {
        return favoritesReadEnabledFor(userId) && favoritesWriteEnabled;
    }

    public boolean labelsAdminEnabledFor(long userId) {
        return labelsAdminEnabled && isEnabledFor(userId);
    }

    public boolean labelsPublicEnabledFor(long userId) {
        return labelsPublicEnabled && isEnabledFor(userId);
    }
}
