package com.example.timetoeat.domain.preference.dto.request;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OnboardingPreferenceRequest {

    @Size(max = 200)
    private List<@Pattern(regexp = "\\d{8}", message = "코드는 8자리 숫자여야 합니다.") String> likedCodes;

    @Size(max = 200)
    private List<@Pattern(regexp = "\\d{8}", message = "코드는 8자리 숫자여야 합니다.") String> dislikedCodes;

    @Size(max = 200)
    private List<@Pattern(regexp = "\\d{8}", message = "코드는 8자리 숫자여야 합니다.") String> allergyCodes;

    /** 선택지에 없는 직접 입력 알레르기(F07). 공백 제거·중복 제거 뒤 최대 10개, 각 20자(서비스에서 검증). */
    @Size(max = 50)
    private List<String> customAllergyLabels;

    /** 선택지에 없는 직접 입력 좋아하는 음식. 각 칸 최대 10개, 각 20자(서비스에서 검증). null이면 저장된 값을 그대로 둔다.
     * 예전 앱은 저장되지 않던 customLikedLabels 를 늘 보내고 있어서, 그 값으로 지우지 않게 이름을 따로 정했다. */
    @Size(max = 50)
    private List<String> customLikedFoods;

    /** 선택지에 없는 직접 입력 싫어하는 음식. 규칙은 customLikedFoods 와 같다. */
    @Size(max = 50)
    private List<String> customDislikedFoods;

    /** 화면이 읽은 취향 버전(revision). 서버 값과 다르면 409 PREFERENCE_REVISION_CONFLICT. 비우면 확인하지 않는다(가입 화면·옛 화면). */
    @PositiveOrZero
    private Long expectedRevision;

    @Builder
    private OnboardingPreferenceRequest(List<String> likedCodes, List<String> dislikedCodes, List<String> allergyCodes,
                                        List<String> customAllergyLabels,
                                        List<String> customLikedFoods, List<String> customDislikedFoods,
                                        Long expectedRevision) {
        this.likedCodes = likedCodes;
        this.dislikedCodes = dislikedCodes;
        this.allergyCodes = allergyCodes;
        this.customAllergyLabels = customAllergyLabels;
        this.customLikedFoods = customLikedFoods;
        this.customDislikedFoods = customDislikedFoods;
        this.expectedRevision = expectedRevision;
    }

    public static OnboardingPreferenceRequest of(List<String> likedCodes, List<String> dislikedCodes, List<String> allergyCodes) {
        return OnboardingPreferenceRequest.builder()
                .likedCodes(likedCodes)
                .dislikedCodes(dislikedCodes)
                .allergyCodes(allergyCodes)
                .build();
    }

    public static OnboardingPreferenceRequest of(List<String> likedCodes, List<String> dislikedCodes, List<String> allergyCodes,
                                                 List<String> customAllergyLabels) {
        return OnboardingPreferenceRequest.builder()
                .likedCodes(likedCodes)
                .dislikedCodes(dislikedCodes)
                .allergyCodes(allergyCodes)
                .customAllergyLabels(customAllergyLabels)
                .build();
    }

    public static OnboardingPreferenceRequest of(List<String> likedCodes, List<String> dislikedCodes, List<String> allergyCodes,
                                                 List<String> customAllergyLabels,
                                                 List<String> customLikedFoods, List<String> customDislikedFoods) {
        return OnboardingPreferenceRequest.builder()
                .likedCodes(likedCodes)
                .dislikedCodes(dislikedCodes)
                .allergyCodes(allergyCodes)
                .customAllergyLabels(customAllergyLabels)
                .customLikedFoods(customLikedFoods)
                .customDislikedFoods(customDislikedFoods)
                .build();
    }
}
