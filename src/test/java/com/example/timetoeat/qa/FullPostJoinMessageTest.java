package com.example.timetoeat.qa;

import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.participation.application.port.out.SaveParticipation;
import com.example.timetoeat.domain.participation.application.service.ParticipationTransactionManager;
import com.example.timetoeat.domain.participation.domain.Participation;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** #249: 만석·마감 409 문구에 "이미"가 없어야 Client 가 "참여 완료"로 바꾸지 않는다. */
class FullPostJoinMessageTest {

    @Test
    void 만석_공고_참여는_409이고_이미가_없다() {
        LoadPost loadPost = mock(LoadPost.class);
        LoadParticipation loadParticipation = mock(LoadParticipation.class);
        Post post = mock(Post.class);
        Participation participation = mock(Participation.class);
        when(loadPost.findForUpdate(any())).thenReturn(post);
        when(post.getStatus()).thenReturn(Status.OPEN);
        when(post.getExpiredAt()).thenReturn(LocalDateTime.now().plusDays(1));
        when(post.isOwnedBy(any())).thenReturn(false);
        when(post.getMemberId()).thenReturn(new MemberId(9L));
        when(loadParticipation.getParticipationByPostId(any())).thenReturn(participation);
        when(post.canApply(participation)).thenReturn(false);

        var manager = new ParticipationTransactionManager(loadPost, loadParticipation,
                mock(SaveParticipation.class), mock(SavePost.class), mock(PublishPostEvent.class),
                mock(ApplicationEventPublisher.class),
                mock(com.example.timetoeat.domain.post.adap.out.persistence.PostRepository.class),
                mock(com.example.timetoeat.domain.member.repository.MemberJpaRepository.class),
                mock(com.example.timetoeat.domain.participation.request.JoinRequestRepository.class),
                mock(com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository.class),
                mock(com.example.timetoeat.domain.participation.request.PendingJoinRequestCloser.class),
                mock(com.example.timetoeat.domain.post.application.service.MealTimeOverlapGuard.class),
                mock(com.example.timetoeat.domain.block.service.BlockQueryService.class));

        assertThatThrownBy(() -> manager.apply(new MemberId(1L), new PostId(2L)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getReason()).doesNotContain("이미").endsWith(".");
                });
    }
}
