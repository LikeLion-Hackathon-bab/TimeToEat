package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.participation.request.PendingJoinRequestCloser;
import com.example.timetoeat.domain.post.application.port.out.DeletePost;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.event.PostExpiredEvent;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** #501: 모집 시간이 끝나 만료될 때도 직접 마감처럼 기다리던 승인제 신청을 닫는다. */
class PostExpireClosesRequestsTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-05T03:00:00Z"), SEOUL);
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);

    private final LoadPost loadPost = mock(LoadPost.class);
    private final SavePost savePost = mock(SavePost.class);
    private final PublishPostEvent publish = mock(PublishPostEvent.class);
    private final PendingJoinRequestCloser closer = mock(PendingJoinRequestCloser.class);
    private final PostCommandService service = new PostCommandService(savePost, loadPost, publish, mock(DeletePost.class),
            mock(com.example.timetoeat.domain.post.adap.out.persistence.PostRepository.class),
            mock(com.example.timetoeat.domain.member.repository.MemberJpaRepository.class),
            mock(com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository.class),
            closer, CLOCK);

    private static Post post(Status status, LocalDateTime expiredAt) {
        return Post.withId(PostId.of(9L), new MemberId(1L), 3, status, expiredAt.minusHours(2), expiredAt,
                expiredAt.plusDays(1), "강남역", "점심", null);
    }

    @Test
    void expiringClosesPendingRequestsBeforePublishing() {
        when(loadPost.findForUpdate(PostId.of(9L))).thenReturn(post(Status.OPEN, LocalDateTime.now().minusMinutes(1)));
        when(savePost.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(closer.closeAll(9L, "강남역", true, NOW)).thenReturn(2);

        assertThat(service.expire(PostId.of(9L))).isTrue();

        InOrder order = inOrder(closer, publish);
        order.verify(closer).closeAll(9L, "강남역", true, NOW);
        // 닫은 신청 수를 작성자 알림까지 넘긴다(#501)
        order.verify(publish).publish(argThat(e -> e instanceof PostExpiredEvent x && x.closedRequestCount() == 2));
    }

    @Test
    void alreadyClosedPostTouchesNothing() {
        when(loadPost.findForUpdate(PostId.of(9L))).thenReturn(post(Status.CLOSED, LocalDateTime.now().minusMinutes(1)));
        assertThat(service.expire(PostId.of(9L))).isFalse();
        verifyNoInteractions(closer, publish);
    }
}
