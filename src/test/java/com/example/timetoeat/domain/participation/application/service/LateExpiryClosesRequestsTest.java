package com.example.timetoeat.domain.participation.application.service;

import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.participation.application.port.out.SaveParticipation;
import com.example.timetoeat.domain.participation.request.PendingJoinRequestCloser;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.event.PostExpiredEvent;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** #501: 스케줄러보다 참여 요청이 먼저 와서 만료시킬 때도 기다리던 승인제 신청을 닫는다. */
class LateExpiryClosesRequestsTest {

    @Test
    void joinAfterDeadlineExpiresPostAndClosesPendingRequests() {
        LoadPost loadPost = mock(LoadPost.class);
        SavePost savePost = mock(SavePost.class);
        PublishPostEvent publish = mock(PublishPostEvent.class);
        PendingJoinRequestCloser closer = mock(PendingJoinRequestCloser.class);
        LocalDateTime expiredAt = LocalDateTime.now().minusMinutes(1);
        when(loadPost.findForUpdate(any())).thenReturn(Post.withId(PostId.of(9L), new MemberId(1L), 3, Status.OPEN,
                expiredAt.minusHours(2), expiredAt, expiredAt.plusDays(1), "강남역", "점심", null));
        when(savePost.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(closer.closeAll(eq(9L), eq("강남역"), eq(true), any())).thenReturn(1);

        LoadParticipation loadParticipation = mock(LoadParticipation.class);
        when(loadParticipation.getParticipationByPostId(any())).thenReturn(com.example.timetoeat.domain.participation.domain.Participation.empty(PostId.of(9L)));
        var manager = new ParticipationTransactionManager(loadPost, loadParticipation,
                mock(SaveParticipation.class), savePost, publish, mock(ApplicationEventPublisher.class),
                mock(com.example.timetoeat.domain.post.adap.out.persistence.PostRepository.class),
                mock(com.example.timetoeat.domain.member.repository.MemberJpaRepository.class),
                mock(com.example.timetoeat.domain.participation.request.JoinRequestRepository.class),
                mock(com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository.class),
                closer, mock(com.example.timetoeat.domain.post.application.service.MealTimeOverlapGuard.class),
                mock(com.example.timetoeat.domain.block.service.BlockQueryService.class));

        assertThat(manager.apply(new MemberId(2L), PostId.of(9L))).isNull(); // 호출한 쪽이 410

        verify(closer).closeAll(eq(9L), eq("강남역"), eq(true), any());
        verify(publish).publish(argThat(e -> e instanceof PostExpiredEvent x && x.closedRequestCount() == 1));
    }
}
