package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.dto.request.ProfileOnboardingRequest;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** #360: 온보딩에서 사진을 고르지 않으면 가입 때 받은 카카오 사진을 지우지 않는다. */
class OnboardingKeepsProviderImageTest {
    private static final String KAKAO = "https://k.kakaocdn.net/dn/abc/img_640x640.jpg";

    private final MemberProfileCommandService profiles = mock(MemberProfileCommandService.class);
    private final PreferenceCommandService prefs = mock(PreferenceCommandService.class);
    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final AgreementQueryService agreements = mock(AgreementQueryService.class);
    private final OnboardingFacadeService service = new OnboardingFacadeService(profiles, prefs, agreements, members,
            new OnboardingStatus(mock(MemberPreferenceProfileRepository.class), mock(MemberFoodPreferenceRepository.class)));

    private static ProfileOnboardingRequest request(String image) {
        var r = mock(ProfileOnboardingRequest.class);
        when(r.getUserName()).thenReturn("김민준");
        when(r.getProfileImageUrl()).thenReturn(image);
        return r;
    }

    private void memberWith(String image) {
        var m = MemberEntity.builder().username("김민준").email("a@b.c").profileImageUrl(image).build();
        ReflectionTestUtils.setField(m, "id", 1L);
        when(members.findByIdForUpdate(1L)).thenReturn(Optional.of(m));
    }

    @Test void missingImageKeepsKakaoImage() {
        memberWith(KAKAO);
        service.onboard(1L, request(null));
        verify(profiles).updateProfile(eq(1L), eq("김민준"), eq(KAKAO), any());
    }

    @Test void pickedImageReplacesKakaoImage() {
        memberWith(KAKAO);
        var uploaded = "https://d1234.cloudfront.net/profile/1.jpg";
        service.onboard(1L, request(uploaded));
        verify(profiles).updateProfile(eq(1L), eq("김민준"), eq(uploaded), any());
    }
}
