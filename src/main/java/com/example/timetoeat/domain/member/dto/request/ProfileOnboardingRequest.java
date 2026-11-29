package com.example.timetoeat.domain.member.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProfileOnboardingRequest {

    @NotBlank
    @Size(max = 50)
    private String userName;

    @Size(max = 512)
    private String profileImageUrl;

    @Size(max = 150)
    private String bio;

    // 8자리 숫자 코드만 허용
    private static final String CODE_REGEX = "^[0-9]{8}$";
    public static final String CODE_MSG   = "코드는 8자리 숫자여야 합니다.";

    @Size(max = 200)
    private List<@Pattern(regexp = CODE_REGEX, message = CODE_MSG) String> likedCodes;

    @Size(max = 200)
    private List<@Pattern(regexp = CODE_REGEX, message = CODE_MSG) String> dislikedCodes;

    @Size(max = 200)
    private List<@Pattern(regexp = CODE_REGEX, message = CODE_MSG) String> allergyCodes;

    /** 선택지에 없는 직접 입력 알레르기(F07). 공백 제거·중복 제거 뒤 최대 10개, 각 20자(서비스에서 검증). */
    @Size(max = 50)
    private List<String> customAllergyLabels;

    /** 선택지에 없는 직접 입력 좋아하는 음식. 각 칸 최대 10개, 각 20자(서비스에서 검증). null이면 저장된 값을 그대로 둔다. */
    @Size(max = 50)
    private List<String> customLikedLabels;

    /** 선택지에 없는 직접 입력 싫어하는 음식. 규칙은 customLikedLabels 와 같다. */
    @Size(max = 50)
    private List<String> customDislikedLabels;
}
