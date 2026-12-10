package com.example.timetoeat.domain.participation.request;

import com.example.timetoeat.domain.notification.event.NotificationEvents;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.application.port.dto.response.PostRes;
import com.example.timetoeat.domain.post.application.port.in.usecase.GetPostUseCase;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.domain.CloseReason;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.event.PostCompletedEvent;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 승인제 공고의 신청 목록·승인·거절(E2E-12). 작성자만 할 수 있다.
 *
 * 잠금: 공고 행을 FOR UPDATE로 잡는다. 바로 참여(ParticipationTransactionManager)·마감·만료·수정·취소·대기실 나가기와
 * 같은 행에서 차례로 처리되므로 승인과 마지막 자리 참여가 동시에 와도 정원을 넘지 않는다.
 * 승인은 신청자 회원 행을 공고 행보다 먼저 잠근다(회원 → 공고, MealTimeOverlapGuard). 신청자 id는 잠그기 전에
 * 따로 짧게 읽는다(JoinRequestApplicants). 이 트랜잭션의 첫 일반 읽기가 잠금 뒤에 와야 그 사이 커밋된 참여를 센다.
 * 승인으로 인원이 차면 바로 참여와 똑같이 CLOSED(FULL) 후 매칭 완료 이벤트를 낸다.
 */
@Service
@RequiredArgsConstructor
public class JoinRequestService {

    /**
     * 승인제 신청 한 건. 작성자가 고를 수 있게 이미 공개된 프로필 정보만 더한다(N-B7):
     * bio(내 정보의 소개), meetingCount(지난 확정 밥약 수, 마이페이지와 같은 기준), friend(작성자와 친구인지).
     * 알레르기·취향·연락처처럼 프로필 상세에서도 가리는 정보는 넣지 않는다.
     */
    public record PendingRequest(Long requestId, Long memberId, String name, String profileImageUrl, LocalDateTime requestedAt,
                                 String bio, long meetingCount, boolean friend) {}

    private final PostRepository posts;
    private final LoadPost loadPost;
    private final SavePost savePost;
    private final PublishPostEvent publishPostEvent;
    private final ParticipationRepository participations;
    private final JoinRequestRepository requests;
    private final SubscriptionRepository subscriptions;
    private final com.example.timetoeat.domain.post.application.service.MealTimeOverlapGuard overlap;
    private final GetPostUseCase getPost;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final JoinRequestApplicants applicants;
    private final com.example.timetoeat.domain.member.repository.MemberJpaRepository members;
    private final org.springframework.transaction.support.TransactionTemplate tx;
    private final com.example.timetoeat.domain.plans.meeting.CompletedMeetingCounter meetingCounter;
    private final com.example.timetoeat.domain.friend.service.FriendDirectory friendDirectory;
    private final com.example.timetoeat.domain.block.service.BlockQueryService blocks;

