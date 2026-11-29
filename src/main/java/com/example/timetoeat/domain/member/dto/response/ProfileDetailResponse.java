package com.example.timetoeat.domain.member.dto.response;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import lombok.*;

import java.util.List;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProfileDetailResponse {

    private Long memberId;
    private String userName;
    private String profileImageUrl;
    private String bio;
    private int meetingCount;

    private List<PreferenceItem> likes;
    private List<PreferenceItem> dislikes;
    private List<PreferenceItem> allergies;
    /** 직접 입력한 알레르기 라벨(F07). 코드가 없어 allergies와 따로 준다. 입력 순서. */
    private List<String> customAllergyLabels;
    /** 직접 입력한 좋아하는 음식 라벨. 코드가 없어 likes와 따로 준다. 입력 순서. 알레르기와 달리 숨기지 않는다. */
    private List<String> customLikedLabels;
    /** 직접 입력한 싫어하는 음식 라벨. 입력 순서. */
    private List<String> customDislikedLabels;
    /** true면 공개 범위(본인·친구·같은 초대/공고) 밖이라 알레르기 두 목록을 비워서 줬다는 뜻. "알레르기 없음"과 구분용. */
    private boolean allergiesHidden;

    @Builder
    private ProfileDetailResponse(Long memberId, String userName, String profileImageUrl,
                                  String bio, int meetingCount,
                                  List<PreferenceItem> likes,
                                  List<PreferenceItem> dislikes,
                                  List<PreferenceItem> allergies,
                                  List<String> customAllergyLabels,
                                  List<String> customLikedLabels,
                                  List<String> customDislikedLabels,
                                  boolean allergiesHidden) {

        this.memberId = memberId;
        this.userName = userName;
        this.profileImageUrl = profileImageUrl;
        this.bio = bio;
        this.meetingCount = meetingCount;
        this.likes = likes;
        this.dislikes = dislikes;
        this.allergies = allergies;
        this.customAllergyLabels = customAllergyLabels == null ? List.of() : customAllergyLabels;
        this.customLikedLabels = customLikedLabels == null ? List.of() : customLikedLabels;
        this.customDislikedLabels = customDislikedLabels == null ? List.of() : customDislikedLabels;
        this.allergiesHidden = allergiesHidden;
    }

    public static ProfileDetailResponse of(MemberEntity m,
                                           List<PreferenceItem> likes,
                                           List<PreferenceItem> dislikes,
                                           List<PreferenceItem> allergies,
                                           List<String> customAllergyLabels,
                                           List<String> customLikedLabels,
                                           List<String> customDislikedLabels,
                                           boolean allergiesHidden) {
        return ProfileDetailResponse.builder()
                .memberId(m.getId())
                .userName(m.getUsername())
                .profileImageUrl(m.getProfileImageUrl())
                .bio(m.getBio())
                .meetingCount(m.getMeetingCount())
                .likes(likes)
                .dislikes(dislikes)
                .allergies(allergies)
                .customAllergyLabels(customAllergyLabels)
                .customLikedLabels(customLikedLabels)
                .customDislikedLabels(customDislikedLabels)
                .allergiesHidden(allergiesHidden)
                .build();
    }

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    @AllArgsConstructor
    public static class PreferenceItem {
        private String code;
        private String label;
    }
}
