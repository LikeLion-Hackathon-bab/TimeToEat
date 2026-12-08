package com.example.timetoeat.domain.meal.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 공복 판정 한 곳(MemberMealStatus.stateAt)의 경계값. */
class MealStateTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);

    private static MealState at(LocalDateTime last, LocalDateTime manual) {
        return MemberMealStatus.builder().lastMealAt(last).manualFastingSince(manual).build().stateAt(NOW);
    }

    @Test
    void noRowAndEmptyRowAreFastingWithoutTime() {
        assertEquals(new MealState(true, 0, 0), MealState.of(null, NOW));
        assertEquals(new MealState(true, 0, 0), at(null, null));
    }

    @Test
    void fourHourWindowBoundary() {
        assertEquals(new MealState(false, 0, 1), at(NOW.minusHours(4).plusSeconds(1), null));
        assertEquals(new MealState(true, 240, 0), at(NOW.minusHours(4), null));
    }

    @Test
    void toggleNewerThanMealCountsFromTheToggle() {
        assertEquals(new MealState(true, 30, 0), at(NOW.minusHours(1), NOW.minusMinutes(30)));
    }

    @Test
    void fastingHoursAreTruncated() {
        assertEquals(5, at(NOW.minusMinutes(359), null).fastingHours());
        assertEquals(0, at(NOW.minusHours(1), NOW.minusMinutes(59)).fastingHours());
    }
}
