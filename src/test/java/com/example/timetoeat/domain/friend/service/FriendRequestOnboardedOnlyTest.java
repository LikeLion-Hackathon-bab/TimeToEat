package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.exception.FriendErrorCode;
import com.example.timetoeat.domain.friend.repository.FriendRequestRepository;
import com.example.timetoeat.domain.friend.repository.FriendshipRepository;
import com.example.timetoeat.domain.member.entity.MemberStatus;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** #500: 가입(약관·온보딩)을 마치지 않은 회원에게는 친구 요청을 보낼 수 없다. 검색에 안 보이는 회원과 같은 404. */
class FriendRequestOnboardedOnlyTest {
    private final FriendRequestRepository requests = mock(FriendRequestRepository.class);
    private final FriendDirectory directory = mock(FriendDirectory.class);
    private final BlockQueryService blocks = mock(BlockQueryService.class);
    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final FriendRequestService service = new FriendRequestService(requests, mock(FriendshipRepository.class),
            mock(FriendUnlinkService.class), directory, blocks, members, events, Clock.systemDefaultZone());

    @Test
    void 가입을_마치지_않은_회원에게는_요청을_보내지_않는다() {
        when(members.findStatusById(2L)).thenReturn(Optional.of(MemberStatus.ACTIVE));
        when(members.findOnboardedIds(List.of(2L))).thenReturn(List.of());

        var e = assertThrows(CustomException.class, () -> service.send(1L, 2L));

        assertThat(e.getBaseError()).isEqualTo(FriendErrorCode.MEMBER_NOT_FOUND);
        verify(requests, never()).saveAndFlush(any());
        verifyNoInteractions(events);
    }

    @Test
    void 가입을_마치지_않은_회원과의_관계는_없는_회원으로_답한다() {
        when(members.findStatusById(2L)).thenReturn(Optional.of(MemberStatus.ACTIVE));
        when(members.findOnboardedIds(List.of(2L))).thenReturn(List.of());

        var e = assertThrows(CustomException.class, () -> service.relation(1L, 2L));

        assertThat(e.getBaseError()).isEqualTo(FriendErrorCode.MEMBER_NOT_FOUND);
    }

    @Test
    void 가입을_마친_회원과의_관계는_그대로_답한다() {
        when(members.findStatusById(2L)).thenReturn(Optional.of(MemberStatus.ACTIVE));
        when(members.findOnboardedIds(List.of(2L))).thenReturn(List.of(2L));
        when(requests.findByPendingKey(any())).thenReturn(Optional.empty());

        assertThat(service.relation(1L, 2L).relation().name()).isEqualTo("NONE");
    }
}