    @Transactional(readOnly = true)
    public List<PendingRequest> pending(Long viewer, long postId) {
        PostEntity post = posts.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "공고를 찾을 수 없습니다."));
        requireOwner(post, viewer, "신청을 처리할 권한이 없습니다.");
        // 신청 뒤 차단한(또는 차단당한) 회원의 신청은 목록에서 뺀다
        var blocked = blocks.blockedEitherWay(viewer);
        var pending = requests.findByPostAndStatus(postId, JoinRequestStatus.PENDING).stream()
                .filter(r -> !blocked.contains(r.getMember().getId())).toList();
        if (pending.isEmpty()) return List.of();
        // 신청자 수와 상관없이 질의 수가 같게 묶어 읽는다
        var ids = pending.stream().map(r -> r.getMember().getId()).toList();
        var counts = meetingCounter.countByMembers(ids, LocalDateTime.now(clock));
        var friends = new java.util.HashSet<>(friendDirectory.friendIdsOf(viewer));
        return pending.stream()
                .map(r -> new PendingRequest(r.getId(), r.getMember().getId(), r.getMember().getUsername(),
                        r.getMember().getProfileImageUrl(), r.getCreatedAt(), r.getMember().getBio(),
                        counts.getOrDefault(r.getMember().getId(), 0L), friends.contains(r.getMember().getId())))
                .toList();
    }

    public PostRes approve(Long viewer, long postId, long requestId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        long applicant = applicants.of(requestId).orElseThrow(JoinRequestService::requestNotFound);
        return tx.execute(s -> approve(viewer, postId, requestId, applicant));
    }

    private PostRes approve(Long viewer, long postId, long requestId, long applicant) {
        // 회원 → 공고 순. 같은 시간대 검사가 신청자 행을 잡은 뒤 신청자의 공고를 잠그므로 공고를 먼저 잡으면 교착이 난다
        members.findByIdForUpdate(applicant);
        PostEntity post = lockOwned(viewer, postId, "신청을 처리할 권한이 없습니다.");
        JoinRequestEntity request = pendingRequest(postId, requestId);
        LocalDateTime now = LocalDateTime.now(clock);
        // 만료 시각이 지났으면(스케줄러가 1분 안에 닫는다) 승인하지 않는다
        if (post.getStatus() != Status.OPEN || !post.getExpiredAt().isAfter(now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "모집 중인 공고만 승인할 수 있습니다.");
        var joinedRows = participations.findAllByPostId(postId);
        int joined = joinedRows.size();
        // 신청 뒤 작성자와 차단 관계가 됐으면 없는 신청(404), 참여자와 차단 관계면 같은 대기실에 넣지 않는다(409)
        var blocked = blocks.blockedEitherWay(applicant);
        if (blocked.contains(viewer)) throw requestNotFound();
        if (joinedRows.stream().anyMatch(p -> blocked.contains(p.getMember().getId())))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "참여할 수 없는 신청입니다.");
        if (joined >= post.getTargetCount())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "마감되었거나 인원이 가득 찬 공고입니다.");

        // 신청 뒤 탈퇴·정지된 회원은 승인하지 않는다(탈퇴 정리에서 신청도 지우지만, 그 사이를 막는다)
        if (!request.getMember().isActive())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "탈퇴했거나 이용이 정지된 회원의 신청입니다.");
        Long member = request.getMember().getId();
        // 신청한 뒤 같은 시간대 다른 밥약에 들어갔으면 승인하지 않는다(N-B1)
        overlap.requireFree(member, post.getMeetingAt(), postId, com.example.timetoeat.domain.post.application.service.MealTimeOverlapGuard.APPLICANT_OVERLAP);
        participations.save(new ParticipationEntity(post, request.getMember()));
        request.decide(JoinRequestStatus.APPROVED, now);
        subscriptions.deleteByPostAndMember(postId, member);
        events.publishEvent(new NotificationEvents.JoinDecided(postId, requestId, member, true, post.getLocation()));
        if (joined + 1 >= post.getTargetCount()) {
            var closed = savePost.save(loadPost.findById(new PostId(postId)).close(CloseReason.FULL));
            publishPostEvent.publish(new PostCompletedEvent(closed));
        }
        return getPost.getPost(new PostId(postId), viewer);
    }

    /** 거절. 공고가 끝난 뒤에도 남은 신청을 정리할 수 있게 상태는 따지지 않는다. */
    @Transactional
    public PostRes reject(Long viewer, long postId, long requestId) {
        PostEntity post = lockOwned(viewer, postId, "신청을 처리할 권한이 없습니다.");
        JoinRequestEntity request = pendingRequest(postId, requestId);
        request.decide(JoinRequestStatus.REJECTED, LocalDateTime.now(clock));
        events.publishEvent(new NotificationEvents.JoinDecided(postId, requestId, request.getMember().getId(), false, post.getLocation()));
        return getPost.getPost(new PostId(postId), viewer);
    }

    private PostEntity lockOwned(Long viewer, long postId, String forbidden) {
        PostEntity post = posts.findForUpdate(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "공고를 찾을 수 없습니다."));
        requireOwner(post, viewer, forbidden);
        return post;
    }

    private JoinRequestEntity pendingRequest(long postId, long requestId) {
        JoinRequestEntity request = requests.findById(requestId)
                .filter(r -> r.getPost().getId().equals(postId))
                .orElseThrow(JoinRequestService::requestNotFound);
        if (request.getStatus() != JoinRequestStatus.PENDING)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 처리된 신청입니다.");
        return request;
    }

    private static ResponseStatusException requestNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "신청을 찾을 수 없습니다.");
    }

    private static void requireOwner(PostEntity post, Long viewer, String message) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (!post.getMember().getId().equals(viewer)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }
}
