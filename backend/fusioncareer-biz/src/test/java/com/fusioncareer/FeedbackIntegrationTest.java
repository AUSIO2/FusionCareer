package com.fusioncareer;

import com.fusioncareer.dto.req.AdminFeedbackUpdateRequest;
import com.fusioncareer.dto.req.FeedbackCreateRequest;
import com.fusioncareer.dto.req.FeedbackMessageRequest;
import com.fusioncareer.dto.req.UserRequest;
import com.fusioncareer.dto.res.FeedbackDetailResponse;
import com.fusioncareer.dto.res.UserResponse;
import com.fusioncareer.enums.FeedbackCategory;
import com.fusioncareer.enums.FeedbackPortal;
import com.fusioncareer.enums.FeedbackPriority;
import com.fusioncareer.enums.FeedbackStatus;
import com.fusioncareer.enums.UserRole;
import com.fusioncareer.enums.UserStatus;
import com.fusioncareer.service.FeedbackService;
import com.fusioncareer.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "feedback.read-enabled=true",
        "feedback.write-enabled=true",
        "feedback.admin-enabled=true",
        "feedback.attachments-enabled=true"
})
@Transactional
class FeedbackIntegrationTest {

    @Autowired private FeedbackService feedbackService;
    @Autowired private UserService userService;

    @Test
    void completeFeedbackConversationAndStatusFlow() {
        UserResponse user = createUser("feedback-user", UserRole.NORMAL);
        UserResponse admin = createUser("feedback-admin", UserRole.ADMIN);
        FeedbackCreateRequest create = new FeedbackCreateRequest();
        create.setRequestId(UUID.randomUUID().toString());
        create.setCategory(FeedbackCategory.SYSTEM_PROBLEM);
        create.setTitle("详情页面加载失败");
        create.setContent("进入岗位详情后持续显示加载状态");
        create.setSourcePortal(FeedbackPortal.USER_PORTAL);
        create.setSourceRoute("#/job/9223372036854775000?token=secret");

        FeedbackDetailResponse created = feedbackService.createFeedback(
                user.getId(), UserRole.NORMAL, create, List.of());
        long feedbackId = Long.parseLong(created.summary().id());
        assertThat(created.summary().status()).isEqualTo(FeedbackStatus.PENDING);
        assertThat(created.sourceRoute()).isEqualTo("#/job/9223372036854775000");

        FeedbackDetailResponse claimed = feedbackService.claimFeedback(
                admin.getId(), feedbackId, created.summary().version());
        assertThat(claimed.summary().status()).isEqualTo(FeedbackStatus.PROCESSING);
        assertThat(claimed.summary().assigneeUserId()).isEqualTo(admin.getId().toString());

        FeedbackMessageRequest adminReply = new FeedbackMessageRequest();
        adminReply.setExpectedVersion(claimed.summary().version());
        adminReply.setContent("已收到，正在排查。");
        FeedbackDetailResponse replied = feedbackService.addAdminMessage(
                admin.getId(), feedbackId, adminReply, false);
        assertThat(replied.messages()).hasSize(1);

        FeedbackMessageRequest userReply = new FeedbackMessageRequest();
        userReply.setExpectedVersion(replied.summary().version());
        userReply.setContent("补充：移动端和桌面端都会出现。");
        FeedbackDetailResponse supplemented = feedbackService.addUserMessage(
                user.getId(), feedbackId, userReply);
        assertThat(supplemented.messages()).hasSize(2);

        AdminFeedbackUpdateRequest resolve = new AdminFeedbackUpdateRequest();
        resolve.setExpectedVersion(supplemented.summary().version());
        resolve.setStatus(FeedbackStatus.RESOLVED);
        resolve.setPriority(FeedbackPriority.HIGH);
        FeedbackDetailResponse resolved = feedbackService.updateAdminFeedback(
                admin.getId(), feedbackId, resolve);
        assertThat(resolved.summary().status()).isEqualTo(FeedbackStatus.RESOLVED);
        assertThat(resolved.summary().priority()).isEqualTo(FeedbackPriority.HIGH);
        assertThat(resolved.summary().resolvedAt()).isNotNull();

        FeedbackDetailResponse closed = feedbackService.closeOwnFeedback(
                user.getId(), feedbackId, resolved.summary().version());
        assertThat(closed.summary().status()).isEqualTo(FeedbackStatus.CLOSED);
        assertThat(closed.summary().closedAt()).isNotNull();
        assertThat(closed.events()).extracting(event -> event.eventType().name())
                .contains("CREATED", "ADMIN_REPLIED", "USER_REPLIED", "STATUS_CHANGED")
                .doesNotContain("CLAIMED", "INTERNAL_NOTE_ADDED");
        assertThat(feedbackService.getAdminFeedback(feedbackId).events())
                .extracting(event -> event.eventType().name())
                .contains("CLAIMED");
    }

    private UserResponse createUser(String prefix, UserRole role) {
        String unique = prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
        UserRequest request = new UserRequest();
        request.setUsername(unique);
        request.setStudentId(unique);
        request.setRole(role);
        request.setStatus(UserStatus.NORMAL);
        return userService.createUser(request);
    }
}
