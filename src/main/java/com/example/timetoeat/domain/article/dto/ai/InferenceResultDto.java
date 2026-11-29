package com.example.timetoeat.domain.article.dto.ai;

import jakarta.validation.constraints.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InferenceResultDto {

    /** food-ai 의 배경·식별불가 코드. 식사 기록에 저장하지 않는다. */
    public static final String UNKNOWN_CODE = "00000000";

    @NotBlank
    private String code;       // ex) "11015001"

    @NotBlank
    private String label;      // ex) "잡채"

    @DecimalMin("0.0")
    @DecimalMax("1.0")
    private double confidence;

    @NotNull
    private OffsetDateTime timestamp; // ex) "2025-08-19T14:33:00+09:00"

    @Builder
    private InferenceResultDto(String code, String label, double confidence, OffsetDateTime timestamp) {
        this.code = code;
        this.label = label;
        this.confidence = confidence;
        this.timestamp = timestamp;
    }

    public static InferenceResultDto of(String code, String label, double confidence, OffsetDateTime ts) {
        return InferenceResultDto.builder()
                .code(code).label(label).confidence(confidence).timestamp(ts)
                .build();
    }

    /** 음식으로 판정된 결과인가. 아니면 식사 기록을 만들지 않는다. */
    /** 음식 코드는 8자리 숫자다(meal_log.code 칸도 8자). 다른 모양은 음식으로 보지 않고 저장하지 않는다. */
    private static final java.util.regex.Pattern FOOD_CODE = java.util.regex.Pattern.compile("\\d{8}");

    public boolean isFood() {
        return code != null && FOOD_CODE.matcher(code).matches() && !UNKNOWN_CODE.equals(code);
    }
}
