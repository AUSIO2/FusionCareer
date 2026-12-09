package com.fusioncareer.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fusioncareer.common.PageResult;
import com.fusioncareer.config.FeedbackProperties;
import com.fusioncareer.dto.req.AdminFeedbackUpdateRequest;
import com.fusioncareer.dto.req.FeedbackCreateRequest;
import com.fusioncareer.dto.req.FeedbackMessageRequest;
import com.fusioncareer.dto.res.FeedbackAttachmentResponse;
import com.fusioncareer.dto.res.FeedbackDetailResponse;
import com.fusioncareer.dto.res.FeedbackEventResponse;
import com.fusioncareer.dto.res.FeedbackMessageResponse;
import com.fusioncareer.dto.res.FeedbackSummaryResponse;
import com.fusioncareer.dto.res.UserResponse;
import com.fusioncareer.entity.FeedbackAttachmentEntity;
import com.fusioncareer.entity.FeedbackEventEntity;
import com.fusioncareer.entity.FeedbackMessageEntity;
import com.fusioncareer.entity.UserFeedbackEntity;
import com.fusioncareer.enums.FeedbackAuthorType;
import com.fusioncareer.enums.FeedbackCategory;
import com.fusioncareer.enums.FeedbackEventType;
import com.fusioncareer.enums.FeedbackPortal;
import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.FeedbackAttachmentMapper;
import com.fusioncareer.mapper.FeedbackEventMapper;
import com.fusioncareer.mapper.FeedbackMessageMapper;
import com.fusioncareer.mapper.UserFeedbackMapper;
import com.fusioncareer.service.FeedbackService;
import com.fusioncareer.service.FileStorageService;
import com.fusioncareer.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static com.fusioncareer.util.PaginationUtil.createPage;

@Service
@RequiredArgsConstructor
public class FeedbackServiceImpl implements FeedbackService {

    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final Set<FeedbackStatus> USER_REPLYABLE = Set.of(
            FeedbackStatus.PENDING, FeedbackStatus.PROCESSING, FeedbackStatus.WAITING_USER);
    private static final Set<FeedbackStatus> USER_WITHDRAWABLE = Set.of(
            FeedbackStatus.PENDING, FeedbackStatus.PROCESSING, FeedbackStatus.WAITING_USER);
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png");
    private static final Set<String> IMAGE_MIME_TYPES = Set.of("image/jpeg", "image/png");

    private final UserFeedbackMapper feedbackMapper;
    private final FeedbackMessageMapper messageMapper;
    private final FeedbackAttachmentMapper attachmentMapper;
    private final FeedbackEventMapper eventMapper;
    private final UserService userService;
    private final FileStorageService fileStorageService;
    private final FeedbackProperties properties;

