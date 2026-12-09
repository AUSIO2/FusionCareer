package com.fusioncareer.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.util.PersonNameUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fusioncareer.config.FudanOAuth2Properties;
import com.fusioncareer.entity.ResumeEntity;
import com.fusioncareer.entity.UserEntity;
import com.fusioncareer.entity.UserProfileEntity;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.service.FudanSsoService;
import com.fusioncareer.service.FudanV3UserInfo;
import com.fusioncareer.service.ResumeService;
import com.fusioncareer.service.SsoAccountProvisioningService;
import com.fusioncareer.service.SsoProfileSyncService;
import com.fusioncareer.service.UserProfileService;
import com.fusioncareer.service.UserService;
import com.fusioncareer.service.UserActivityLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URLEncoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class FudanSsoServiceImpl implements FudanSsoService {

    private static final Pattern SAFE_JSON_FIELD = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final int MAX_SCHEMA_DEPTH = 4;
    private static final int MAX_SCHEMA_PATHS = 128;
    private static final Path USER_INFO_SCHEMA_CAPTURE_MARKER =
            Path.of("/tmp/fusioncareer-uis-userinfo-schema.once");

    private final FudanOAuth2Properties ssoProperties;
    private final UserService userService;
    private final UserProfileService userProfileService;
    private final ResumeService resumeService;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;
    private final Environment environment;
    private final SsoAccountProvisioningService accountProvisioningService;
    private final SsoProfileSyncService profileSyncService;
    private final UserActivityLogService userActivityLogService;

    // 在内存中映射 Fudan 的 access_token -> Sa-Token 的 tokenValue
    private final Map<String, String> ssoToSaTokenMap = new ConcurrentHashMap<>();

    @Override
    public String createState() {
        return UUID.randomUUID().toString();
    }

    @Override
    public boolean useMockLogin() {
        return environment.acceptsProfiles(Profiles.of("dev")) && ssoProperties.isMockLogin();
    }

    @Override
    public void verifyState(String readExpected, String readActual) {
        if (readExpected == null || readActual == null || !MessageDigest.isEqual(
                readExpected.getBytes(StandardCharsets.UTF_8),
                readActual.getBytes(StandardCharsets.UTF_8))) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "SSO state 无效或已使用");
        }
    }

    @Override
    public String buildLoginUrl(String readState) {
        return UriComponentsBuilder.fromUriString(ssoProperties.getAuthUrl())
                .queryParam("client_id", ssoProperties.getClientId())
                .queryParam("response_type", "code")
                .queryParam("redirect_uri", ssoProperties.getRedirectUri())
                .queryParam("state", readState)
                .build()
                .encode()
                .toUriString();
    }

    @Override
    public String processCallback(String code, boolean openAdmin) {
        try {
            // 1. 获取 Access Token
            String accessToken = getAccessToken(code);
            if (accessToken == null) {
                throw new RuntimeException("Failed to get access token");
            }

            // 2. 获取并严格解析复旦 v3 用户信息。
            JsonNode userInfo = getUserInfo(accessToken);
            if (captureUserInfoSchema(userInfo)) {
                return ssoProperties.getFrontendRedirectUrl()
                        + "#/login?notice=sso_schema_captured";
            }
            FudanV3UserInfo readIdentity = FudanV3UserInfo.parse(userInfo);
            String userId = readIdentity.userId();
            String readName = PersonNameUtil.readName(userId, readIdentity.userName());
            String readPhone = readIdentity.mobile();
            String readEmail = readIdentity.email();

            // 3. 业务系统登录注册逻辑
            SsoAccountProvisioningService.ProvisionedUser provisioned =
                    accountProvisioningService.findOrCreate(
                            userId, readName, readPhone, readEmail);
            UserEntity user = provisioned.user();
            String identityHash = profileSyncService.fingerprint(userId);
            if (provisioned.created()) {
                log.info("Registered new user from Fudan SSO, identityHash={}", identityHash);
            } else {
                try {
                    profileSyncService.syncExisting(
                            user.getId(), userId, readName, readPhone, readEmail);
                } catch (RuntimeException syncError) {
                    // Optional profile enrichment must never prevent a valid identity from logging in.
                    log.warn("Skipped optional Fudan SSO profile sync: identityHash={}, {}",
                            identityHash, profileSyncService.failureSummary(syncError));
                }
            }

            if (user.getStatus() == UserStatus.DISABLED) {
                throw ServiceException.of(ResultCode.FORBIDDEN, "用户已禁用");
            }

            // 4. Sa-Token 登录
            StpUtil.login(user.getId());
            String saTokenValue = StpUtil.getTokenValue();
            userActivityLogService.recordLogin(user, "SSO");
            log.info("Fudan SSO local token issued, identityHash={}", identityHash);

            // 记录 ssoToken 和 saToken 的关系，供被动登出使用
            ssoToSaTokenMap.put(accessToken, saTokenValue);

            boolean allowAdmin = openAdmin && user.getRole() != null && user.getRole().canManageJobs();
            String readRoute = allowAdmin ? "#/admin" : "#/home";
            String readNotice = openAdmin && !allowAdmin ? "&notice=admin_forbidden" : "";
            return ssoProperties.getFrontendRedirectUrl() + readRoute
                    + "?token=" + saTokenValue + readNotice;

        } catch (Exception e) {
            log.error("Fudan SSO callback failed: {}", e.getClass().getSimpleName());
            throw new RuntimeException("SSO login failed");
        }
    }

    @Override
    @Transactional
    public String loginMock(UserRole readRole, boolean openAdmin) {
        UserRole createRole = readRole == null ? ssoProperties.getMockRole() : readRole;
        String readStudentId = switch (createRole) {
            case SUPERADMIN -> ssoProperties.getMockAdminId() + "-super";
            case ADMIN -> ssoProperties.getMockAdminId();
            case NORMAL -> ssoProperties.getMockStudentId();
        };
        String readUsername = createRole.canManageJobs()
                ? "本地管理员"
                : ssoProperties.getMockUsername();
        UserEntity readUser = userService.lambdaQuery()
                .eq(UserEntity::getStudentId, readStudentId)
                .one();
        if (readUser == null) {
            readUser = new UserEntity();
            readUser.setStudentId(readStudentId);
            readUser.setUsername(readUsername);
            readUser.setRole(createRole);
            readUser.setStatus(UserStatus.NORMAL);
            readUser.setCreatedAt(LocalDateTime.now());
            userService.save(readUser);

            UserProfileEntity createProfile = new UserProfileEntity();
            createProfile.setUserId(readUser.getId());
            createProfile.setRealName(readUsername);
            createProfile.setCreatedAt(LocalDateTime.now());
            userProfileService.save(createProfile);

            ResumeEntity createResume = new ResumeEntity();
            createResume.setUserId(readUser.getId());
            createResume.setCreatedAt(LocalDateTime.now());
            resumeService.save(createResume);
        }
        StpUtil.login(readUser.getId());
        userActivityLogService.recordLogin(readUser, "MOCK");
        String readRoute = openAdmin && readUser.getRole() != null && readUser.getRole().canManageJobs() ? "#/admin" : "#/home";
        return ssoProperties.getFrontendRedirectUrl()
                + readRoute + "?token=" + StpUtil.getTokenValue();
    }

    @Override
    public String processLogout() {
        if (StpUtil.isLogin()) {
            StpUtil.logout();
        }
        if (useMockLogin()) {
            return ssoProperties.getFrontendRedirectUrl() + "#/login";
        }
        String redirectUrl = URLEncoder.encode(ssoProperties.getFrontendRedirectUrl(), StandardCharsets.UTF_8);
        return String.format("%s?redirectToLogin=false&redirectToUrl=%s",
                ssoProperties.getLogoutUrl(), redirectUrl);
    }

    @Override
    public void processSlo(String token) {
        String saTokenValue = ssoToSaTokenMap.remove(token);
        if (saTokenValue != null) {
            StpUtil.logoutByTokenValue(saTokenValue);
            log.info("Processed Fudan SSO logout");
        } else {
            log.warn("Fudan SSO token not found in local map");
        }
    }

    /**
     * 请求换取 Access Token
     */
    private String getAccessToken(String code) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        String authString = ssoProperties.getClientId() + ":" + ssoProperties.getClientSecret();
        String encodedAuth = Base64.getEncoder().encodeToString(authString.getBytes(StandardCharsets.UTF_8));
        headers.set("Authorization", "Basic " + encodedAuth);

        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        params.add("grant_type", "authorization_code");
        params.add("code", code);

        HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(params, headers);

        ResponseEntity<String> response = restTemplate.exchange(
                ssoProperties.getTokenUrl(),
                HttpMethod.POST,
                request,
                String.class
        );

        if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
            JsonNode root = objectMapper.readTree(response.getBody());
            if (root.has("errcode")) {
                throw new RuntimeException("Error from Fudan Token API: " + root.get("msg").asText());
            }
            if (root.has("access_token")) {
                return root.get("access_token").asText();
            }
        }
        return null;
    }

    /**
     * 请求获取用户信息
     */
    private JsonNode getUserInfo(String accessToken) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON));
        headers.set("Authorization", "Bearer " + accessToken);

        HttpEntity<Void> request = new HttpEntity<>(headers);

        ResponseEntity<String> response = restTemplate.exchange(
                ssoProperties.getUserInfoUrl(),
                HttpMethod.GET,
                request,
                String.class
        );

        String body = response.getBody();
        log.info("Fudan userInfo HTTP {}", response.getStatusCode());

        if (response.getStatusCode().is2xxSuccessful() && body != null && !body.isBlank()) {
            JsonNode root = objectMapper.readTree(body);
            if (root.has("errcode") && root.get("errcode").asInt(0) != 0) {
                String msg = root.has("msg") ? root.get("msg").asText() : body;
                throw new RuntimeException("Error from Fudan UserInfo API: " + msg);
            }
            return root;
        }
        return null;
    }

    private boolean captureUserInfoSchema(JsonNode readRoot) throws Exception {
        if (!Files.deleteIfExists(USER_INFO_SCHEMA_CAPTURE_MARKER)) return false;
        // 一次性取证只记录字段路径与 JSON 类型；不继续登录，不签发本地 Token。
        log.info("FC_UIS_USERINFO_SCHEMA_V1 paths={}", describeUserInfoSchema(readRoot));
        return true;
    }

    private String describeUserInfoSchema(JsonNode readRoot) {
        Set<String> readPaths = new TreeSet<>();
        collectUserInfoSchema(readRoot, "$", 0, readPaths);
        return String.join(",", readPaths);
    }

    private void collectUserInfoSchema(
            JsonNode readNode,
            String readPath,
            int readDepth,
            Set<String> updatePaths) {
        if (readNode == null || readDepth > MAX_SCHEMA_DEPTH
                || updatePaths.size() >= MAX_SCHEMA_PATHS) {
            return;
        }
        if (readNode.isObject()) {
            readNode.fields().forEachRemaining(readField -> {
                if (updatePaths.size() >= MAX_SCHEMA_PATHS) return;
                String readKey = SAFE_JSON_FIELD.matcher(readField.getKey()).matches()
                        ? readField.getKey() : "<redacted-key>";
                String readChildPath = "$".equals(readPath)
                        ? "$." + readKey : readPath + "." + readKey;
                collectUserInfoSchema(readField.getValue(), readChildPath,
                        readDepth + 1, updatePaths);
            });
            return;
        }
        if (readNode.isArray()) {
            updatePaths.add(readPath + ":array");
            for (JsonNode readItem : readNode) {
                collectUserInfoSchema(readItem, readPath + "[]",
                        readDepth + 1, updatePaths);
                if (updatePaths.size() >= MAX_SCHEMA_PATHS) break;
            }
            return;
        }
        updatePaths.add(readPath + ":"
                + readNode.getNodeType().name().toLowerCase(Locale.ROOT));
    }

}
