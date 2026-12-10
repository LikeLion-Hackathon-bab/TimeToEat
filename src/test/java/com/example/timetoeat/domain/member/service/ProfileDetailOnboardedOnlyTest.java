package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** V-03: 가입을 마치지 않은 회원의 프로필 상세는 주소로 직접 열어도 남에게 404. 본인과 이미 친구인 사이는 그대로. */
class ProfileDetailOnboardedOnlyTest {
    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final MemberFoodPreferenceRepository prefs = mock(MemberFoodPreferenceRepository.class);
    private final FriendDirectory friends = mock(FriendDirectory.class);
    private final AllergyVisibility allergy = mock(AllergyVisibility.class);
    private final MemberProfileQueryService service = new MemberProfileQueryService(members, prefs,
            mock(MemberCustomAllergyRepository.class), mock(MemberCustomFoodRepository.class), allergy,
            mock(MemberPreferenceProfileRepository.class), friends,
            mock(com.example.timetoeat.domain.block.service.BlockQueryService.class));

    private void target(long id) {
        MemberEntity m = mock(MemberEntity.class);
        when(m.getId()).thenReturn(id);
        when(members.findById(id)).thenReturn(Optional.of(m));
    }

    @Test
    void 가입을_마치지_않은_회원은_남에게_없는_회원이다() {
        target(2L);
        when(members.findOnboardedIds(List.of(2L))).thenReturn(List.of());

        var e = assertThrows(CustomException.class, () -> service.getProfileDetail(1L, 2L));

        assertThat(e.getBaseError()).isEqualTo(MemberErrorCode.MEMBER_NOT_FOUND);
        verifyNoInteractions(prefs);
    }

    @Test
    void 본인은_가입_중에도_자기_상세를_본다() {
        target(2L);
        try {
            service.getProfileDetail(2L, 2L);
        } catch (RuntimeException ignored) {
            // 응답 조립(목 회원)은 이 시험의 관심이 아니다. 가입 확인으로 막히지만 않으면 된다
        }
        verify(members, never()).findOnboardedIds(any());
    }

    @Test
    void 이미_친구인_사이는_그대로_본다() {
        target(2L);
        when(members.findOnboardedIds(List.of(2L))).thenReturn(List.of());
        when(friends.areFriends(1L, 2L)).thenReturn(true);
        try {
            service.getProfileDetail(1L, 2L);
        } catch (CustomException e) {
            throw new AssertionError("친구는 막지 않는다", e);
        } catch (RuntimeException ignored) {
            // 응답 조립(목 회원)은 관심 밖
        }
        verify(prefs, atLeastOnce()).findByMember_IdAndTypeOrderByFoodCode_LabelAsc(any(), any());
    }

    @Test
    void 기본_프로필도_가입을_마치지_않은_회원은_남에게_404() {
        target(2L);
        when(members.findOnboardedIds(List.of(2L))).thenReturn(List.of());

        var e = assertThrows(CustomException.class, () -> service.getProfile(1L, 2L));

        assertThat(e.getBaseError()).isEqualTo(MemberErrorCode.MEMBER_NOT_FOUND);
    }

    @Test
    void 기본_프로필은_가입을_마친_회원과_친구에게_보인다() {
        target(2L);
        when(members.findOnboardedIds(List.of(2L))).thenReturn(List.of(2L));
        assertThat(service.getProfile(1L, 2L).getMemberId()).isEqualTo(2L);

        target(3L);
        when(members.findOnboardedIds(List.of(3L))).thenReturn(List.of());
        when(friends.areFriends(1L, 3L)).thenReturn(true);
        assertThat(service.getProfile(1L, 3L).getMemberId()).isEqualTo(3L);
    }

    @Test
    void 본인_기본_프로필은_가입_중에도_보인다() {
        target(2L);

        assertThat(service.getMyProfile(2L).getMemberId()).isEqualTo(2L);
        assertThat(service.getProfile(2L, 2L).getMemberId()).isEqualTo(2L);
        verify(members, never()).findOnboardedIds(any());
    }
}
