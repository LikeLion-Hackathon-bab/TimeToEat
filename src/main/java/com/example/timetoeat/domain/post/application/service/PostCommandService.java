package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.post.application.port.out.DeletePost;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.application.port.in.command.CreatePostCommand;
import com.example.timetoeat.domain.post.application.port.in.usecase.PostUseCase;
import com.example.timetoeat.domain.post.domain.CloseReason;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.RecruitWindow;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.event.PostClosedEvent;
import com.example.timetoeat.domain.post.domain.event.PostExpiredEvent;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

@RequiredArgsConstructor
@Transactional
@Service
public class PostCommandService implements PostUseCase {

    private final SavePost savePost;
    private final LoadPost loadPost;
    private final PublishPostEvent publishPostEvent;
    private final DeletePost deletePost;
    private final com.example.timetoeat.domain.post.adap.out.persistence.PostRepository postRepository;
    private final com.example.timetoeat.domain.member.repository.MemberJpaRepository memberRepository;
    private final com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository participations;
    private final com.example.timetoeat.domain.participation.request.PendingJoinRequestCloser pendingRequests;
    private final Clock clock;
    private MealTimeOverlapGuard overlap;

    /** 같은 시간대 밥약 검사(N-B1). 생성자를 바꾸지 않으려고 따로 받는다(단위 시험이 생성자를 직접 쓴다). */
    @org.springframework.beans.factory.annotation.Autowired
    void setOverlapGuard(MealTimeOverlapGuard overlap) {
        this.overlap = overlap;
    }

    @Override
    public void create(MemberId memberId, CreatePostCommand command) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime meetingAt = command.getMeetingAt();
        // 화면은 지난 시각을 고를 수 없게 막지만 API 로는 들어올 수 있어 서버에서도 막는다(400).
        if (!meetingAt.isAfter(now)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "만날 시간이 이미 지났어요. 시간을 다시 골라 주세요.");
        }
        // 모집은 만나기 30분 전에 끝난다(N-B2). 모집할 시간이 모자라거나 모레 이후면 받지 않는다
        if (RecruitWindow.tooSoon(now, meetingAt)) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, RecruitWindow.TOO_SOON);
        if (RecruitWindow.tooFar(now, meetingAt)) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, RecruitWindow.TOO_FAR);
        // 모집 중인 공고는 한 사람당 1개(#461). 나의 공고 시트·마감·취소가 1개 기준이고, 모집이 2시간뿐이라
        // 동시에 두 공고를 모으면 둘 다 지키기 어렵다. 같은 회원의 동시 요청은 회원 행 잠금으로 한 줄로 세운다.
        // 잠금이 이 트랜잭션의 첫 읽기여야 아래 일반 읽기가 먼저 커밋된 공고를 본다(MySQL 반복 읽기 스냅샷은 첫 일반 읽기에서 잡힌다).
        // 잠금 순서는 회원 → 공고다(MealTimeOverlapGuard). 대기실 나가기·탈퇴도 작성자 회원 행을 먼저 잡는다.
        memberRepository.findByIdForUpdate(memberId.getId())
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.UNAUTHORIZED));
        if (postRepository.existsOpenByMember(memberId.getId(), now)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT, "모집 중인 공고가 이미 있습니다.");
        }
        // 모집은 2시간 동안 받되, 만나기 30분 전에는 끝낸다(N-B2).
        Post post = Post.withoutId(
                memberId,
                command.getTargetCount(),
                Status.OPEN,
                now,
                RecruitWindow.deadline(now, meetingAt),
                command.getMeetingAt(),
                command.getLocation(),
                command.getMessage()
        );
        // 같은 시간대에 참여한 밥약이 있으면 올리지 않는다(N-B1)
        if (overlap != null) overlap.requireFree(memberId.getId(), meetingAt, 0L, MealTimeOverlapGuard.OVERLAP);
        Post saved = savePost.save(post);
        if (command.isApprovalRequired()) {
            postRepository.findById(saved.getPostId().getId()).ifPresent(e -> e.requireApproval());
        }
    }

    @Override
    public String close(MemberId memberId,PostId postId) {
        Post post = loadPost.findForUpdate(postId);
        if (!post.isOwnedBy(memberId)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "공고를 마감할 권한이 없습니다.");
        }
        if (post.getStatus() != Status.OPEN) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "이미 마감된 공고입니다.");
        // 모집 시간이 지난 공고는 스케줄러가 만료(EXPIRED)로 닫는다. 그 사이에 MANUAL로 바꾸지 않는다
        if (!post.getExpiredAt().isAfter(LocalDateTime.now(clock))) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "모집 시간이 끝난 공고입니다.");
        // 인원이 다 차지 않아도 마감할 수 있지만, 참여자가 없으면 함께할 사람이 없으므로 취소로 안내한다(#478).
        // 공고 행을 잠근 뒤 세므로 참가·참가 취소(같은 행 잠금)와 엇갈리지 않는다
        long joined = participations.findAllByPostId(postId.getId()).stream()
                .filter(p -> !p.getMember().getId().equals(memberId.getId())).count();
        if (joined == 0) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "참여한 친구가 없어 마감할 수 없어요. 공고를 취소해 주세요.");
        LocalDateTime now = LocalDateTime.now(clock);
        Post closedPost = post.close(CloseReason.MANUAL, now);
        Post savedPost = savePost.save(closedPost);
        // 기다리던 승인제 신청은 더 받을 수 없으니 닫고, 신청자에게 마감됐다고 알린다(커밋 뒤 발송)
        pendingRequests.closeAll(postId.getId(), post.getLocation(), false, now);
        publishPostEvent.publish(new PostClosedEvent(savedPost));
        return String.valueOf(savedPost.getPostId().getId());
    }

    @Override
    public boolean expire(PostId postId) {
        // 행 잠금(findForUpdate) 뒤 상태를 다시 본다. 참여 시 지연 만료(ParticipationTransactionManager, 410)나
        // 다른 스윕이 먼저 마감했으면 이벤트를 다시 내지 않는다(대기실 생성 중복 방지).
        Post post = loadPost.findForUpdate(postId);
        if (post.getStatus() != Status.OPEN) return false;
        LocalDateTime now = LocalDateTime.now(clock);
        if (post.getExpiredAt().isAfter(now)) return false;
        Post savedPost = savePost.save(post.expire());
        // 직접 마감과 같이 기다리던 신청을 닫고 신청자에게 알린다(#501). 참여자가 없어도 닫는다
        int closed = pendingRequests.closeAll(postId.getId(), post.getLocation(), true, now);
        publishPostEvent.publish(new PostExpiredEvent(savedPost, closed));
        return true;
    }

    // 공고 삭제: 작성자만, 모집 중(OPEN)이고 아직 참여자가 없을 때만 허용한다.
    @Override
    public void delete(MemberId memberId, PostId postId) {
        Post post = loadPost.findForUpdate(postId);
        if (!post.isOwnedBy(memberId)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "공고를 삭제할 권한이 없습니다.");
        }
        if (post.getStatus() != Status.OPEN) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "마감된 공고는 삭제할 수 없습니다.");
        if (deletePost.hasParticipants(postId)) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "참여자가 있는 공고는 삭제할 수 없습니다.");
        deletePost.delete(postId);
    }
}
