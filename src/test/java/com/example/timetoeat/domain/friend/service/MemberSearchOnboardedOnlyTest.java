package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.dto.response.MemberCardResponse;
import com.example.timetoeat.domain.friend.repository.FriendRequestRepository;
import com.example.timetoeat.domain.friend.repository.FriendUnlinkRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** #500: 카카오 로그인만 하고 약관·온보딩에서 나간 회원은 검색·친구 추천에 나오지 않는다. */
class MemberSearchOnboardedOnlyTest {
    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final FriendDirectory directory = mock(FriendDirectory.class);
    private final FriendRequestRepository requests = mock(FriendRequestRepository.class);
    private final BlockQueryService blocks = mock(BlockQueryService.class);
    private final FriendUnlinkRepository unlinks = mock(FriendUnlinkRepository.class);
    private final MemberSearchService service = new MemberSearchService(members, directory, requests, blocks,
            mock(FriendRequestService.class), unlinks, mock(MemberSearchRateLimiter.class));

    private static MemberEntity member(long id) {
        var m = MemberEntity.builder().username("회원" + id).email(id + "@a.b").build();
        ReflectionTestUtils.setField(m, "id", id);
        return m;
    }

    @Test
    @SuppressWarnings("unchecked")
    void 가입을_마치지_않은_친구의_친구는_추천하지_않는다() {
        when(directory.friendIdsOf(1L)).thenReturn(List.of(2L));
        // 3: 함께 아는 친구 1명, 가입 마침 / 4: 가입 안 마침
        when(directory.friendIdsOfMany(anyCollection())).thenReturn(java.util.Map.of(2L, List.of(1L, 3L, 4L)));
        when(blocks.blockedEitherWay(1L)).thenReturn(Set.of());
        when(unlinks.findUnlinkedIds(1L)).thenReturn(List.of());
        when(requests.findPendingInvolving(1L)).thenReturn(List.of());
        when(members.findOnboardedIds(anyCollection())).thenAnswer(inv ->
                ((Collection<Long>) inv.getArgument(0)).stream().filter(id -> id == 3L).toList());
        when(members.findAllById(anyIterable())).thenAnswer(inv -> {
            var ids = (Iterable<Long>) inv.getArgument(0);
            var out = new java.util.ArrayList<MemberEntity>();
            ids.forEach(id -> out.add(member(id)));
            return out;
        });

        List<MemberCardResponse> result = service.suggestions(1L);

        assertThat(result).extracting(MemberCardResponse::memberId).containsExactly(3L);
    }

    @Test
    void 후보가_없으면_가입_여부를_묻지_않는다() {
        when(directory.friendIdsOf(1L)).thenReturn(List.of(2L));
        when(directory.friendIdsOfMany(anyCollection())).thenReturn(java.util.Map.of(2L, List.of(1L)));
        when(blocks.blockedEitherWay(1L)).thenReturn(Set.of());
        when(unlinks.findUnlinkedIds(1L)).thenReturn(List.of());

        assertThat(service.suggestions(1L)).isEmpty();
        verify(members, never()).findOnboardedIds(any());
    }
}
