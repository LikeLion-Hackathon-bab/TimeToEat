package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.application.service.MatchingPostService;
import com.example.timetoeat.domain.post.domain.RecruitWindow;
import com.example.timetoeat.domain.post.domain.Status;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 대기실 "매칭 취소하기"(F46/D13).
 *
 * 공고: 참여자 본인만 나간다. 마감 뒤 작성자만 남으면 방을 해산하고, 만남 시각 전이면 공고를 다시 모집(OPEN)한다.
 * 초대: 보낸 사람·받은 사람 누구든 취소하면 초대는 CANCELLED, 방은 해산한다.
 *
 * 잠금: 공고/초대 행을 FOR UPDATE로 잡는다. 신청·마감·삭제와 같은 행에서 직렬화되고,
 * 확정 결과 INSERT는 FK 검사로 같은 부모 행에 공유 잠금을 걸기 때문에 결과 저장과도 직렬화된다.
 * 결과 존재 확인은 잠금 뒤에 한다.
 *
 * 공고 나가기는 작성자 회원 행을 공고 행보다 먼저 잠근다(회원 → 공고). 공고 작성·탈퇴·같은 시간대 검사가
 * 회원 행을 잡은 뒤 그 회원의 공고를 잠그므로, 반대 순서로 잠그면 교착이 난다.
 * 작성자 id는 잠그기 전에 따로 짧게 읽는다(PostAuthors). 이 트랜잭션의 첫 일반 읽기가 잠금 뒤에 오게 해서,
 * 잠금을 기다리는 사이 커밋된 참여·확정을 놓치지 않는다.
 */
@Service
@RequiredArgsConstructor
public class RoomLeaveService {
    private final PostRepository posts;
    private final ParticipationRepository participations;
    private final MeetingRepository meetings;
    private final InvitationRepository invitations;
    private final ConfirmedInvitationRepository invitationResults;
    private final MatchingPostService socket;
    private final Clock clock;
    private final com.example.timetoeat.domain.participation.request.JoinRequestRepository joinRequests;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final com.example.timetoeat.domain.member.repository.MemberJpaRepository members;
    private final PostAuthors authors;
    private final org.springframework.transaction.support.TransactionTemplate tx;

    public enum Outcome { LEFT, LEFT_AND_REOPENED, LEFT_AND_DISSOLVED }

    public Outcome leaveAnnouncement(Long viewer, long postId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        long authorId = authors.of(postId).orElseThrow(RoomLeaveService::postNotFound);
        return tx.execute(s -> leaveAnnouncement(viewer, postId, authorId));
    }

    private static ResponseStatusException postNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "공고를 찾을 수 없습니다.");
    }

    private Outcome leaveAnnouncement(Long viewer, long postId, long authorId) {
        // 회원 → 공고 순. 잠금 읽기라 탈퇴·정지가 먼저 커밋됐으면 그 상태를 본다(아래 isActive)
        members.findByIdForUpdate(authorId);
        var post = posts.findForUpdate(postId).orElseThrow(RoomLeaveService::postNotFound);
        if (post.getMember().getId().equals(viewer))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "작성자는 참여를 취소할 수 없습니다.");
        if (post.getStatus() == Status.COMPLETED || meetings.existsById(postId))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 확정된 밥약입니다.");
        if (post.getStatus() == Status.CANCELED) // 취소된 공고는 다시 열지 않는다
            throw new ResponseStatusException(HttpStatus.CONFLICT, "취소된 공고입니다.");
        if (participations.deleteByPostAndMember(postId, viewer) == 0) {
            // 승인제 공고에서 대기 중 신청만 있으면 신청을 거둔다(E2E-12). 인원에 없던 사람이라 자리는 그대로다
            if (joinRequests.deletePending(postId, viewer) > 0) return Outcome.LEFT;
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "참여 중인 공고가 아닙니다.");
        }
        if (post.getStatus() == Status.OPEN) {
            events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.SeatOpened(postId)); // 빈자리 알림(E2E-12)
            return Outcome.LEFT; // 아직 방이 없다
        }

        var stay = participations.findAllByPostId(postId).stream().map(p -> p.getMember().getId()).toList();
        boolean alone = stay.isEmpty();
        var round = post.getExpiredAt();
        var outcome = Outcome.LEFT;
        if (alone) {
            var now = LocalDateTime.now(clock);
            // 작성자가 탈퇴·정지됐으면 되살리지 않는다(탈퇴 정리가 방을 해산하는 중일 수 있다)
            // 모집 중인 공고는 한 사람당 1개(#461). 이 공고가 마감된 사이 작성자가 새 공고를 올렸으면 되살리지 않는다.
            // 공고 작성(PostCommandService.create)과 같은 회원 행 잠금(맨 앞에서 잡았다)으로 한 줄로 세운다
            // 다시 모집해도 공고 작성과 같이 2시간·만나기 30분 전까지만 받는다(N-B2). 10분도 못 받으면 다시 열지 않는다
            if (post.getMeetingAt() != null && RecruitWindow.canReopen(now, post.getMeetingAt()) && post.getMember().isActive()
                    // 위에서 일반 읽기로 스냅숏이 잡혔으니 잠금 읽기로 먼저 커밋된 새 공고까지 본다
                    && !posts.existsOpenByMemberLocked(authorId, now)) {
                post.setStatus(Status.OPEN);
                post.setCloseReason(null); // 다시 모집 중: 마감 사유를 지운다
                post.setExpiredAt(RecruitWindow.deadline(now, post.getMeetingAt()));
                outcome = Outcome.LEFT_AND_REOPENED;
                events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.SeatOpened(postId)); // 다시 모집: 빈자리 알림(E2E-12)
            } else {
                outcome = Outcome.LEFT_AND_DISSOLVED; // 모집할 시간이 없으면 되살리지 않는다(대기실 목록에서도 빠진다)
            }
        }
        // 남은 사람(작성자 포함)에게 누가 나갔는지 알린다(N-B5). 자리는 다시 모집하지 않는다:
        // 대기실에서 메뉴·식당을 정하는 중에 새 사람이 들어오면 정하던 것을 다시 해야 한다. 작성자만 남으면 위에서 다시 모집한다
        var receivers = new java.util.ArrayList<Long>(stay);
        receivers.add(post.getMember().getId());
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.RoomLeft(
                postId, viewer, receivers, receivers.size(), outcome.name(), post.getLocation(), round));
        boolean dissolve = alone;
        afterCommit(() -> socket.leaveAnnouncement(postId, viewer, dissolve));
        return outcome;
    }

    /** 수락된 초대 방에서 나간다. 이미 취소된 초대는 204(재전송 안전). */
    @Transactional
    public void cancelInvitation(Long viewer, long invitationId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var inv = invitations.findForUpdate(invitationId)
                .filter(i -> i.getInviter().getId().equals(viewer) || i.getInvitee().getId().equals(viewer))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."));
        if (inv.getStatus() == InvitationStatus.CANCELLED) return;
        if (inv.getStatus() != InvitationStatus.APPROVED)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "수락된 초대만 취소할 수 있습니다.");
        if (invitationResults.existsById(invitationId))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 확정된 초대입니다.");
        invitations.cancelApproved(invitationId);
        afterCommit(() -> socket.leaveInvitation(invitationId, viewer));
    }

    private static void afterCommit(Runnable task) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { task.run(); }
        });
    }
}
