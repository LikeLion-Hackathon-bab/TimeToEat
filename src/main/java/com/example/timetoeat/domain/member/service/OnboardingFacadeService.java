package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.dto.request.ProfileOnboardingRequest;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.dto.request.OnboardingPreferenceRequest;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.domain.preference.service.PreferenceCommandService;
import com.example.timetoeat.domain.terms.service.AgreementQueryService;
import com.example.timetoeat.global.error.exception.CustomException;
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
    private final MemberPreferenceProfileRepository preferenceProfiles;
    private final MemberFoodPreferenceRepository foodPreferences;

    // 온보딩: 프로필 + 선호/비선호/알러지 저장(원자적 처리)
    public void onboard(Long meId, ProfileOnboardingRequest request) {

        // 같은 회원의 저장이 동시에 오면 한 줄로 세운다. 다른 조회보다 먼저 잠가야
        // 뒤에 선 요청이 앞 요청의 저장 결과를 보고 시작한다(#303).
        // 동의 철회(AgreementCommandService)도 같은 행을 잠가, 철회 직후 알레르기가 다시 저장되지 않는다.
        var me = memberJpaRepository.findByIdForUpdate(meId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
        // 가입은 한 번만 저장한다. 마친 회원이 뒤로 가기로 온보딩에 돌아와 다시 저장하면
        // 이름이 바뀌고 취향이 비어 버렸다(#499). 프로필 변경은 내 정보 수정(PATCH 프로필, 취향 저장)으로 한다.
        // 잠근 뒤에 보므로 동시에 온 두 번째 저장도 첫 저장 결과를 보고 409 가 된다.
        if (onboarded(meId)) throw new CustomException(MemberErrorCode.ONBOARDING_ALREADY_DONE);
        // 필수 약관(만 14세 이상·이용약관·개인정보 수집·이용)에 동의하지 않았으면 400, 아무것도 저장하지 않는다.
        agreementQueryService.requireRequiredAgreed(meId);

        // 1) 프로필 먼저 업데이트. 사진을 안 보내면(새로 고르지 않음) 가입 때 받은 카카오 사진을 그대로 둔다(#360).
        String image = request.getProfileImageUrl() != null ? request.getProfileImageUrl() : me.getProfileImageUrl();
        memberProfileCommandService.updateProfile(
                meId,
                request.getUserName(),
                image,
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
                        request.getCustomAllergyLabels(),
                        // 직접 입력 음식은 null을 그대로 넘긴다(필드가 없으면 저장된 값 유지)
                        request.getCustomLikedFoods(),
                        request.getCustomDislikedFoods()
                )
        );
    }

    /** 로그인 뒤 온보딩으로 보낼지 정하는 기준(LoginSuccessHandler)과 같다: 취향 프로필 행이나 취향이 있으면 마친 회원. */
    private boolean onboarded(Long meId) {
        return preferenceProfiles.existsById(meId) || foodPreferences.existsByMember_Id(meId);
    }
}
