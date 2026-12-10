package com.example.timetoeat.qa;

import com.example.timetoeat.domain.post.adap.out.persistence.PostLockManager;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import com.example.timetoeat.domain.subscription.application.port.out.SaveSubscription;
import com.example.timetoeat.domain.subscription.application.service.SubscriptionService;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 사용자가 할 수 있는 동작이 500 으로 나가던 곳(#243)은 409 로 답한다. */
class BusinessConflictStatusTest {

    @Test
    void 같은_공고를_두_번_구독하면_409() {
        SaveSubscription save = mock(SaveSubscription.class);
        when(save.exists(any(), any())).thenReturn(true);
        var posts = mock(com.example.timetoeat.domain.post.adap.out.persistence.PostRepository.class);
        var owner = com.example.timetoeat.domain.member.entity.MemberEntity.builder().id(9L).build();
        var later = java.time.LocalDateTime.now().plusDays(1);
        when(posts.findById(2L)).thenReturn(java.util.Optional.of(new com.example.timetoeat.domain.post.adap.out.persistence.PostEntity(
                2L, 3, com.example.timetoeat.domain.post.domain.Status.OPEN, later.minusDays(2), later, later.minusHours(1),
                "강남역", "밥", null, owner)));
        var members = mock(com.example.timetoeat.domain.member.repository.MemberJpaRepository.class);
        when(members.findByIdForUpdate(1L)).thenReturn(java.util.Optional.of(
                com.example.timetoeat.domain.member.entity.MemberEntity.builder().id(1L).build()));
        var service = new SubscriptionService(save,
                mock(com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository.class), posts,
                mock(com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository.class),
                mock(com.example.timetoeat.domain.participation.request.JoinRequestRepository.class),
                java.time.Clock.systemDefaultZone(), members, mock(com.example.timetoeat.domain.block.service.BlockQueryService.class));

        assertThatThrownBy(() -> service.subscribe(new MemberId(1L), new PostId(2L)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    org.assertj.core.api.Assertions.assertThat(e.getStatusCode().value()).isEqualTo(409);
                    org.assertj.core.api.Assertions.assertThat(e.getReason()).isEqualTo("이미 알림을 구독한 공고입니다.");
                });
    }

    @Test
    void 참여_락을_제때_못_잡으면_409() throws Exception {
        RedissonClient redisson = mock(RedissonClient.class);
        RLock lock = mock(RLock.class);
        when(redisson.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(false);

        assertThatThrownBy(() -> new PostLockManager(redisson).lock(new PostId(2L)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        org.assertj.core.api.Assertions.assertThat(e.getStatusCode().value()).isEqualTo(409));
    }
}
