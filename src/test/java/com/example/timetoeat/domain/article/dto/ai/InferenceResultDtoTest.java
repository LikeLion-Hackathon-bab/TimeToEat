package com.example.timetoeat.domain.article.dto.ai;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

/** 음식 인식 서버가 준 코드 모양 확인(#314). 8자리 숫자가 아니면 식사 기록을 남기지 않는다. */
class InferenceResultDtoTest {
    private static boolean food(String code) {
        return InferenceResultDto.of(code, "라벨", 0.9, OffsetDateTime.now(ZoneOffset.ofHours(9))).isFood();
    }

    @Test
    void eightDigitCodeIsFood() {
        assertTrue(food("01011001"));
    }

    @Test
    void unknownBlankAndWrongShapeAreNotFood() {
        assertFalse(food(InferenceResultDto.UNKNOWN_CODE));
        assertFalse(food(""));
        assertFalse(food("1234567890123456789"), "DB 칸보다 긴 코드");
        assertFalse(food("spoon"));
        assertFalse(food("0101100"));
    }
}