    @Override
    @Transactional
    public FeedbackDetailResponse createFeedback(
            Long userId, UserRole role, FeedbackCreateRequest request, List<MultipartFile> files) {
        requireWrite();
        validateId(userId, "用户 ID");
        validateCreateRequest(request);
        List<MultipartFile> readFiles = files == null ? List.of()
                : files.stream().filter(Objects::nonNull).filter(file -> !file.isEmpty()).toList();
        validateFiles(readFiles);

        UserFeedbackEntity existing = feedbackMapper.selectOne(new LambdaQueryWrapper<UserFeedbackEntity>()
                .eq(UserFeedbackEntity::getUserId, userId)
                .eq(UserFeedbackEntity::getRequestId, request.getRequestId())
                .last("LIMIT 1"));
        if (existing != null) {
            return getOwnFeedback(userId, existing.getId());
        }
        enforceSubmissionRate(userId);

        FeedbackPortal sourcePortal = request.getSourcePortal() == FeedbackPortal.ADMIN_PORTAL
                && role != null && role.canManageJobs()
                ? FeedbackPortal.ADMIN_PORTAL : FeedbackPortal.USER_PORTAL;
        if (request.getCategory() == FeedbackCategory.ADMIN_CONSOLE_PROBLEM
                && sourcePortal != FeedbackPortal.ADMIN_PORTAL) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "管理后台问题仅管理员可提交");
        }
        UserFeedbackEntity createFeedback = new UserFeedbackEntity();
        createFeedback.setUserId(userId);
        createFeedback.setRequestId(request.getRequestId());
        createFeedback.setSubmitterRoleSnapshot(role == null ? UserRole.NORMAL : role);
        createFeedback.setCategory(request.getCategory());
        createFeedback.setTitle(cleanRequired(request.getTitle(), 100, "反馈标题"));
        createFeedback.setContent(cleanRequired(request.getContent(), 4000, "反馈内容"));
        createFeedback.setContact(cleanOptional(request.getContact(), 128, "联系方式"));
        createFeedback.setSourcePortal(sourcePortal);
        createFeedback.setSourceModule(sourcePortal == FeedbackPortal.ADMIN_PORTAL
                ? cleanOptional(request.getSourceModule(), 64, "来源模块") : null);
        createFeedback.setSourceRoute(cleanRoute(request.getSourceRoute()));
        createFeedback.setStatus(FeedbackStatus.PENDING);
        createFeedback.setPriority(FeedbackPriority.NORMAL);
        createFeedback.setVersion(0L);
        createFeedback.setUserUnreadCount(0);
        createFeedback.setAdminUnreadCount(1);
        try {
            feedbackMapper.insert(createFeedback);
        } catch (DuplicateKeyException duplicate) {
            UserFeedbackEntity concurrent = feedbackMapper.selectOne(
                    new LambdaQueryWrapper<UserFeedbackEntity>()
                            .eq(UserFeedbackEntity::getUserId, userId)
                            .eq(UserFeedbackEntity::getRequestId, request.getRequestId())
                            .last("LIMIT 1"));
            if (concurrent != null) return getOwnFeedback(userId, concurrent.getId());
            throw duplicate;
        }

        addEvent(createFeedback.getId(), userId, FeedbackEventType.CREATED,
                null, FeedbackStatus.PENDING.name(), null, true);
        saveAttachments(createFeedback.getId(), userId, readFiles);
        return getOwnFeedback(userId, createFeedback.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<FeedbackSummaryResponse> listOwnFeedback(
            Long userId, int page, int size, FeedbackStatus status) {
        requireRead();
        Page<UserFeedbackEntity> readPage = feedbackMapper.selectPage(createPage(page, size),
                new LambdaQueryWrapper<UserFeedbackEntity>()
                        .eq(UserFeedbackEntity::getUserId, userId)
                        .eq(status != null, UserFeedbackEntity::getStatus, status)
                        .orderByDesc(UserFeedbackEntity::getUpdatedAt)
                        .orderByDesc(UserFeedbackEntity::getId));
        return mapPage(readPage, false);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse getOwnFeedback(Long userId, Long feedbackId) {
        requireRead();
        UserFeedbackEntity feedback = requireOwnFeedback(userId, feedbackId);
        feedbackMapper.clearUserUnread(feedbackId, userId);
        feedback.setUserUnreadCount(0);
        return mapDetail(feedback, false);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse addUserMessage(
            Long userId, Long feedbackId, FeedbackMessageRequest request) {
        requireWrite();
        UserFeedbackEntity feedback = requireOwnFeedback(userId, feedbackId);
        requireExpectedVersion(request == null ? null : request.getExpectedVersion());
        if (!USER_REPLYABLE.contains(feedback.getStatus())) {
            throw ServiceException.of(ResultCode.CONFLICT, "当前状态不能继续补充，请先重新打开反馈");
        }
        String content = cleanRequired(request.getContent(), 4000, "回复内容");
        FeedbackStatus nextStatus = feedback.getStatus() == FeedbackStatus.WAITING_USER
                ? FeedbackStatus.PROCESSING : feedback.getStatus();
        updateVersioned(feedback, request.getExpectedVersion(), nextStatus, null,
                false, null, false, true, true, false,
                null, false, null, false);
        addMessage(feedbackId, userId, FeedbackAuthorType.USER, content, false);
        addEvent(feedbackId, userId, FeedbackEventType.USER_REPLIED,
                feedback.getStatus().name(), nextStatus.name(), null, true);
        return getOwnFeedback(userId, feedbackId);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse closeOwnFeedback(Long userId, Long feedbackId, Long expectedVersion) {
        requireWrite();
        UserFeedbackEntity feedback = requireOwnFeedback(userId, feedbackId);
        if (feedback.getStatus() != FeedbackStatus.RESOLVED) {
            throw ServiceException.of(ResultCode.CONFLICT, "只有已解决的反馈可以确认关闭");
        }
        transitionOwn(feedback, userId, expectedVersion, FeedbackStatus.CLOSED);
        return getOwnFeedback(userId, feedbackId);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse reopenOwnFeedback(Long userId, Long feedbackId, Long expectedVersion) {
        requireWrite();
        UserFeedbackEntity feedback = requireOwnFeedback(userId, feedbackId);
        if (feedback.getStatus() != FeedbackStatus.RESOLVED
                && feedback.getStatus() != FeedbackStatus.CLOSED) {
            throw ServiceException.of(ResultCode.CONFLICT, "当前反馈不能重新打开");
        }
        transitionOwn(feedback, userId, expectedVersion, FeedbackStatus.PROCESSING);
        return getOwnFeedback(userId, feedbackId);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse withdrawOwnFeedback(Long userId, Long feedbackId, Long expectedVersion) {
        requireWrite();
        UserFeedbackEntity feedback = requireOwnFeedback(userId, feedbackId);
        if (!USER_WITHDRAWABLE.contains(feedback.getStatus())) {
            throw ServiceException.of(ResultCode.CONFLICT, "当前反馈不能撤回");
        }
        transitionOwn(feedback, userId, expectedVersion, FeedbackStatus.WITHDRAWN);
        return getOwnFeedback(userId, feedbackId);
    }

    @Override
    @Transactional(readOnly = true)
    public long countOwnUnread(Long userId) {
        requireRead();
        List<UserFeedbackEntity> rows = feedbackMapper.selectList(new LambdaQueryWrapper<UserFeedbackEntity>()
                .select(UserFeedbackEntity::getUserUnreadCount)
                .eq(UserFeedbackEntity::getUserId, userId)
                .gt(UserFeedbackEntity::getUserUnreadCount, 0));
        return rows.stream().map(UserFeedbackEntity::getUserUnreadCount)
                .filter(Objects::nonNull).mapToLong(Integer::longValue).sum();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<FeedbackSummaryResponse> listAdminFeedback(
            int page, int size, FeedbackStatus status, FeedbackCategory category,
            FeedbackPriority priority, FeedbackPortal sourcePortal, String keyword,
            boolean onlyMine, Long adminId, LocalDate createdFrom, LocalDate createdTo) {
        requireAdmin();
        String readKeyword = cleanOptional(keyword, 100, "搜索关键词");
        LambdaQueryWrapper<UserFeedbackEntity> query = new LambdaQueryWrapper<UserFeedbackEntity>()
                .eq(status != null, UserFeedbackEntity::getStatus, status)
                .eq(category != null, UserFeedbackEntity::getCategory, category)
                .eq(priority != null, UserFeedbackEntity::getPriority, priority)
                .eq(sourcePortal != null, UserFeedbackEntity::getSourcePortal, sourcePortal)
                .eq(onlyMine, UserFeedbackEntity::getUserId, adminId)
                .ge(createdFrom != null, UserFeedbackEntity::getCreatedAt,
                        createdFrom == null ? null : createdFrom.atStartOfDay())
                .le(createdTo != null, UserFeedbackEntity::getCreatedAt,
                        createdTo == null ? null : createdTo.atTime(LocalTime.MAX))
                .and(StringUtils.hasText(readKeyword), wrapper -> wrapper
                        .like(UserFeedbackEntity::getTitle, readKeyword)
                        .or().like(UserFeedbackEntity::getContent, readKeyword))
                .orderByDesc(UserFeedbackEntity::getUpdatedAt)
                .orderByDesc(UserFeedbackEntity::getId);
        return mapPage(feedbackMapper.selectPage(createPage(page, size), query), true);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse getAdminFeedback(Long feedbackId) {
        requireAdmin();
        UserFeedbackEntity feedback = requireFeedback(feedbackId);
        feedbackMapper.clearAdminUnread(feedbackId);
        feedback.setAdminUnreadCount(0);
        return mapDetail(feedback, true);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse claimFeedback(Long adminId, Long feedbackId, Long expectedVersion) {
        requireAdmin();
        UserFeedbackEntity feedback = requireFeedback(feedbackId);
        requireExpectedVersion(expectedVersion);
        if (feedback.getAssigneeUserId() != null && !feedback.getAssigneeUserId().equals(adminId)) {
            throw ServiceException.of(ResultCode.CONFLICT, "该反馈已被其他管理员领取");
        }
        if (isTerminal(feedback.getStatus())) {
            throw ServiceException.of(ResultCode.CONFLICT, "已结束的反馈不能领取");
        }
        FeedbackStatus nextStatus = feedback.getStatus() == FeedbackStatus.PENDING
                ? FeedbackStatus.PROCESSING : feedback.getStatus();
        updateVersioned(feedback, expectedVersion, nextStatus, null,
                true, adminId, nextStatus != feedback.getStatus(), false,
                false, true, null, false, null, false);
        addEvent(feedbackId, adminId, FeedbackEventType.CLAIMED,
                feedback.getAssigneeUserId() == null ? null : feedback.getAssigneeUserId().toString(),
                adminId.toString(), null, false);
        if (nextStatus != feedback.getStatus()) {
            addEvent(feedbackId, adminId, FeedbackEventType.STATUS_CHANGED,
                    feedback.getStatus().name(), nextStatus.name(), null, true);
        }
        return getAdminFeedback(feedbackId);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse updateAdminFeedback(
            Long adminId, Long feedbackId, AdminFeedbackUpdateRequest request) {
        requireAdmin();
        UserFeedbackEntity feedback = requireFeedback(feedbackId);
        requireExpectedVersion(request == null ? null : request.getExpectedVersion());
        FeedbackStatus nextStatus = request.getStatus() == null ? feedback.getStatus() : request.getStatus();
        FeedbackPriority nextPriority = request.getPriority() == null
                ? feedback.getPriority() : request.getPriority();
        if (nextStatus == feedback.getStatus() && nextPriority == feedback.getPriority()) {
            return getAdminFeedback(feedbackId);
        }
        validateAdminTransition(feedback.getStatus(), nextStatus);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime resolvedAt = nextStatus == FeedbackStatus.RESOLVED ? now : null;
        LocalDateTime closedAt = nextStatus == FeedbackStatus.CLOSED ? now : null;
        boolean clearResolved = nextStatus != FeedbackStatus.RESOLVED && nextStatus != FeedbackStatus.CLOSED;
        boolean clearClosed = nextStatus != FeedbackStatus.CLOSED;
        updateVersioned(feedback, request.getExpectedVersion(), nextStatus, nextPriority,
                false, null, nextStatus != feedback.getStatus(), false,
                false, true, resolvedAt, clearResolved, closedAt, clearClosed);
        if (nextStatus != feedback.getStatus()) {
            addEvent(feedbackId, adminId, FeedbackEventType.STATUS_CHANGED,
                    feedback.getStatus().name(), nextStatus.name(), null, true);
        }
        if (nextPriority != feedback.getPriority()) {
            addEvent(feedbackId, adminId, FeedbackEventType.PRIORITY_CHANGED,
                    feedback.getPriority().name(), nextPriority.name(), null, false);
        }
        return getAdminFeedback(feedbackId);
    }

    @Override
    @Transactional
    public FeedbackDetailResponse addAdminMessage(
            Long adminId, Long feedbackId, FeedbackMessageRequest request, boolean internal) {
        requireAdmin();
        UserFeedbackEntity feedback = requireFeedback(feedbackId);
        requireExpectedVersion(request == null ? null : request.getExpectedVersion());
        if (feedback.getStatus() == FeedbackStatus.WITHDRAWN) {
            throw ServiceException.of(ResultCode.CONFLICT, "用户已撤回该反馈");
        }
        String content = cleanRequired(request.getContent(), internal ? 1000 : 4000,
                internal ? "内部备注" : "回复内容");
        FeedbackStatus nextStatus = !internal && feedback.getStatus() == FeedbackStatus.PENDING
                ? FeedbackStatus.PROCESSING : feedback.getStatus();
        updateVersioned(feedback, request.getExpectedVersion(), nextStatus, null,
                false, null, !internal, false, false, true,
                null, false, null, false);
        addMessage(feedbackId, adminId, FeedbackAuthorType.ADMIN, content, internal);
        addEvent(feedbackId, adminId,
                internal ? FeedbackEventType.INTERNAL_NOTE_ADDED : FeedbackEventType.ADMIN_REPLIED,
                null, null, internal ? content : null, !internal);
        if (nextStatus != feedback.getStatus()) {
            addEvent(feedbackId, adminId, FeedbackEventType.STATUS_CHANGED,
                    feedback.getStatus().name(), nextStatus.name(), null, true);
        }
        return getAdminFeedback(feedbackId);
    }

    @Override
    @Transactional(readOnly = true)
    public long countAdminUnread() {
        requireAdmin();
        List<UserFeedbackEntity> rows = feedbackMapper.selectList(new LambdaQueryWrapper<UserFeedbackEntity>()
                .select(UserFeedbackEntity::getAdminUnreadCount)
                .gt(UserFeedbackEntity::getAdminUnreadCount, 0));
        return rows.stream().map(UserFeedbackEntity::getAdminUnreadCount)
                .filter(Objects::nonNull).mapToLong(Integer::longValue).sum();
    }

    @Override
    @Transactional(readOnly = true)
    public FeedbackAttachmentDownload loadOwnAttachment(
            Long userId, Long feedbackId, Long attachmentId) {
        requireRead();
        requireOwnFeedback(userId, feedbackId);
        return loadAttachment(feedbackId, attachmentId);
    }

    @Override
    @Transactional(readOnly = true)
    public FeedbackAttachmentDownload loadAdminAttachment(Long feedbackId, Long attachmentId) {
        requireAdmin();
        requireFeedback(feedbackId);
        return loadAttachment(feedbackId, attachmentId);
    }

    private void transitionOwn(
            UserFeedbackEntity feedback, Long userId, Long expectedVersion, FeedbackStatus nextStatus) {
        requireExpectedVersion(expectedVersion);
        LocalDateTime now = LocalDateTime.now();
        updateVersioned(feedback, expectedVersion, nextStatus, null,
                false, null, false, true, true, false,
                nextStatus == FeedbackStatus.RESOLVED ? now : null,
                nextStatus != FeedbackStatus.RESOLVED && nextStatus != FeedbackStatus.CLOSED,
                nextStatus == FeedbackStatus.CLOSED ? now : null,
                nextStatus != FeedbackStatus.CLOSED);
        addEvent(feedback.getId(), userId, FeedbackEventType.STATUS_CHANGED,
                feedback.getStatus().name(), nextStatus.name(), null, true);
    }

    private void updateVersioned(
            UserFeedbackEntity feedback, Long expectedVersion, FeedbackStatus status,
            FeedbackPriority priority, boolean assign, Long assigneeUserId,
            boolean incrementUserUnread, boolean incrementAdminUnread,
            boolean clearUserUnread, boolean clearAdminUnread,
            LocalDateTime resolvedAt, boolean clearResolvedAt,
            LocalDateTime closedAt, boolean clearClosedAt) {
        int changed = feedbackMapper.updateWithVersion(
                feedback.getId(), expectedVersion, status, priority, assign, assigneeUserId,
                incrementUserUnread, incrementAdminUnread, clearUserUnread, clearAdminUnread,
                resolvedAt, clearResolvedAt, closedAt, clearClosedAt, LocalDateTime.now());
        if (changed != 1) {
            throw ServiceException.of(ResultCode.CONFLICT,
                    "反馈已被其他操作更新，请刷新后重试");
        }
    }

    private void saveAttachments(Long feedbackId, Long userId, List<MultipartFile> files) {
        if (files.isEmpty()) return;
        List<String> storedPaths = new ArrayList<>();
        try {
            for (MultipartFile file : files) {
                String storagePath = fileStorageService.store(file, "feedback/" + feedbackId);
                storedPaths.add(storagePath);
                FeedbackAttachmentEntity attachment = new FeedbackAttachmentEntity();
                attachment.setFeedbackId(feedbackId);
                attachment.setUploaderUserId(userId);
                attachment.setOriginalName(safeFilename(file.getOriginalFilename()));
                attachment.setStoragePath(storagePath);
                attachment.setFileSize(file.getSize());
                attachment.setMimeType(file.getContentType().toLowerCase());
                attachment.setSha256(sha256(file));
                attachmentMapper.insert(attachment);
            }
        } catch (RuntimeException error) {
            storedPaths.forEach(fileStorageService::deleteFile);
            throw error;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != TransactionSynchronization.STATUS_COMMITTED) {
                        storedPaths.forEach(fileStorageService::deleteFile);
                    }
                }
            });
        }
    }

    private void validateFiles(List<MultipartFile> files) {
        if (files.isEmpty()) return;
        if (!properties.isAttachmentsEnabled()) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "反馈附件功能尚未开放");
        }
        if (files.size() > properties.getMaxAttachments()) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    "最多上传 " + properties.getMaxAttachments() + " 张截图");
        }
        long total = 0;
        for (MultipartFile file : files) {
            total += file.getSize();
            if (file.getSize() <= 0 || file.getSize() > properties.getMaxAttachmentBytes()) {
                throw ServiceException.of(ResultCode.VALIDATE_FAILED, "单张截图不能超过 5MB");
            }
            String filename = safeFilename(file.getOriginalFilename());
            int dot = filename.lastIndexOf('.');
            String extension = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase();
            String mimeType = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
            if (!IMAGE_EXTENSIONS.contains(extension) || !IMAGE_MIME_TYPES.contains(mimeType)
                    || (mimeType.equals("image/png") && !extension.equals("png"))
                    || (mimeType.equals("image/jpeg") && extension.equals("png"))) {
                throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图仅支持 PNG、JPG 或 JPEG");
            }
            try (ImageInputStream input = ImageIO.createImageInputStream(file.getInputStream())) {
                if (input == null) {
                    throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图内容无法读取");
                }
                Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) {
                    throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图内容无效");
                }
                ImageReader reader = readers.next();
                try {
                    reader.setInput(input, true, true);
                    String format = reader.getFormatName().toLowerCase();
                    long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                    if (!(format.equals("png") || format.equals("jpeg") || format.equals("jpg"))
                            || pixels <= 0 || pixels > 25_000_000L) {
                        throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图内容无效或尺寸过大");
                    }
                } finally {
                    reader.dispose();
                }
            } catch (IOException error) {
                throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图内容无法读取");
            }
        }
        if (total > properties.getMaxRequestAttachmentBytes()) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图总大小不能超过 10MB");
        }
    }

    private void validateCreateRequest(FeedbackCreateRequest request) {
        if (request == null) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "反馈内容不能为空");
        }
        if (!StringUtils.hasText(request.getRequestId())
                || !REQUEST_ID.matcher(request.getRequestId()).matches()) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "反馈请求标识无效");
        }
        if (request.getCategory() == null) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "请选择反馈类型");
        }
    }

    private void enforceSubmissionRate(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        long hourly = feedbackMapper.selectCount(new LambdaQueryWrapper<UserFeedbackEntity>()
                .eq(UserFeedbackEntity::getUserId, userId)
                .ge(UserFeedbackEntity::getCreatedAt, now.minusHours(1)));
        long daily = feedbackMapper.selectCount(new LambdaQueryWrapper<UserFeedbackEntity>()
                .eq(UserFeedbackEntity::getUserId, userId)
                .ge(UserFeedbackEntity::getCreatedAt, now.toLocalDate().atStartOfDay()));
        if (hourly >= properties.getMaxSubmissionsPerHour()
                || daily >= properties.getMaxSubmissionsPerDay()) {
            throw ServiceException.of(ResultCode.TOO_MANY_REQUESTS, "反馈提交过于频繁，请稍后再试");
        }
    }

    private UserFeedbackEntity requireOwnFeedback(Long userId, Long feedbackId) {
        validateId(feedbackId, "反馈 ID");
        UserFeedbackEntity feedback = feedbackMapper.selectOne(new LambdaQueryWrapper<UserFeedbackEntity>()
                .eq(UserFeedbackEntity::getId, feedbackId)
                .eq(UserFeedbackEntity::getUserId, userId)
                .last("LIMIT 1"));
        if (feedback == null) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "反馈不存在");
        }
        return feedback;
    }

    private UserFeedbackEntity requireFeedback(Long feedbackId) {
        validateId(feedbackId, "反馈 ID");
        UserFeedbackEntity feedback = feedbackMapper.selectById(feedbackId);
        if (feedback == null) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "反馈不存在");
        }
        return feedback;
    }

    private FeedbackAttachmentDownload loadAttachment(Long feedbackId, Long attachmentId) {
        FeedbackAttachmentEntity attachment = attachmentMapper.selectOne(
                new LambdaQueryWrapper<FeedbackAttachmentEntity>()
                        .eq(FeedbackAttachmentEntity::getId, attachmentId)
                        .eq(FeedbackAttachmentEntity::getFeedbackId, feedbackId)
                        .last("LIMIT 1"));
        if (attachment == null) {
            throw ServiceException.of(ResultCode.NOT_FOUND, "反馈附件不存在");
        }
        return new FeedbackAttachmentDownload(
                attachment, fileStorageService.loadAsResource(attachment.getStoragePath()));
    }

    private PageResult<FeedbackSummaryResponse> mapPage(Page<UserFeedbackEntity> page, boolean admin) {
        PageResult<FeedbackSummaryResponse> result = new PageResult<>(
                page.getTotal(), (int) page.getCurrent(), (int) page.getSize());
        page.getRecords().forEach(item -> result.add(mapSummary(item, admin)));
        return result;
    }

    private FeedbackDetailResponse mapDetail(UserFeedbackEntity feedback, boolean admin) {
        List<FeedbackAttachmentResponse> attachments = attachmentMapper.selectList(
                        new LambdaQueryWrapper<FeedbackAttachmentEntity>()
                                .eq(FeedbackAttachmentEntity::getFeedbackId, feedback.getId())
                                .orderByAsc(FeedbackAttachmentEntity::getCreatedAt)
                                .orderByAsc(FeedbackAttachmentEntity::getId)).stream()
                .map(item -> new FeedbackAttachmentResponse(
                        item.getId().toString(), item.getOriginalName(), item.getFileSize(),
                        item.getMimeType(), item.getCreatedAt()))
                .toList();
        List<FeedbackMessageResponse> messages = messageMapper.selectList(
                        new LambdaQueryWrapper<FeedbackMessageEntity>()
                                .eq(FeedbackMessageEntity::getFeedbackId, feedback.getId())
                                .eq(!admin, FeedbackMessageEntity::getInternal, false)
                                .orderByAsc(FeedbackMessageEntity::getCreatedAt)
                                .orderByAsc(FeedbackMessageEntity::getId)).stream()
                .map(item -> new FeedbackMessageResponse(
                        item.getId().toString(), item.getAuthorUserId().toString(),
                        userName(item.getAuthorUserId()), item.getAuthorType(), item.getContent(),
                        Boolean.TRUE.equals(item.getInternal()), item.getCreatedAt()))
                .toList();
        List<FeedbackEventResponse> events = eventMapper.selectList(
                        new LambdaQueryWrapper<FeedbackEventEntity>()
                                .eq(FeedbackEventEntity::getFeedbackId, feedback.getId())
                                .eq(!admin, FeedbackEventEntity::getUserVisible, true)
                                .orderByAsc(FeedbackEventEntity::getCreatedAt)
                                .orderByAsc(FeedbackEventEntity::getId)).stream()
                .map(item -> new FeedbackEventResponse(
                        item.getId().toString(),
                        admin ? item.getOperatorUserId().toString() : null,
                        admin ? userName(item.getOperatorUserId()) : null,
                        item.getEventType(), item.getBeforeValue(),
                        item.getAfterValue(), item.getNote(), item.getCreatedAt()))
                .toList();
        return new FeedbackDetailResponse(
                mapSummary(feedback, admin), feedback.getContent(), feedback.getContact(),
                feedback.getSourceRoute(), attachments, messages, events);
    }

    private FeedbackSummaryResponse mapSummary(UserFeedbackEntity feedback, boolean admin) {
        String content = feedback.getContent() == null ? "" : feedback.getContent();
        String preview = content.length() <= 120 ? content : content.substring(0, 120) + "…";
        int unread = admin ? nullSafe(feedback.getAdminUnreadCount())
                : nullSafe(feedback.getUserUnreadCount());
        return new FeedbackSummaryResponse(
                feedback.getId().toString(), feedback.getUserId().toString(),
                userName(feedback.getUserId()), feedback.getSubmitterRoleSnapshot(),
                feedback.getCategory(), feedback.getTitle(), preview, feedback.getStatus(),
                feedback.getPriority(), feedback.getSourcePortal(), feedback.getSourceModule(),
                !admin || feedback.getAssigneeUserId() == null ? null : feedback.getAssigneeUserId().toString(),
                !admin || feedback.getAssigneeUserId() == null ? null : userName(feedback.getAssigneeUserId()),
                feedback.getVersion() == null ? 0 : feedback.getVersion(), unread,
                feedback.getCreatedAt(), feedback.getUpdatedAt(),
                feedback.getResolvedAt(), feedback.getClosedAt());
    }

    private String userName(Long userId) {
        UserResponse user = userService.getUserById(userId);
        if (user == null) return "未知用户";
        if (StringUtils.hasText(user.getRealName())) return user.getRealName();
        if (StringUtils.hasText(user.getUsername())) return user.getUsername();
        return "用户 " + userId;
    }

    private void addMessage(
            Long feedbackId, Long authorId, FeedbackAuthorType authorType,
            String content, boolean internal) {
        FeedbackMessageEntity message = new FeedbackMessageEntity();
        message.setFeedbackId(feedbackId);
        message.setAuthorUserId(authorId);
        message.setAuthorType(authorType);
        message.setContent(content);
        message.setInternal(internal);
        messageMapper.insert(message);
    }

    private void addEvent(
            Long feedbackId, Long operatorId, FeedbackEventType eventType,
            String beforeValue, String afterValue, String note, boolean userVisible) {
        FeedbackEventEntity event = new FeedbackEventEntity();
        event.setFeedbackId(feedbackId);
        event.setOperatorUserId(operatorId);
        event.setEventType(eventType);
        event.setBeforeValue(beforeValue);
        event.setAfterValue(afterValue);
        event.setNote(note);
        event.setUserVisible(userVisible);
        eventMapper.insert(event);
    }

    private void validateAdminTransition(FeedbackStatus current, FeedbackStatus next) {
        if (current == next) return;
        boolean valid = switch (current) {
            case PENDING -> Set.of(FeedbackStatus.PROCESSING, FeedbackStatus.REJECTED).contains(next);
            case PROCESSING -> Set.of(FeedbackStatus.WAITING_USER, FeedbackStatus.RESOLVED,
                    FeedbackStatus.REJECTED).contains(next);
            case WAITING_USER -> Set.of(FeedbackStatus.PROCESSING, FeedbackStatus.RESOLVED,
                    FeedbackStatus.REJECTED).contains(next);
            case RESOLVED -> Set.of(FeedbackStatus.PROCESSING, FeedbackStatus.CLOSED).contains(next);
            case CLOSED -> next == FeedbackStatus.PROCESSING;
            case REJECTED -> next == FeedbackStatus.PROCESSING;
            case WITHDRAWN -> false;
        };
        if (!valid) {
            throw ServiceException.of(ResultCode.CONFLICT,
                    "不能从 " + current + " 变更为 " + next);
        }
    }

    private boolean isTerminal(FeedbackStatus status) {
        return status == FeedbackStatus.CLOSED || status == FeedbackStatus.REJECTED
                || status == FeedbackStatus.WITHDRAWN;
    }

    private void requireRead() {
        if (!properties.isReadEnabled()) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "用户反馈功能尚未开放");
        }
    }

    private void requireWrite() {
        requireRead();
        if (!properties.isWriteEnabled()) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "用户反馈提交功能暂不可用");
        }
    }

    private void requireAdmin() {
        requireRead();
        if (!properties.isAdminEnabled()) {
            throw ServiceException.of(ResultCode.FORBIDDEN, "反馈管理功能尚未开放");
        }
    }

    private void requireExpectedVersion(Long version) {
        if (version == null || version < 0) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "反馈版本不能为空");
        }
    }

    private void validateId(Long id, String name) {
        if (id == null || id <= 0) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, name + " 必须为正整数");
        }
    }

    private String cleanRequired(String value, int maxLength, String name) {
        String cleaned = value == null ? "" : value.trim();
        if (cleaned.isEmpty()) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, name + "不能为空");
        }
        if (cleaned.length() > maxLength) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    name + "不能超过 " + maxLength + " 个字符");
        }
        return cleaned;
    }

    private String cleanOptional(String value, int maxLength, String name) {
        if (!StringUtils.hasText(value)) return null;
        String cleaned = value.trim();
        if (cleaned.length() > maxLength) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED,
                    name + "不能超过 " + maxLength + " 个字符");
        }
        return cleaned;
    }

    private String cleanRoute(String route) {
        String cleaned = cleanOptional(route, 256, "来源页面");
        if (cleaned == null) return null;
        int query = cleaned.indexOf('?');
        if (query >= 0) cleaned = cleaned.substring(0, query);
        if (!(cleaned.startsWith("#/") || cleaned.startsWith("/"))) return null;
        return cleaned;
    }

    private String safeFilename(String filename) {
        if (!StringUtils.hasText(filename)) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图文件名无效");
        }
        String cleaned;
        try {
            cleaned = Path.of(filename).getFileName().toString();
        } catch (InvalidPathException error) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图文件名无效");
        }
        if (cleaned.length() > 255) {
            throw ServiceException.of(ResultCode.VALIDATE_FAILED, "截图文件名过长");
        }
        return cleaned;
    }

    private String sha256(MultipartFile file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(file.getBytes()));
        } catch (NoSuchAlgorithmException | IOException error) {
            throw ServiceException.of(ResultCode.INTERNAL_SERVER_ERROR, "截图校验失败");
        }
    }

    private int nullSafe(Integer value) {
        return value == null ? 0 : value;
    }
}
