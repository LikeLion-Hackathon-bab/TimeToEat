package com.example.timetoeat.domain.member.service;


import com.example.timetoeat.domain.member.dto.response.ProfileDetailResponse;
import com.example.timetoeat.domain.member.dto.response.ProfileResponse;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.preference.entity.PreferenceType;
import com.example.timetoeat.domain.preference.entity.MemberCustomAllergy;
import com.example.timetoeat.domain.preference.entity.MemberCustomFood;
import com.example.timetoeat.domain.preference.entity.MemberPreferenceProfile;
import com.example.timetoeat.domain.preference.repository.MemberCustomAllergyRepository;
import com.example.timetoeat.domain.preference.repository.MemberCustomFoodRepository;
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
    private final MemberCustomFoodRepository customFoodRepository;
    private final AllergyVisibility allergyVisibility;
    private final MemberPreferenceProfileRepository preferenceProfileRepository;
    private final com.example.timetoeat.domain.friend.service.FriendDirectory friendDirectory;
    private final com.example.timetoeat.domain.block.service.BlockQueryService blocks;

    /** 본인 프로필. 가입(온보딩) 중에도 카카오에서 받은 이름·사진으로 자기 화면을 그린다. */
    public ProfileResponse getMyProfile(Long meId) {
        return ProfileResponse.from(findMember(meId));
    }

    /** 다른 회원 기본 프로필. 상세({@link #getProfileDetail})와 같이 가입을 마치지 않은 회원은 남에게 404. */
    public ProfileResponse getProfile(Long viewerId, Long memberId) {
        MemberEntity target = findMember(memberId);
        requireVisible(viewerId, memberId);
        return ProfileResponse.from(target);
    }

    public ProfileDetailResponse getMyProfileDetail(Long meId) { return getProfileDetail(meId, meId); }

    /** 다른 회원 상세. 알레르기는 {@link AllergyVisibility} 범위 밖이면 빈 목록(allergiesHidden=true). */
    public ProfileDetailResponse getProfileDetail(Long viewerId, Long memberId) {
        MemberEntity target = findMember(memberId);
        requireVisible(viewerId, memberId);

        var likes = foodPreferenceRepository.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(memberId, PreferenceType.LIKE).stream()
                .map(p -> new ProfileDetailResponse.PreferenceItem(p.getFoodCode().getCode(), p.getFoodCode().getLabel()))
                .toList();
        var dislikes = foodPreferenceRepository.findByMember_IdAndTypeOrderByFoodCode_LabelAsc(memberId, PreferenceType.DISLIKE).stream()
                .map(p -> new ProfileDetailResponse.PreferenceItem(p.getFoodCode().getCode(), p.getFoodCode().getLabel()))
                .toList();
        // 직접 입력 음식은 좋아요·싫어요와 같이 누구에게나 보인다
        var customLikes = customFoodLabels(memberId, PreferenceType.LIKE);
        var customDislikes = customFoodLabels(memberId, PreferenceType.DISLIKE);
        if (!allergyVisibility.canSee(viewerId, memberId)) {
            return ProfileDetailResponse.of(target, likes, dislikes, java.util.List.of(), java.util.List.of(),
                    customLikes, customDislikes, true);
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
            return ProfileDetailResponse.ofMine(target, likes, dislikes, allergies, customAllergies,
                    customLikes, customDislikes, revision);
        }
        return ProfileDetailResponse.of(target, likes, dislikes, allergies, customAllergies,
                customLikes, customDislikes, false);
    }

    private MemberEntity findMember(Long memberId) {
        return memberJpaRepository.findById(memberId)
                .orElseThrow(() -> new CustomException(MemberErrorCode.MEMBER_NOT_FOUND));
    }

    /**
     * 가입(약관·온보딩)을 마치지 않은 회원은 검색·친구 요청처럼 다른 사람에게 없는 회원이다(#500). 주소로 직접 열어도 같은 404.
     * 본인과 이미 친구인 사이(가입 단계가 생기기 전 데이터)는 그대로 보인다.
     * 차단 관계(어느 쪽이든)면 없는 회원처럼 404. 차단 목록(GET /blocks)은 이름·사진을 따로 준다.
     */
    private void requireVisible(Long viewerId, Long memberId) {
        if (blocks.isBlockedEitherWay(viewerId, memberId)) throw new CustomException(MemberErrorCode.MEMBER_NOT_FOUND);
        if (!memberId.equals(viewerId) && memberJpaRepository.findOnboardedIds(java.util.List.of(memberId)).isEmpty()
                && !friendDirectory.areFriends(viewerId, memberId)) {
            throw new CustomException(MemberErrorCode.MEMBER_NOT_FOUND);
        }
    }

    private java.util.List<String> customFoodLabels(Long memberId, PreferenceType type) {
        return customFoodRepository.findByMember_IdAndTypeOrderBySortOrderAscIdAsc(memberId, type).stream()
                .map(MemberCustomFood::getLabel)
                .toList();
    }
}
