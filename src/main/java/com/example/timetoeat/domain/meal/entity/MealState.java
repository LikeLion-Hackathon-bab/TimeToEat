package com.example.timetoeat.domain.meal.entity;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 한 시점의 공복 판정 결과. 내 상태 조회와 친구 식사 목록이 같이 쓴다.
 * 판정 규칙은 {@link MemberMealStatus#stateAt(LocalDateTime)} 한 곳에 있다.
 *
 * @param hungry         공복이면 true
 * @param fastingMinutes 공복일 때 공복 분(기록이 없으면 0). 배부르면 0
 * @param fedSecondsLeft 배부를 때 공복이 되기까지 남은 초. 공복이면 0
 */
public record MealState(boolean hungry, long fastingMinutes, long fedSecondsLeft) {

    /** 식사 뒤 이 시간 동안은 배부른 상태로 본다. */
    public static final Duration FED_WINDOW = Duration.ofHours(4);

    /** 식사 상태 행이 없는 회원. 공복이고 공복 시간은 모른다(0). */
    public static final MealState NO_RECORD = fasting(0);

    static MealState fasting(long minutes) {
        return new MealState(true, minutes, 0);
    }

    static MealState fed(long secondsLeft) {
        return new MealState(false, 0, secondsLeft);
    }

    /** 행이 없을 수 있는 회원의 판정. */
    public static MealState of(MemberMealStatus status, LocalDateTime now) {
        return status == null ? NO_RECORD : status.stateAt(now);
    }

    /** 공복 시간(내림). */
    public long fastingHours() {
        return fastingMinutes / 60;
    }
}
