package com.fusioncareer.service;

import com.fusioncareer.entity.ResumeEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.entity.UserProfileEntity;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** Atomically creates the required local records for a first SSO login. */
@Service
@RequiredArgsConstructor
public class SsoAccountProvisioningService {

    private final UserService userService;
    private final UserProfileService userProfileService;
    private final ResumeService resumeService;
    private final SsoProfileSyncService profileSyncService;

    @Transactional
    public ProvisionedUser findOrCreate(
            String externalUserId,
            String readName,
            String readPhone,
            String readEmail) {
        if (externalUserId == null || externalUserId.isBlank()
                || externalUserId.codePointCount(0, externalUserId.length()) > 32) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "SSO 用户标识无效");
        }
        UserEntity user = userService.lambdaQuery()
                .eq(UserEntity::getStudentId, externalUserId).one();
        if (user != null) return new ProvisionedUser(user, false);

        user = new UserEntity();
        user.setStudentId(externalUserId);
        user.setUsername(profileSyncService.safeUsername(readName, externalUserId));
        user.setRole(UserRole.NORMAL);
        user.setStatus(UserStatus.NORMAL);
        user.setCreatedAt(LocalDateTime.now());
        userService.save(user);

        UserProfileEntity profile = profileSyncService.initialProfile(
                user.getId(), externalUserId, readName, readPhone, readEmail);
        profile.setCreatedAt(LocalDateTime.now());
        userProfileService.save(profile);

        ResumeEntity resume = new ResumeEntity();
        resume.setUserId(user.getId());
        resume.setCreatedAt(LocalDateTime.now());
        resumeService.save(resume);
        return new ProvisionedUser(user, true);
    }

    public record ProvisionedUser(UserEntity user, boolean created) {
    }
}
