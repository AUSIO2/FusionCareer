package com.fusioncareer.service;

import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.entity.UserProfileEntity;
import com.fusioncareer.util.PersonNameUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Isolates optional UIS profile enrichment from required account login. */
@Slf4j
@Service
@RequiredArgsConstructor
public class SsoProfileSyncService {

    private static final Pattern COLUMN_OR_KEY = Pattern.compile(
            "(?:column|key|constraint) ['`]?([A-Za-z0-9_.-]{1,128})['`]?",
            Pattern.CASE_INSENSITIVE);

    private final UserService userService;
    private final UserProfileService userProfileService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void syncExisting(
            Long userPrimaryKey,
            String externalUserId,
            String readUserName,
            String readPhone,
            String readEmail) {
        UserEntity updateUser = userService.getById(userPrimaryKey);
        if (updateUser == null) return;

        String safeUserName = bounded("username", readUserName, 64, externalUserId);
        if (safeUserName != null && PersonNameUtil.readName(
                externalUserId, updateUser.getUsername()) == null) {
            updateUser.setUsername(safeUserName);
            userService.updateById(updateUser);
        }

        UserProfileEntity updateProfile = userProfileService.getById(userPrimaryKey);
        boolean createProfile = updateProfile == null;
        if (createProfile) {
            updateProfile = new UserProfileEntity();
            updateProfile.setUserId(userPrimaryKey);
        }
        boolean changed = createProfile;
        String safeName = bounded("real_name", readUserName, 32, externalUserId);
        if (safeName != null && PersonNameUtil.readName(
                externalUserId, updateProfile.getRealName()) == null) {
            updateProfile.setRealName(safeName);
            changed = true;
        }
        if (!StringUtils.hasText(updateProfile.getPhone())) {
            String safePhone = bounded("phone", readPhone, 20, externalUserId);
            if (safePhone != null) { updateProfile.setPhone(safePhone); changed = true; }
        }
        if (!StringUtils.hasText(updateProfile.getEmail())) {
            String safeEmail = bounded("email", readEmail, 64, externalUserId);
            if (safeEmail != null) { updateProfile.setEmail(safeEmail); changed = true; }
        }
        if (changed) userProfileService.saveOrUpdate(updateProfile);
    }

    public String safeUsername(String readName, String externalUserId) {
        String safeName = bounded("username", readName, 64, externalUserId);
        return safeName == null ? externalUserId : safeName;
    }

    public UserProfileEntity initialProfile(
            Long userPrimaryKey,
            String externalUserId,
            String readName,
            String readPhone,
            String readEmail) {
        UserProfileEntity profile = new UserProfileEntity();
        profile.setUserId(userPrimaryKey);
        profile.setRealName(bounded("real_name", readName, 32, externalUserId));
        profile.setPhone(bounded("phone", readPhone, 20, externalUserId));
        profile.setEmail(bounded("email", readEmail, 64, externalUserId));
        return profile;
    }

    public String failureSummary(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        StringBuilder summary = new StringBuilder("type=").append(root.getClass().getSimpleName());
        if (root instanceof SQLException sql) {
            summary.append(",sqlState=").append(sql.getSQLState())
                    .append(",errorCode=").append(sql.getErrorCode());
        }
        String message = root.getMessage();
        if (message != null) {
            Matcher matcher = COLUMN_OR_KEY.matcher(message);
            if (matcher.find()) summary.append(",fieldOrKey=").append(matcher.group(1));
        }
        return summary.toString();
    }

    public String fingerprint(String externalUserId) {
        if (externalUserId == null) return "unknown";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(externalUserId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException impossible) {
            return "unavailable";
        }
    }

    private String bounded(String field, String value, int limit, String externalUserId) {
        if (!StringUtils.hasText(value)) return null;
        String cleaned = value.trim();
        int characters = cleaned.codePointCount(0, cleaned.length());
        if (characters <= limit) return cleaned;
        log.warn("Skipped overlong Fudan SSO field: identityHash={}, field={}, characters={}, limit={}",
                fingerprint(externalUserId), field, characters, limit);
        return null;
    }
}
