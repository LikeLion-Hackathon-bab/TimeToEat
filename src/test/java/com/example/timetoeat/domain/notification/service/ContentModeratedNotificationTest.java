package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.entity.NotificationGroup;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.event.NotificationEvents.ContentModerated;
import com.example.timetoeat.domain.report.entity.ReportReason;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 운영자가 글·댓글을 숨기거나 풀면 쓴 사람에게 알린다(E-05). 사유는 신고 종류만, 숨김 알림은 이의 제기로 이끈다. */
class ContentModeratedNotificationTest {
    private final NotificationCommandService notifications = mock(NotificationCommandService.class);
    private final NotificationTriggerRecorder recorder = new NotificationTriggerRecorder(notifications,
            new MemberNames(mock(MemberJpaRepository.class)), mock(ArticleTagRepository.class), mock(ArticleRepository.class),
            mock(JdbcTemplate.class), Clock.systemUTC());

    @Test
    void 글을_숨기면_신고_종류와_이의_제기_경로를_알린다() {
        recorder.onContentModerated(new ContentModerated(false, 8L, 8L, 3L, true, ReportReason.SPAM, 41L));
        verify(notifications).notify(3L, NotificationType.CONTENT_HIDDEN,
                "내 글이 운영정책에 따라 숨겨졌어요",
                "사유: 스팸·광고. 다른 사람에게 보이지 않아요. 잘못된 조치라면 눌러서 이의를 알려 주세요.",
                "/settings/inquiries/new?appeal=article-8",
                "CONTENT_HIDDEN:41");
    }

    @Test
    void 직접_숨긴_댓글은_운영정책_위반으로_알린다() {
        recorder.onContentModerated(new ContentModerated(true, 12L, 8L, 3L, true, null, 42L));
        verify(notifications).notify(eq(3L), eq(NotificationType.CONTENT_HIDDEN), eq("내 댓글이 운영정책에 따라 숨겨졌어요"),
                eq("사유: 운영정책 위반. 다른 사람에게 보이지 않아요. 잘못된 조치라면 눌러서 이의를 알려 주세요."),
                eq("/settings/inquiries/new?appeal=comment-12"), eq("CONTENT_HIDDEN:42"));
    }

    @Test
    void 숨김을_풀면_글로_이끈다() {
        recorder.onContentModerated(new ContentModerated(true, 12L, 8L, 3L, false, null, 43L));
        verify(notifications).notify(eq(3L), eq(NotificationType.CONTENT_RESTORED), eq("내 댓글이 다시 보여요"), anyString(),
                eq("/post/8?comment=12"), eq("CONTENT_RESTORED:43"));
    }

    @Test
    void 운영_알림은_활동_묶음이다() {
        assertEquals(NotificationGroup.ACTIVITY, NotificationType.CONTENT_HIDDEN.group());
        assertEquals(NotificationGroup.ACTIVITY, NotificationType.CONTENT_RESTORED.group());
    }
}
