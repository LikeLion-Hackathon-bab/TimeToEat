package com.example.timetoeat.domain.post.application.service;

import com.example.timetoeat.domain.participation.adap.in.dto.ParticipationSocketDto;
import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.participation.application.service.ParticipationInfoService;
import com.example.timetoeat.domain.participation.domain.Participation;
import com.example.timetoeat.domain.post.adap.in.dto.PostDetailsDto;
import com.example.timetoeat.domain.post.adap.in.dto.RecentMenuDto;
import com.example.timetoeat.domain.post.domain.CloseReason;
import com.example.timetoeat.domain.post.domain.Post;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.event.PostClosedEvent;
import com.example.timetoeat.domain.post.domain.event.PostCompletedEvent;
import com.example.timetoeat.domain.post.domain.event.PostExpiredEvent;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 마감·인원 참·만료 이벤트가 같은 모양으로 Socket 대기실을 만드는지. 만료는 참여자가 없으면 만들지 않는다. */
class WaitingRoomEventHandlersTest {
    private static final PostId POST = new PostId(7L);
    private static final MemberId AUTHOR = new MemberId(1L);
    private static final LocalDateTime MEETING = LocalDateTime.of(2026, 12, 9, 12, 30);

    private final LoadParticipation participations = mock(LoadParticipation.class);
    private final ParticipationInfoService infos = mock(ParticipationInfoService.class);
    private final RecentMenuService menus = mock(RecentMenuService.class);
    private final MatchingPostService socket = mock(MatchingPostService.class);
    private final WaitingRoomOpener rooms = new WaitingRoomOpener(participations, infos, menus, socket, new PostParsingService());

    private final List<ParticipationSocketDto> people = List.of(mock(ParticipationSocketDto.class));
    private final List<RecentMenuDto> recent = List.of(mock(RecentMenuDto.class));

    private static Post post() {
        return Post.withId(POST, AUTHOR, 3, Status.CLOSED, MEETING.minusHours(3), MEETING.minusMinutes(30), MEETING,
                "강남역", "점심 같이", CloseReason.FULL);
    }

    private Set<MemberId> joinedBy(Long... ids) {
        Set<MemberId> joined = new LinkedHashSet<>();
        for (Long id : ids) joined.add(new MemberId(id));
        when(participations.getParticipationByPostId(POST)).thenReturn(new Participation(POST, joined));
        when(infos.getParticipations(any())).thenReturn(people);
        when(menus.getRecentMenus(any())).thenReturn(recent);
        return joined;
    }

    /** 참여자 다음에 작성자를 넣은 명단으로 사람 정보·최근 메뉴를 읽고 그대로 Socket 에 보낸다. */
    private void verifyRoomSentFor(Set<MemberId> joined) {
        Set<MemberId> expected = new LinkedHashSet<>(joined);
        expected.add(AUTHOR);
        verify(infos).getParticipations(argThat(s -> List.copyOf(s).equals(List.copyOf(expected))));
        verify(menus).getRecentMenus(argThat(s -> List.copyOf(s).equals(List.copyOf(expected))));
        verify(socket).sendAnnouncement(eq(POST), eq(new PostDetailsDto("강남역", MEETING)), same(people), same(recent));
    }

    @Test
    void closedPostOpensWaitingRoomWithParticipantsThenAuthor() {
        var joined = joinedBy(3L, 2L);
        var handler = new ClosedEventHandler(rooms);
        assertThat(handler.supports(new PostClosedEvent(post()))).isTrue();
        assertThat(handler.supports(new PostCompletedEvent(post()))).isFalse();
        handler.handle(new PostClosedEvent(post()));
        verifyRoomSentFor(joined);
    }

    @Test
    void fullPostOpensWaitingRoomTheSameWay() {
        var joined = joinedBy(2L);
        var handler = new CompletedEventHandler(rooms);
        assertThat(handler.supports(new PostCompletedEvent(post()))).isTrue();
        assertThat(handler.supports(new PostExpiredEvent(post()))).isFalse();
        handler.handle(new PostCompletedEvent(post()));
        verifyRoomSentFor(joined);
    }

    @Test
    void expiredPostWithParticipantsOpensWaitingRoom() {
        var joined = joinedBy(4L, 2L, 3L);
        var handler = new ExpiredEventHandler(rooms);
        assertThat(handler.supports(new PostExpiredEvent(post(), 2))).isTrue();
        assertThat(handler.supports(new PostClosedEvent(post()))).isFalse();
        handler.handle(new PostExpiredEvent(post(), 2));
        verifyRoomSentFor(joined);
    }

    @Test
    void expiredPostWithoutParticipantsDoesNotOpenAWaitingRoom() {
        joinedBy();
        new ExpiredEventHandler(rooms).handle(new PostExpiredEvent(post()));
        verifyNoInteractions(socket, infos, menus);
    }

    @Test
    void authorAloneAfterCloseStillGetsARoomLikeBefore() {
        // 마감·인원 참은 참여자가 있을 때만 생기지만, 핸들러는 지금까지 명단을 따지지 않았다. 그 동작을 그대로 둔다
        joinedBy();
        new ClosedEventHandler(rooms).handle(new PostClosedEvent(post()));
        verifyRoomSentFor(Set.of());
    }
}
