package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.participation.request.PendingJoinRequestCloser;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.application.port.in.command.CreatePostCommand;
import com.example.timetoeat.domain.post.application.port.out.DeletePost;
import com.example.timetoeat.domain.post.application.port.out.LoadPost;
import com.example.timetoeat.domain.post.application.port.out.PublishPostEvent;
import com.example.timetoeat.domain.post.application.port.out.SavePost;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.RecruitWindow;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** N-B2: 공고 작성 때 모집 마감은 만나기 30분 전, 만날 시간은 40분 뒤~내일. */
class PostCreateRecruitWindowTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // 한국 시각 2026-12-05 12:00
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-05T03:00:00Z"), SEOUL);
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);

    private final SavePost savePost = mock(SavePost.class);
    private final PostRepository posts = mock(PostRepository.class);
    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final PostCommandService service = new PostCommandService(savePost, mock(LoadPost.class),
            mock(PublishPostEvent.class), mock(DeletePost.class), posts, members,
            mock(com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository.class),
            mock(PendingJoinRequestCloser.class), CLOCK);

    @BeforeEach
    void setUp() {
        when(members.findByIdForUpdate(1L)).thenReturn(Optional.of(mock(MemberEntity.class)));
        when(posts.existsOpenByMember(eq(1L), any())).thenReturn(false);
        when(savePost.save(any())).thenAnswer(inv -> {
            Post p = inv.getArgument(0);
            return Post.withId(PostId.of(5L), p.getMemberId(), p.getTargetCount(), p.getStatus(), p.getCreatedAt(),
                    p.getExpiredAt(), p.getMeetingAt(), p.getLocation(), p.getMessage(), null);
        });
    }

    private Post created(LocalDateTime meetingAt) {
        service.create(new MemberId(1L), new CreatePostCommand(3, meetingAt, "정문", "점심"));
        ArgumentCaptor<Post> saved = ArgumentCaptor.forClass(Post.class);
        verify(savePost).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void nearMeetingClosesThirtyMinutesBefore() {
        assertThat(created(NOW.plusMinutes(60)).getExpiredAt()).isEqualTo(NOW.plusMinutes(30));
    }

    @Test
    void farMeetingRecruitsTwoHours() {
        assertThat(created(NOW.plusHours(20)).getExpiredAt()).isEqualTo(NOW.plusHours(2));
    }

    @Test
    void tooSoonIs400() {
        assertThatThrownBy(() -> service.create(new MemberId(1L), new CreatePostCommand(3, NOW.plusMinutes(35), "정문", "점심")))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining(RecruitWindow.TOO_SOON);
        verify(savePost, never()).save(any());
    }

    @Test
    void dayAfterTomorrowIs400() {
        assertThatThrownBy(() -> service.create(new MemberId(1L),
                new CreatePostCommand(3, NOW.toLocalDate().plusDays(2).atTime(0, 5), "정문", "점심")))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining(RecruitWindow.TOO_FAR);
    }
}
