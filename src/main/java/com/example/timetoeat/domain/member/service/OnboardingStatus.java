package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 가입(온보딩)을 마친 회원인지 보는 한 가지 기준(#499).
 * 로그인 뒤 온보딩으로 보낼지, 시연 로그인, 온보딩 다시 저장 막기가 모두 이 기준을 쓴다.
 * 가입 저장은 취향 프로필 행을 만든다. 그 행 없이 취향만 넣어 둔 회원(시연 계정 등)도 마친 것으로 본다.
 */
@Component
@RequiredArgsConstructor
public class OnboardingStatus {
    private final MemberPreferenceProfileRepository preferenceProfiles;
    private final MemberFoodPreferenceRepository foodPreferences;

    public boolean isDone(Long memberId) {
        return preferenceProfiles.existsById(memberId) || foodPreferences.existsByMember_Id(memberId);
    }
}
