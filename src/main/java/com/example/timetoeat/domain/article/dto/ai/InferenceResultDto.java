package com.example.timetoeat.domain.article.dto.ai;

import jakarta.validation.constraints.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.List;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InferenceResultDto {

    /** food-ai 의 배경·식별불가 코드. 식사 기록에 저장하지 않는다. */
    public static final String UNKNOWN_CODE = "00000000";
    /** 음식 코드는 8자리 숫자다(온보딩 코드 검사와 같은 규칙). 다른 모양은 음식으로 보지 않고 저장하지 않는다. */
    private static final java.util.regex.Pattern FOOD_CODE = java.util.regex.Pattern.compile("\\d{8}");

    @NotBlank
    private String code;       // ex) "11015001"

    @NotBlank
    private String label;      // ex) "잡채"

    @DecimalMin("0.0")
    @DecimalMax("1.0")
    private double confidence;

    @NotNull
    private OffsetDateTime timestamp; // ex) "2025-08-19T14:33:00+09:00"

    /** 글쓴이가 고를 상위 후보(최대 3개, 식별불가 제외). decided 가 비어도 채워질 수 있다. */
    private List<FoodCandidate> candidates = List.of();

    /** meal_suggestion.model_version 열 길이. */
    public static final int MAX_MODEL_VERSION = 120;

    /** food-clip 응답의 model_version(모델·라벨·규칙 버전). 예전 food-ai 는 없어 null. 버전별 채택률을 볼 때 쓴다(내부용). */
    private String modelVersion;

    /**
     * 한 사진에서 찾은 메뉴 여러 개(food-clip items, 최대 4개). 대표와 다른 것은 "같이 먹은 메뉴" 후보가 된다.
     * 옛 인식 서버처럼 items 가 없으면 빈 목록이다.
     */
    private List<FoodItem> items = List.of();

    @Builder
    private InferenceResultDto(String code, String label, double confidence, OffsetDateTime timestamp,
                               List<FoodCandidate> candidates, String modelVersion, List<FoodItem> items) {
        this.code = code;
        this.label = label;
        this.confidence = confidence;
        this.timestamp = timestamp;
        this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
        this.modelVersion = modelVersion;
        this.items = items == null ? List.of() : List.copyOf(items);
    }

    public static InferenceResultDto of(String code, String label, double confidence, OffsetDateTime ts) {
        return of(code, label, confidence, ts, List.of());
    }

    public static InferenceResultDto of(String code, String label, double confidence, OffsetDateTime ts,
                                        List<FoodCandidate> candidates) {
        return InferenceResultDto.builder()
                .code(code).label(label).confidence(confidence).timestamp(ts).candidates(candidates)
                .build();
    }

    /** 같은 결과에 사진 속 메뉴 여러 개(items)를 붙인다. */
    public InferenceResultDto withItems(List<FoodItem> items) {
        return InferenceResultDto.builder()
                .code(code).label(label).confidence(confidence).timestamp(timestamp).candidates(candidates).modelVersion(modelVersion).items(items)
                .build();
    }

    /** 음식 코드(8자리 숫자, 식별불가 아님)인가. */
    public static boolean isFoodCode(String code) {
        return code != null && FOOD_CODE.matcher(code).matches() && !UNKNOWN_CODE.equals(code);
    }

    /** 음식으로 판정된 결과인가. 아니면 식사 기록을 만들지 않는다. */
    public boolean isFood() {
        return isFoodCode(code);
    }
}
