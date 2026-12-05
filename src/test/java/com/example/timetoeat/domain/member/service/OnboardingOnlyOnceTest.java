package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.dto.request.ProfileOnboardingRequest;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** #499: 가입을 마친 회원이 온보딩을 다시 저장하면 이름·취향을 덮어쓰지 않고 409 로 거절한다. */
class OnboardingOnlyOnceTest {
    private final MemberProfileCommandService profiles = mock(MemberProfileCommandService.class);
    private final PreferenceCommandService prefs = mock(PreferenceCommandService.class);
    private final MemberJpaRepository members = mock(MemberJpaRepository.class);
    private final AgreementQueryService agreements = mock(AgreementQueryService.class);
    private final MemberPreferenceProfileRepository prefProfiles = mock(MemberPreferenceProfileRepository.class);
    private final MemberFoodPreferenceRepository foodPrefs = mock(MemberFoodPreferenceRepository.class);
    private final OnboardingFacadeService service =
            new OnboardingFacadeService(profiles, prefs, agreements, members, new OnboardingStatus(prefProfiles, foodPrefs));

    private final ProfileOnboardingRequest request = mock(ProfileOnboardingRequest.class);

    @BeforeEach void setUp() {
        var m = MemberEntity.builder().username("김민준").email("a@b.c").build();
        ReflectionTestUtils.setField(m, "id", 1L);
        when(members.findByIdForUpdate(1L)).thenReturn(Optional.of(m));
        when(request.getUserName()).thenReturn("새이름");
    }

    private void assertRejectedWithoutWrites() {
        assertThatThrownBy(() -> service.onboard(1L, request))
                .isInstanceOfSatisfying(CustomException.class, e -> {
                    assertThat(e.getBaseError()).isEqualTo(MemberErrorCode.ONBOARDING_ALREADY_DONE);
                    assertThat(MemberErrorCode.ONBOARDING_ALREADY_DONE.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
        verifyNoInteractions(profiles, prefs);
    }

    @Test void 취향_프로필이_있으면_다시_저장하지_않는다() {
        when(prefProfiles.existsById(1L)).thenReturn(true);
        assertRejectedWithoutWrites();
    }

    @Test void 프로필_행_없이_취향만_있어도_마친_회원으로_본다() {
        when(foodPrefs.existsByMember_Id(1L)).thenReturn(true);
        assertRejectedWithoutWrites();
    }

    @Test void 처음_저장은_그대로_된다() {
        service.onboard(1L, request);
        verify(profiles).updateProfile(eq(1L), eq("새이름"), any(), any());
        verify(prefs).saveOnboarding(eq(1L), any());
    }
}
