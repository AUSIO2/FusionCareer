package com.fusioncareer;

import com.fusioncareer.config.FeedbackProperties;
import com.fusioncareer.dto.req.FeedbackCreateRequest;
import com.fusioncareer.dto.req.FeedbackMessageRequest;
import com.fusioncareer.entity.UserFeedbackEntity;
import com.fusioncareer.enums.FeedbackCategory;
import com.fusioncareer.enums.FeedbackPortal;
import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.exception.ServiceException;
import com.fusioncareer.mapper.FeedbackAttachmentMapper;
import com.fusioncareer.mapper.FeedbackEventMapper;
import com.fusioncareer.mapper.FeedbackMessageMapper;
import com.fusioncareer.mapper.UserFeedbackMapper;
import com.fusioncareer.service.FileStorageService;
import com.fusioncareer.service.UserService;
import com.fusioncareer.service.impl.FeedbackServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FeedbackServiceTest {

    @Mock private UserFeedbackMapper feedbackMapper;
    @Mock private FeedbackMessageMapper messageMapper;
    @Mock private FeedbackAttachmentMapper attachmentMapper;
    @Mock private FeedbackEventMapper eventMapper;
    @Mock private UserService userService;
    @Mock private FileStorageService fileStorageService;

    private FeedbackProperties properties;
    private FeedbackServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new FeedbackProperties();
        properties.setReadEnabled(true);
        properties.setWriteEnabled(true);
        properties.setAdminEnabled(true);
        properties.setAttachmentsEnabled(true);
        service = new FeedbackServiceImpl(
                feedbackMapper, messageMapper, attachmentMapper, eventMapper,
                userService, fileStorageService, properties);
    }

    @Test
    void administratorSubmissionRetainsAdminPortalAndSanitizesRoute() {
        UserFeedbackEntity stored = feedback(91L, 7L, FeedbackStatus.PENDING, 0L);
        when(feedbackMapper.selectOne(any())).thenReturn(null, stored);
        when(feedbackMapper.selectCount(any())).thenReturn(0L);
        when(attachmentMapper.selectList(any())).thenReturn(List.of());
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(eventMapper.selectList(any())).thenReturn(List.of());
        doAnswer(invocation -> {
            UserFeedbackEntity entity = invocation.getArgument(0);
            entity.setId(91L);
            entity.setCreatedAt(LocalDateTime.of(2026, 10, 17, 10, 0));
            entity.setUpdatedAt(entity.getCreatedAt());
            return 1;
        }).when(feedbackMapper).insert(any(UserFeedbackEntity.class));

        FeedbackCreateRequest request = createRequest();
        request.setSourcePortal(FeedbackPortal.ADMIN_PORTAL);
        request.setSourceModule("岗位管理");
        request.setSourceRoute("#/admin?token=must-not-be-stored");

        service.createFeedback(7L, UserRole.ADMIN, request, List.of());

        ArgumentCaptor<UserFeedbackEntity> captured = ArgumentCaptor.forClass(UserFeedbackEntity.class);
        verify(feedbackMapper).insert(captured.capture());
        assertThat(captured.getValue().getSourcePortal()).isEqualTo(FeedbackPortal.ADMIN_PORTAL);
        assertThat(captured.getValue().getSourceRoute()).isEqualTo("#/admin");
        assertThat(captured.getValue().getSubmitterRoleSnapshot()).isEqualTo(UserRole.ADMIN);
        verify(fileStorageService, never()).store(any(), any());
    }

    @Test
    void normalUserCannotForgeAdminPortal() {
        UserFeedbackEntity stored = feedback(92L, 8L, FeedbackStatus.PENDING, 0L);
        when(feedbackMapper.selectOne(any())).thenReturn(null, stored);
        when(feedbackMapper.selectCount(any())).thenReturn(0L);
        when(attachmentMapper.selectList(any())).thenReturn(List.of());
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(eventMapper.selectList(any())).thenReturn(List.of());
        doAnswer(invocation -> {
            ((UserFeedbackEntity) invocation.getArgument(0)).setId(92L);
            return 1;
        }).when(feedbackMapper).insert(any(UserFeedbackEntity.class));
        FeedbackCreateRequest request = createRequest();
        request.setSourcePortal(FeedbackPortal.ADMIN_PORTAL);

        service.createFeedback(8L, UserRole.NORMAL, request, List.of());

        ArgumentCaptor<UserFeedbackEntity> captured = ArgumentCaptor.forClass(UserFeedbackEntity.class);
        verify(feedbackMapper).insert(captured.capture());
        assertThat(captured.getValue().getSourcePortal()).isEqualTo(FeedbackPortal.USER_PORTAL);
        assertThat(captured.getValue().getSourceModule()).isNull();
    }

    @Test
    void normalUserCannotSubmitAdminConsoleCategory() {
        FeedbackCreateRequest request = createRequest();
        request.setCategory(FeedbackCategory.ADMIN_CONSOLE_PROBLEM);
        request.setSourcePortal(FeedbackPortal.ADMIN_PORTAL);

        assertThatThrownBy(() -> service.createFeedback(
                7L, UserRole.NORMAL, request, List.of()))
                .isInstanceOf(ServiceException.class)
                .hasMessage("管理后台问题仅管理员可提交");
        verify(feedbackMapper, never()).insert(any());
    }

    @Test
    void writeCapabilityFailsClosed() {
        properties.setWriteEnabled(false);
        assertThatThrownBy(() -> service.createFeedback(
                7L, UserRole.NORMAL, createRequest(), List.of()))
                .isInstanceOf(ServiceException.class)
                .hasMessage("用户反馈提交功能暂不可用");
        verify(feedbackMapper, never()).insert(any());
    }

    @Test
    void versionConflictPreservesReply() {
        UserFeedbackEntity stored = feedback(93L, 7L, FeedbackStatus.PROCESSING, 4L);
        when(feedbackMapper.selectOne(any())).thenReturn(stored);
        when(feedbackMapper.updateWithVersion(
                anyLong(), anyLong(), any(), isNull(), anyBoolean(), isNull(),
                anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
                isNull(), anyBoolean(), isNull(), anyBoolean(), any())).thenReturn(0);
        FeedbackMessageRequest request = new FeedbackMessageRequest();
        request.setExpectedVersion(4L);
        request.setContent("补充复现步骤");

        assertThatThrownBy(() -> service.addUserMessage(7L, 93L, request))
                .isInstanceOf(ServiceException.class)
                .hasMessage("反馈已被其他操作更新，请刷新后重试");
        verify(messageMapper, never()).insert(any());
    }

    @Test
    void rejectsForgedImageBeforeWritingDatabaseOrDisk() {
        MockMultipartFile forged = new MockMultipartFile(
                "files", "fake.png", "image/png", "not-an-image".getBytes());

        assertThatThrownBy(() -> service.createFeedback(
                7L, UserRole.NORMAL, createRequest(), List.of(forged)))
                .isInstanceOf(ServiceException.class)
                .hasMessage("截图内容无效");
        verify(feedbackMapper, never()).insert(any());
        verify(fileStorageService, never()).store(any(), any());
    }

    private FeedbackCreateRequest createRequest() {
        FeedbackCreateRequest request = new FeedbackCreateRequest();
        request.setRequestId("feedback_request_1234");
        request.setCategory(FeedbackCategory.SYSTEM_PROBLEM);
        request.setTitle("页面加载失败");
        request.setContent("打开岗位详情时页面持续加载，请协助排查。");
        request.setSourcePortal(FeedbackPortal.USER_PORTAL);
        return request;
    }

    private UserFeedbackEntity feedback(Long id, Long userId, FeedbackStatus status, Long version) {
        UserFeedbackEntity entity = new UserFeedbackEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setSubmitterRoleSnapshot(UserRole.NORMAL);
        entity.setCategory(FeedbackCategory.SYSTEM_PROBLEM);
        entity.setTitle("页面加载失败");
        entity.setContent("详情");
        entity.setStatus(status);
        entity.setPriority(FeedbackPriority.NORMAL);
        entity.setSourcePortal(FeedbackPortal.USER_PORTAL);
        entity.setVersion(version);
        entity.setUserUnreadCount(0);
        entity.setAdminUnreadCount(1);
        entity.setCreatedAt(LocalDateTime.of(2026, 10, 17, 10, 0));
        entity.setUpdatedAt(entity.getCreatedAt());
        return entity;
    }
}
