package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.dto.request.ProfileOnboardingRequest;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.dto.request.OnboardingPreferenceRequest;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class OnboardingFacadeService {

    private final MemberProfileCommandService memberProfileCommandService;
    private final PreferenceCommandService preferenceCommandService;
    private final AgreementQueryService agreementQueryService;
    private final MemberJpaRepository memberJpaRepository;

    // 온보딩: 프로필 + 선호/비선호/알러지 저장(원자적 처리)
    public void onboard(Long meId, ProfileOnboardingRequest request) {

        // 0) 회원 행을 먼저 잠근다. 동의 철회(AgreementCommandService)와 줄을 세워, 철회 직후 알레르기가 다시 저장되지 않게 한다.
        memberJpaRepository.findByIdForUpdate(meId);
        // 필수 약관(만 14세 이상·이용약관·개인정보 수집·이용)에 동의하지 않았으면 400, 아무것도 저장하지 않는다.
        agreementQueryService.requireRequiredAgreed(meId);

        // 1) 프로필 먼저 업데이트
        memberProfileCommandService.updateProfile(
                meId,
                request.getUserName(),
                request.getProfileImageUrl(),
                request.getBio()
        );

        // 2) 선호/비선호/알러지 저장(기존 온보딩 로직 재사용)
        var liked    = request.getLikedCodes()    == null ? List.<String>of() : request.getLikedCodes();
        var disliked = request.getDislikedCodes() == null ? List.<String>of() : request.getDislikedCodes();
        var allergy  = request.getAllergyCodes()  == null ? List.<String>of() : request.getAllergyCodes();

        preferenceCommandService.saveOnboarding(
                meId,
                OnboardingPreferenceRequest.of(
                        List.copyOf(liked),
                        List.copyOf(disliked),
                        List.copyOf(allergy),
                        request.getCustomAllergyLabels()
                )
        );
    }
}
