package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.event.InvitationAcceptedEvent;
import com.example.timetoeat.domain.invitation.domain.event.InvitationRejectedEvent;
import com.example.timetoeat.domain.invitation.domain.event.InvitationSentEvent;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.event.PostClosedEvent;
import com.example.timetoeat.domain.post.domain.event.PostCompletedEvent;
import com.example.timetoeat.domain.post.domain.event.PostExpiredEvent;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.util.DomainEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * notification-queue 로 들어온 도메인 이벤트를 알림(§14.2)으로 바꾼다.
 * 현재 이벤트가 있는 4종만 다룬다: 초대 발송 / 초대 수락 / 초대 거절 / 밥약 매칭 완료(마감·인원 충족·만료).
 */
@Component
@RequiredArgsConstructor
public class NotificationEventRecorder {

    private final NotificationCommandService notifications;
    private final MemberJpaRepository members;
    private final LoadParticipation loadParticipation;

    /**
     * 실패하면 예외를 그대로 올린다. 리스너 재시도(application-prod.yml, 5번)가 다시 부르고,
     * 끝내 실패하면 dead-letter 큐에 남는다(RabbitDeadLetterConfig). 무한 재전달은 default-requeue-rejected=false 가 막는다.
     * 다시 불려도 이미 만든 알림은 dedupKey 로 건너뛰므로 한 사람에게 두 번 가지 않는다.
     * (예전에는 여기서 예외를 삼켜 DB가 잠깐 끊기면 메시지가 정상 처리로 끝나고 알림이 사라졌다.)
     */
    public void record(DomainEvent event) {
        if (event instanceof InvitationSentEvent e) onInvitationSent(e.invitation());
        else if (event instanceof InvitationAcceptedEvent e) onInvitationAccepted(e.invitationMatchingResult().invitation());
        else if (event instanceof InvitationRejectedEvent e) onInvitationRejected(e.invitation());
        else if (event instanceof PostClosedEvent e) onMatched(e.post());
        else if (event instanceof PostCompletedEvent e) onMatched(e.post());
        else if (event instanceof PostExpiredEvent e) onMatched(e.post());
    }

    private void onInvitationSent(Invitation inv) {
        Long id = inv.invitationId().id();
        notifications.notifyOrRepoint(inv.inviteeId().getId(), NotificationType.INVITATION_SENT,
                "식사 초대가 도착했어요",
                nameOf(inv.inviterId()) + "님이 함께 밥 먹자고 초대했어요.",
                INVITATION_URL + id,
                // 같은 사람이 같은 친구에게 한 시간 안에 다시 보내면 알림은 한 번만(취소·재전송 반복 막기). 초대장은 목록에 보인다.
                // 합칠 때는 남은 알림이 새 초대장을 가리키고 다시 안 읽음이 된다. 거절한 옛 초대장이 열리지 않게(#502).
                "INVITATION_SENT:" + inv.inviterId().getId() + ":" + inv.inviteeId().getId() + ":" + hourOf(inv.createdAt()),
                oldUrl -> invitationIdOf(oldUrl) < id);
    }

    private static final String INVITATION_URL = "/read-invitation/";

    /** 알림 주소의 초대장 번호. 모양이 다르면 0(새 초대가 이긴다). */
    static long invitationIdOf(String url) {
        if (url == null || !url.startsWith(INVITATION_URL)) return 0L;
        try {
            return Long.parseLong(url.substring(INVITATION_URL.length()));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String hourOf(java.time.LocalDateTime at) {
        return at == null ? "-" : at.truncatedTo(java.time.temporal.ChronoUnit.HOURS).toString();
    }

    private void onInvitationAccepted(Invitation inv) {
        Long id = inv.invitationId().id();
        notifications.notify(inv.inviterId().getId(), NotificationType.INVITATION_ACCEPTED,
                "초대를 수락했어요",
                nameOf(inv.inviteeId()) + "님이 초대를 수락했어요. 약속을 조율해 보세요.",
                "/invitation/waiting/" + id,
                "INVITATION_ACCEPTED:" + id);
    }

    private void onInvitationRejected(Invitation inv) {
        Long id = inv.invitationId().id();
        notifications.notify(inv.inviterId().getId(), NotificationType.INVITATION_REJECTED,
                "초대가 거절됐어요",
                nameOf(inv.inviteeId()) + "님이 이번 초대는 어렵다고 했어요.",
                "/matching",
                "INVITATION_REJECTED:" + id);
    }

    private void onMatched(Post post) {
        Long postId = post.getPostId().getId();
        Set<MemberId> receivers = new LinkedHashSet<>(loadParticipation.getParticipationByPostId(post.getPostId()).getMemberIds());
        if (receivers.isEmpty()) return; // 참여자 없는 만료 공고는 알리지 않는다
        receivers.add(post.getMemberId());
        String place = post.getLocation() == null ? "" : post.getLocation() + " ";
        for (MemberId receiver : receivers) {
            notifications.notify(receiver.getId(), NotificationType.MATCHING_COMPLETED,
                    "밥약 매칭이 완료됐어요",
                    place + "밥약 대기실에 입장해 약속을 조율해 보세요.",
                    "/announcement/waiting/" + postId,
                    "MATCHING_COMPLETED:" + postId + ":" + post.getExpiredAt() + ":" + receiver.getId()); // 재모집하면 expiredAt이 바뀌어 새 회차로 본다
        }
    }

    private String nameOf(MemberId memberId) {
        return members.findById(memberId.getId()).map(MemberEntity::getUsername).orElse("친구");
    }
}
