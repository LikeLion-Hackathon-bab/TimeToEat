package com.example.timetoeat.domain.subscription.application.service;

import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.participation.request.JoinRequestRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository;
import com.example.timetoeat.domain.subscription.application.port.out.SaveSubscription;
import com.example.timetoeat.domain.subscription.application.port.in.usecase.SubscriptionUseCase;
import com.example.timetoeat.domain.subscription.domain.Subscription;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 빈자리 알림 구독(E2E-12). 참여하지 않은 사람이 모집 중인 공고에 자리가 나면 알림을 받는다.
 * 알림을 받아도 자동으로 참여하지 않는다(먼저 누르는 사람이 들어감). 보내는 쪽은 SeatAlertService.
 */
@Service
@RequiredArgsConstructor
public class SubscriptionService implements SubscriptionUseCase {

    private final SaveSubscription saveSubscription;
    private final SubscriptionRepository subscriptions;
    private final PostRepository posts;
    private final ParticipationRepository participations;
    private final JoinRequestRepository joinRequests;
    private final Clock clock;

    static final int MAX_LIVE_SUBSCRIPTIONS = 50;

    @Transactional
    @Override
    public void subscribe(MemberId memberId, PostId postId) {
        var post = posts.findById(postId.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "공고를 찾을 수 없습니다."));
        if (post.getMember().getId().equals(memberId.getId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "내 공고는 알림을 받을 수 없습니다.");
        boolean ended = post.getStatus() == Status.COMPLETED || post.getStatus() == Status.CANCELED
                || !post.getMeetingAt().isAfter(LocalDateTime.now(clock));
        if (ended) throw new ResponseStatusException(HttpStatus.CONFLICT, "모집이 끝난 공고입니다.");
        boolean joined = participations.findAllByPostId(postId.getId()).stream()
                .anyMatch(p -> p.getMember().getId().equals(memberId.getId()));
        var request = joinRequests.findByPostAndMember(postId.getId(), memberId.getId());
        if (request.isPresent() && request.get().getStatus() == com.example.timetoeat.domain.participation.request.JoinRequestStatus.REJECTED)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "거절된 공고는 알림을 받을 수 없습니다.");
        boolean requested = request.isPresent() && request.get().getStatus() == com.example.timetoeat.domain.participation.request.JoinRequestStatus.PENDING;
        if (joined || requested) throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 참여한 공고입니다.");
        if (saveSubscription.exists(memberId, postId)) {
            // 두 번 누르는 건 사용자 동작이라 500 이 아니라 409(#243)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 알림을 구독한 공고입니다.");
        }
        // 공고는 모두에게 보이므로 한 사람이 켤 수 있는 수를 막아 둔다(알림 작업이 끝없이 늘지 않게)
        if (subscriptions.countLive(memberId.getId(), LocalDateTime.now(clock)) >= MAX_LIVE_SUBSCRIPTIONS)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "빈자리 알림은 " + MAX_LIVE_SUBSCRIPTIONS + "개까지 켤 수 있습니다.");
        saveSubscription.save(new Subscription(memberId, postId));
    }

    /** 구독 끄기. 구독이 없어도 성공(여러 번 눌러도 같다). */
    @Transactional
    @Override
    public void unsubscribe(MemberId memberId, PostId postId) {
        subscriptions.deleteByPostAndMember(postId.getId(), memberId.getId());
    }
}
