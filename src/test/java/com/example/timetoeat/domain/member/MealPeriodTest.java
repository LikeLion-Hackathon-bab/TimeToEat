package com.example.timetoeat.domain.member;

import com.example.timetoeat.domain.member.service.MealPeriod;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class MealPeriodTest {

    static final LocalDate TODAY = LocalDate.of(2026, 11, 15);

    private static void invalid(String from, String to) {
        var e = assertThrows(CustomException.class, () -> MealPeriod.parseOrDefault(from, to, TODAY));
        assertEquals("INVALID_PERIOD", e.getBaseError().getCode());
    }

    @Test
    void bothMissingIsTheLast30DaysIncludingToday() {
        var p = MealPeriod.parseOrDefault(null, " ", TODAY);
        assertEquals(LocalDate.of(2026, 10, 17), p.from());
        assertEquals(TODAY, p.to());
        assertNull(MealPeriod.parseOrNull(null, null, TODAY));
    }

    @Test
    void acceptsSameDayAnd366Days() {
        assertEquals(TODAY, MealPeriod.parseOrDefault("2026-11-15", "2026-11-15", TODAY).from());
        assertEquals(LocalDate.of(2025, 11, 15), MealPeriod.parseOrDefault("2025-11-15", "2026-11-15", TODAY).from());
    }

    @Test
    void rejectsBadPeriods() {
        invalid("2026-11-10", "2026-11-09");   // from > to
        invalid("2026-11-10", "2026-11-16");   // 미래
        invalid("2025-11-14", "2026-11-15");   // 367일
        invalid("2026-11-10", null);           // 한쪽만
        invalid(null, "2026-11-10");
        invalid("2026/11/10", "2026-11-11");   // 형식
        invalid("2026-02-30", "2026-03-01");   // 없는 날
        invalid("+2026-11-10", "2026-11-11");
        assertThrows(CustomException.class, () -> MealPeriod.parseOrNull("2026-11-10", null, TODAY));
    }
}
