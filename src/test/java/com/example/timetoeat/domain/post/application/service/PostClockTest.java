package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.participation.request.PendingJoinRequestCloser;
import com.example.timetoeat.domain.post.application.port.out.DeletePost;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.domain.CloseReason;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * #585: 공고 만료 확인과 수동 마감 시각은 주입한 Clock 을 따른다.
 * 실제 현재 시각과 멀리 떨어진 고정 시계로 확인한다(시스템 시각을 섞어 쓰면 결과가 뒤집힌다).
 */
class PostClockTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final LoadPost loadPost = mock(LoadPost.class);
    private final SavePost savePost = mock(SavePost.class);
    private final PublishPostEvent publish = mock(PublishPostEvent.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);

    private PostCommandService serviceAt(LocalDateTime now) {
        when(savePost.save(any())).thenAnswer(i -> i.getArgument(0));
        return new PostCommandService(savePost, loadPost, publish, mock(DeletePost.class),
                mock(com.example.timetoeat.domain.post.adap.out.persistence.PostRepository.class),
                mock(com.example.timetoeat.domain.member.repository.MemberJpaRepository.class),
                participations, mock(PendingJoinRequestCloser.class), Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL));
    }

    private static Post open(LocalDateTime expiredAt) {
        return Post.withId(PostId.of(9L), new MemberId(1L), 3, Status.OPEN, expiredAt.minusHours(2), expiredAt,
                expiredAt.plusHours(1), "강남역", "점심", null);
    }

    @Test
    void expireUsesTheClockWhenTheClockIsAhead() {
        var now = LocalDateTime.of(2040, 1, 1, 12, 0);
        when(loadPost.findForUpdate(PostId.of(9L))).thenReturn(open(now.minusMinutes(1)));
        assertThat(serviceAt(now).expire(PostId.of(9L))).isTrue();
    }

    @Test
    void expireUsesTheClockWhenTheClockIsBehind() {
        var now = LocalDateTime.of(2020, 1, 1, 12, 0);
        when(loadPost.findForUpdate(PostId.of(9L))).thenReturn(open(now.plusMinutes(1)));
        assertThat(serviceAt(now).expire(PostId.of(9L))).isFalse();
        verifyNoInteractions(publish);
    }

    @Test
    void expireAtExactlyTheDeadline() {
        var now = LocalDateTime.of(2040, 1, 1, 12, 0);
        when(loadPost.findForUpdate(PostId.of(9L))).thenReturn(open(now));
        assertThat(serviceAt(now).expire(PostId.of(9L))).isTrue();
    }

    @Test
    void manualCloseStampsTheClockTime() {
        var now = LocalDateTime.of(2040, 1, 1, 12, 0);
        when(loadPost.findForUpdate(PostId.of(9L))).thenReturn(open(now.plusMinutes(30)));
        var friend = mock(ParticipationEntity.class);
        var m = MemberEntity.builder().id(2L).build();
        when(friend.getMember()).thenReturn(m);
        doReturn(List.of(friend)).when(participations).findAllByPostId(9L);

        serviceAt(now).close(new MemberId(1L), PostId.of(9L));

        var saved = ArgumentCaptor.forClass(Post.class);
        verify(savePost).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(Status.CLOSED);
        assertThat(saved.getValue().getExpiredAt()).isEqualTo(now);
        assertThat(saved.getValue().getCloseReason()).isEqualTo(CloseReason.MANUAL);
    }
}
