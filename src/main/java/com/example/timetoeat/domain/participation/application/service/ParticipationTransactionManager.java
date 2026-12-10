package com.example.timetoeat.domain.participation.application.service;

import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.participation.application.port.out.SaveParticipation;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.domain.event.PostCompletedEvent;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.participation.domain.Participation;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ParticipationTransactionManager {

    private final LoadPost loadPost;
    private final LoadParticipation loadParticipation;
    private final SaveParticipation saveParticipation;
    private final SavePost savePost;
    private final PublishPostEvent publishPostEvent;
    private final org.springframework.context.ApplicationEventPublisher events;

    private final com.example.timetoeat.domain.post.adap.out.persistence.PostRepository postRows;
    private final com.example.timetoeat.domain.member.repository.MemberJpaRepository members;
    private final com.example.timetoeat.domain.participation.request.JoinRequestRepository joinRequests;
    private final com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository subscriptions;
    private final com.example.timetoeat.domain.participation.request.PendingJoinRequestCloser pendingRequests;
    private final com.example.timetoeat.domain.post.application.service.MealTimeOverlapGuard overlap;
    private final com.example.timetoeat.domain.block.service.BlockQueryService blocks;

    /** 만료된 공고, 작성자가 정지·탈퇴한 공고면 null(호출한 쪽이 410). */
    @Transactional
    public com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase.JoinOutcome apply(MemberId memberId, PostId postId) {
        // 회원 → 공고 순으로 잠근다(MealTimeOverlapGuard). 아래 같은 시간대 검사가 이 회원의 다른 공고를 잠근다
        members.findByIdForUpdate(memberId.getId());
        Post post = loadPost.findForUpdate(postId);
        Participation participation = loadParticipation.getParticipationByPostId(post.getPostId());
        // 차단 관계(어느 쪽이든)면 만료·마감 여부보다 먼저 거른다. 작성자와 차단이면 없는 공고(404),
        // 참여자 중 차단한 사람이 있으면 같은 대기실에 넣지 않는다(409). 이미 참여 중이면 아래 409 그대로.
        if (!participation.contains(memberId)) {
            var blocked = blocks.blockedEitherWay(memberId.getId());
            if (blocked.contains(post.getMemberId().getId()))
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "공고를 찾을 수 없습니다.");
            if (participation.getMemberIds().stream().anyMatch(m -> blocked.contains(m.getId())))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "참여할 수 없는 공고입니다.");
        }
        if (post.getStatus() == com.example.timetoeat.domain.post.domain.Status.OPEN &&
                !post.getExpiredAt().isAfter(java.time.LocalDateTime.now())) {
            var expired = savePost.save(post.expire());
            // 스케줄러 만료(PostCommandService.expire)와 같이 기다리던 신청을 닫는다(#501)
            int closed = pendingRequests.closeAll(post.getPostId().getId(), post.getLocation(), true, java.time.LocalDateTime.now());
            publishPostEvent.publish(new com.example.timetoeat.domain.post.domain.event.PostExpiredEvent(expired, closed));
            return null;
        }
        if (post.isOwnedBy(memberId)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "자신의 공고에는 신청할 수 없습니다.");


        // "이미"를 넣지 않는다. Client 는 409 문구에 "이미"가 있으면 이미 참여한 것으로 본다(#249)
        if (!post.canApply(participation)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "마감되었거나 인원이 가득 찬 공고입니다.");
        }
        if (participation.contains(memberId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 신청한 공고입니다.");
        }
        // 작성자가 정지·탈퇴했으면 목록에서 빠진 공고다. 참여·신청을 받지 않는다(호출한 쪽이 410).
        // 정지 사실은 알리지 않고 만료와 같은 답을 준다. 정지를 풀면 다시 받는다
        if (members.findById(post.getMemberId().getId()).map(m -> !m.isActive()).orElse(false)) return null;
        // 같은 시간대(앞뒤 2시간)에 다른 밥약이 있으면 참여·신청을 막는다(N-B1). 회원 행은 맨 앞에서 잠갔다
        overlap.requireFree(memberId.getId(), post.getMeetingAt(), post.getPostId().getId(),
                com.example.timetoeat.domain.post.application.service.MealTimeOverlapGuard.OVERLAP);

        var postRow = postRows.findById(post.getPostId().getId()).orElseThrow();
        if (postRow.isApprovalRequired()) return request(post, postRow, memberId);

        Participation newParticipation = participation.add(memberId);
        // 참여했으니 빈자리 알림은 더 필요 없다
        subscriptions.deleteByPostAndMember(post.getPostId().getId(), memberId.getId());
        saveParticipation.save(newParticipation);
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.AnnouncementJoined( // F25: 커밋 뒤 공고 작성자 알림
                post.getPostId().getId(), post.getMemberId().getId(), memberId.getId(), post.getLocation(),
                newParticipation.getMemberIds().size(), post.getTargetCount(), post.getExpiredAt()));

        if (newParticipation.isFull(post.getTargetCount())) {
            Post closedPost = post.close(com.example.timetoeat.domain.post.domain.CloseReason.FULL);
            Post savedPost = savePost.save(closedPost);
            publishPostEvent.publish(new PostCompletedEvent(savedPost));
        }
        return com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase.JoinOutcome.JOINED;
    }

    /**
     * 승인제 공고 신청(E2E-12). 신청 행만 만들고 인원에는 넣지 않는다. 승인은 JoinRequestService.
     * 대기 중이면 409, 거절된 적이 있으면 다시 신청할 수 없다(같은 사람이 계속 조르지 않게).
     */
    private com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase.JoinOutcome request(
            Post post, com.example.timetoeat.domain.post.adap.out.persistence.PostEntity postRow, MemberId memberId) {
        var existing = joinRequests.findByPostAndMember(postRow.getId(), memberId.getId());
        if (existing.isPresent()) {
            var status = existing.get().getStatus();
            if (status == com.example.timetoeat.domain.participation.request.JoinRequestStatus.REJECTED)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "거절된 신청은 다시 보낼 수 없습니다.");
            if (status == com.example.timetoeat.domain.participation.request.JoinRequestStatus.PENDING)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 신청한 공고입니다.");
            // APPROVED 인데 참여 행이 없다 = 승인 뒤 스스로 나갔거나 시간·장소 변경으로 풀렸다. 새 신청으로 받는다.
            // 옛 행을 지우고 새 행을 만든다(알림 dedup 키가 신청 id 라 다시 알림이 가게)
            joinRequests.delete(existing.get());
            joinRequests.flush();
        }
        var member = members.findById(memberId.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "회원을 찾을 수 없습니다."));
        var saved = joinRequests.save(new com.example.timetoeat.domain.participation.request.JoinRequestEntity(
                postRow, member, java.time.LocalDateTime.now()));
        subscriptions.deleteByPostAndMember(postRow.getId(), memberId.getId());
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.JoinRequested(
                postRow.getId(), saved.getId(), post.getMemberId().getId(), memberId.getId(), post.getLocation()));
        return com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase.JoinOutcome.PENDING;
    }
}
