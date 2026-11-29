package com.example.timetoeat.domain.member.service;


import com.example.timetoeat.domain.member.dto.response.ProfileDetailResponse;
import com.example.timetoeat.domain.member.dto.response.ProfileResponse;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
import com.example.timetoeat.domain.preference.entity.MemberPreferenceProfile;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberPreferenceProfileRepository;
import com.example.timetoeat.domain.preference.repository.MemberFoodPreferenceRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberProfileQueryService {

    private final MemberJpaRepository memberJpaRepository;
    private final MemberFoodPreferenceRepository foodPreferenceRepository;
    private final MemberCustomAllergyRepository customAllergyRepository;
    private final AllergyVisibility allergyVisibility;
    private final MemberPreferenceProfileRepository preferenceProfileRepository;

    public ProfileResponse getMyProfile(Long meId) {
        return getProfile(meId);
    }

    public ProfileResponse getProfile(Long memberId) {
        MemberEntity target = memberJpaRepository.findById(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        return ProfileResponse.from(target);
    }

    public ProfileDetailResponse getMyProfileDetail(Long meId) { return getProfileDetail(meId, meId); }

    /** 다른 회원 상세. 알레르기는 {@link AllergyVisibility} 범위 밖이면 빈 목록(allergiesHidden=true). */
    public ProfileDetailResponse getProfileDetail(Long viewerId, Long memberId) {
        MemberEntity target = memberJpaRepository.findById(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));

        var likes = foodPreferenceRepository.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(memberId, PreferenceType.LIKE).stream()
                .map(p -> new ProfileDetailResponse.PreferenceItem(p.getFoodCode().getCode(), p.getFoodCode().getLabel()))
                .toList();
        var dislikes = foodPreferenceRepository.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(memberId, PreferenceType.DISLIKE).stream()
                .map(p -> new ProfileDetailResponse.PreferenceItem(p.getFoodCode().getCode(), p.getFoodCode().getLabel()))
                .toList();
        if (!allergyVisibility.canSee(viewerId, memberId)) {
            return ProfileDetailResponse.of(target, likes, dislikes, java.util.List.of(), java.util.List.of(), true);
        }

        var allergies = foodPreferenceRepository.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(memberId, PreferenceType.ALLERGY).stream()
                .map(p -> new ProfileDetailResponse.PreferenceItem(p.getFoodCode().getCode(), p.getFoodCode().getLabel()))
                .toList();

        var customAllergies = customAllergyRepository.findByMember_IdOrderBySortOrderAscIdAsc(memberId).stream()
                .map(MemberCustomAllergy::getLabel)
                .toList();

        if (memberId.equals(viewerId)) {
            long revision = preferenceProfileRepository.findById(memberId)
                    .map(MemberPreferenceProfile::getRevision).orElse(0L);
            return ProfileDetailResponse.ofMine(target, likes, dislikes, allergies, customAllergies, revision);
        }
        return ProfileDetailResponse.of(target, likes, dislikes, allergies, customAllergies, false);
    }
}
