package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.event.InvitationSentEvent;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.service.MemberNames;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.service.NotificationCommandService;
import com.example.timetoeat.domain.notification.service.NotificationEventRecorder;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * #508: 탈퇴 때 내가 보낸 초대 알림을 지우는 규칙이 알림을 만들 때의 키 모양과 맞아야 한다.
 * 키는 INVITATION_SENT:{보낸 사람}:{받는 사람}:{시각}. 초대 번호로 찾아 하나도 지우지 못했다.
 */
class WithdrawalInvitationNoticeKeyTest {

    private static String inviteSentRule() {
        return WithdrawalDataEraser.STATEMENTS.stream().map(st -> st[1])
                .filter(sql -> sql.contains("type = 'INVITATION_SENT'")).findFirst().orElseThrow();
    }

    /** 규칙의 LIKE CONCAT('INVITATION_SENT:', :id, ':%') 과 같은 판단 */
    private static boolean erasedBy(String key, long withdrawnId) {
        return key.startsWith("INVITATION_SENT:" + withdrawnId + ":");
    }

    private static String recordedKey(long inviterId, long inviteeId) {
        var notifications = mock(NotificationCommandService.class);
        var recorder = new NotificationEventRecorder(notifications, new MemberNames(mock(MemberJpaRepository.class)), mock(LoadParticipation.class),
                mock(NotificationTriggerRecorder.class));
        recorder.record(new InvitationSentEvent(Invitation.withId(new InvitationId(500L), new MemberId(inviterId),
                new MemberId(inviteeId), "밥", InvitationStatus.PENDING, LocalDateTime.of(2026, 12, 5, 12, 30))));
        var key = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyOrRepoint(eq(inviteeId), eq(NotificationType.INVITATION_SENT), any(), any(), any(), key.capture(), any());
        return key.getValue();
    }

    @Test
    void 보낸_사람_id_로_시작하는_실제_키로_지운다() {
        assertThat(inviteSentRule()).contains("dedup_key LIKE CONCAT('INVITATION_SENT:', :id, ':%')")
                .doesNotContain("i.id");
        // 실제 기록 경로가 만든 키를 탈퇴자 기준으로 지운다
        assertThat(erasedBy(recordedKey(7L, 9L), 7L)).isTrue();
        // 받는 사람이 탈퇴해도 상대가 보낸 초대 알림은 이 규칙으로 지우지 않는다(받은 알림은 receiver_id 로 지운다)
        assertThat(erasedBy(recordedKey(9L, 7L), 7L)).isFalse();
        // id 가 탈퇴자 id 로 시작하는 다른 회원(77)의 알림은 남는다
        assertThat(erasedBy(recordedKey(77L, 9L), 7L)).isFalse();
    }
}
