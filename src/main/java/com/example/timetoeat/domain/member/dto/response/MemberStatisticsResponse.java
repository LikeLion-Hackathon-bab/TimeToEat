package com.example.timetoeat.domain.member.dto.response;

import java.time.LocalDate;
import java.util.List;

/** 마이페이지 내 식사 통계(#357). 기간은 한국 날짜, 양끝 포함. */
public record MemberStatisticsResponse(
        LocalDate from,
        LocalDate to,
        long mealCount,
        long taggedCount,
        long togetherCount,
        long mealDays,
        long meetingsCompleted,
        List<TopFood> topFoods,
        TimeOfDay timeOfDay
) {
    public record TopFood(String code, String label, long count) {}

    public record TimeOfDay(long breakfast, long lunch, long dinner, long lateNight) {}
}
