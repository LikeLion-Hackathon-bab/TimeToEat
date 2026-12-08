package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.notification.event.NotificationEvents;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.application.port.dto.response.PostRes;
import com.example.timetoeat.domain.post.application.port.in.command.UpdatePostCommand;
import com.example.timetoeat.domain.post.application.port.in.usecase.EditPostUseCase;
import com.example.timetoeat.domain.post.application.port.in.usecase.GetPostUseCase;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 공고 수정·취소(E2E-11).
 *
 * 수정: 작성자만, 모집 중(OPEN이고 마감 시각 전)일 때만. version 이 다르면 409(다른 곳에서 먼저 고침).
 *   시간·장소를 바꾸면 이미 참여한 사람의 참여를 풀고 알린다. 바뀐 약속에 동의한 적이 없으므로
 *   다시 참여해야 인원에 들어간다(동의 전 확정 금지). 메시지·인원만 바꾸면 참여는 그대로다.
 *   인원은 지금 참여자 수보다 커야 한다(같거나 작으면 409, 바로 모으려면 '공고 마감하기').
 * 취소: 작성자만, 확정된 약속(confirmed_meeting)이 없을 때. 상태는 CANCELED로 끝나고 다시 열리지 않는다.
 *   참여자에게 알리고, 마감 뒤 대기실이 있었으면 Socket 방을 닫는다. 확정된 약속 취소는 약속 쪽 기능이다.
 *
 * 오류 사유는 다른 공고 API처럼 합니다체로 두고 Client가 화면 문구로 바꾼다(serverCopy.ts).
 * 지난 만날 시간만 작성 API(#313)와 같은 문장을 쓴다.
 *
 * 잠금: 공고 행을 FOR UPDATE로 먼저 잡는다. 참여·마감·만료·대기실 나가기와 같은 행에서 차례로 처리된다.
 */
@Service
@RequiredArgsConstructor
public class PostEditService implements EditPostUseCase {

    private final LoadPost loadPost;
    private final SavePost savePost;
    private final GetPostUseCase getPost;
    private final ParticipationRepository participations;
    private final MatchingPostService socket;
    private final ApplicationEventPublisher events;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final com.example.timetoeat.domain.participation.request.JoinRequestRepository joinRequests;
    private final MealTimeOverlapGuard overlap;
    private final com.example.timetoeat.domain.member.repository.MemberJpaRepository members;

    @Override
    @Transactional
    public PostRes update(MemberId memberId, PostId postId, UpdatePostCommand c) {
        // 시간을 바꾸면 같은 시간대 검사가 회원 행과 그 회원의 공고를 잠근다. 회원 → 공고 순을 지키려고 먼저 잡는다
        if (c.meetingAt() != null) members.findByIdForUpdate(memberId.getId());
        Post post = loadPost.findForUpdate(postId);
        if (!post.isOwnedBy(memberId)) throw error(HttpStatus.FORBIDDEN, "공고를 수정할 권한이 없습니다.");
        LocalDateTime now = LocalDateTime.now(clock);
        if (post.getStatus() != Status.OPEN || !post.getExpiredAt().isAfter(now))
            throw error(HttpStatus.CONFLICT, "모집 중인 공고만 수정할 수 있습니다.");
        if (post.getVersion() != c.version())
            throw error(HttpStatus.CONFLICT, "다른 곳에서 공고가 먼저 수정되었습니다.");

        String message = c.message() == null ? post.getMessage() : c.message().trim();
        // 저장된 값에 앞뒤 공백이 있어도 같은 장소를 다시 보내면 바뀐 것으로 보지 않는다(참여가 풀리지 않게)
        String location = c.location() == null || c.location().trim().equals(post.getLocation().trim())
                ? post.getLocation() : c.location().trim();
        LocalDateTime meetingAt = c.meetingAt() == null ? post.getMeetingAt() : c.meetingAt();
        int targetCount = c.targetCount() == null ? post.getTargetCount() : c.targetCount();
        if (c.meetingAt() != null && !meetingAt.isAfter(now))
            throw error(HttpStatus.BAD_REQUEST, "만날 시간이 이미 지났어요. 시간을 다시 골라 주세요.");
        // 시간을 바꿀 때는 작성과 같은 범위만(N-B2). 그대로 두면 이미 정한 시간이라 다시 보지 않는다
        if (!meetingAt.equals(post.getMeetingAt())) {
            if (com.example.timetoeat.domain.post.domain.RecruitWindow.tooSoon(now, meetingAt))
                throw error(HttpStatus.BAD_REQUEST, com.example.timetoeat.domain.post.domain.RecruitWindow.TOO_SOON);
            if (com.example.timetoeat.domain.post.domain.RecruitWindow.tooFar(now, meetingAt))
                throw error(HttpStatus.BAD_REQUEST, com.example.timetoeat.domain.post.domain.RecruitWindow.TOO_FAR);
        }

        // 시간을 옮겨 내가 참여한 다른 밥약과 겹치면 막는다(N-B1)
        if (!meetingAt.equals(post.getMeetingAt()))
            overlap.requireFree(memberId.getId(), meetingAt, postId.getId(), MealTimeOverlapGuard.OVERLAP);
        boolean scheduleChanged = !meetingAt.equals(post.getMeetingAt()) || !location.equals(post.getLocation());
        List<Long> joined = participations.findAllByPostId(postId.getId()).stream()
                .map(p -> p.getMember().getId()).toList();
        // 시간·장소가 바뀌면 참여가 풀리므로 인원은 0명 기준으로 본다
        int staying = scheduleChanged ? 0 : joined.size();
        if (targetCount <= staying)
            throw error(HttpStatus.CONFLICT, "모집 인원은 지금 참여한 인원보다 많아야 합니다.");

        boolean same = message.equals(post.getMessage()) && !scheduleChanged && targetCount == post.getTargetCount();
        if (same) return getPost.getPost(postId, memberId.getId()); // 바뀐 것이 없으면 버전도 그대로

        Post saved = savePost.save(post.edit(message, meetingAt, location, targetCount));
        // 승인제 대기 신청도 바뀐 약속에 신청한 적이 없으므로 함께 풀고 같은 알림을 보낸다(E2E-12)
        List<Long> pending = scheduleChanged ? joinRequests.findPendingMemberIds(postId.getId()) : List.of();
        if (!pending.isEmpty()) joinRequests.deleteAllPending(postId.getId());
        if (scheduleChanged && (!joined.isEmpty() || !pending.isEmpty())) {
            joined.forEach(m -> participations.deleteByPostAndMember(postId.getId(), m));
            List<Long> released = new java.util.ArrayList<>(joined);
            released.addAll(pending);
            events.publishEvent(new NotificationEvents.AnnouncementUpdated(
                    postId.getId(), memberId.getId(), released, post.getLocation(), saved.getVersion()));
        }
        // 참여가 풀렸거나 인원을 늘려 자리가 생겼으면 빈자리 알림(E2E-12). 실제 남은 자리는 받는 쪽이 다시 센다
        if ((scheduleChanged && !joined.isEmpty()) || targetCount > post.getTargetCount())
            events.publishEvent(new NotificationEvents.SeatOpened(postId.getId()));
        return getPost.getPost(postId, memberId.getId());
    }

    @Override
    @Transactional
    public PostRes cancel(MemberId memberId, PostId postId) {
        Post post = loadPost.findForUpdate(postId);
        if (!post.isOwnedBy(memberId)) throw error(HttpStatus.FORBIDDEN, "공고를 취소할 권한이 없습니다.");
        if (post.getStatus() == Status.CANCELED) return getPost.getPost(postId, memberId.getId());
        if (post.getStatus() == Status.COMPLETED || meetingConfirmed(postId.getId()))
            throw error(HttpStatus.CONFLICT, "이미 확정된 약속은 공고에서 취소할 수 없습니다.");

        List<Long> joined = participations.findAllByPostId(postId.getId()).stream()
                .map(p -> p.getMember().getId()).filter(m -> !Objects.equals(m, memberId.getId())).toList();
        boolean hadRoom = post.getStatus() == Status.CLOSED && !joined.isEmpty();
        savePost.save(post.cancel());
        if (!joined.isEmpty())
            events.publishEvent(new NotificationEvents.AnnouncementCanceled(
                    postId.getId(), memberId.getId(), joined, post.getLocation()));
        if (hadRoom) {
            long id = postId.getId();
            long owner = memberId.getId();
            afterCommit(() -> socket.closeCanceledAnnouncement(id, owner));
        }
        return getPost.getPost(postId, memberId.getId());
    }

    private boolean meetingConfirmed(long postId) {
        Integer n = jdbc.queryForObject("select count(*) from confirmed_meeting where post_id=?", Integer.class, postId);
        return n != null && n > 0;
    }

    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }

    private static void afterCommit(Runnable task) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { task.run(); }
        });
    }
}
