package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.member.exception.MemberErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/** 통계·식사 목록의 조회 기간(한국 날짜, 양끝 포함). */
public record MealPeriod(LocalDate from, LocalDate to) {

    public static final int DEFAULT_DAYS = 30;
    public static final int MAX_DAYS = 366;

    /** 둘 다 없으면 오늘 포함 최근 30일. */
    public static MealPeriod parseOrDefault(String from, String to, LocalDate today) {
        if (isBlank(from) && isBlank(to)) {
            return new MealPeriod(today.minusDays(DEFAULT_DAYS - 1L), today);
        }
        return parse(from, to, today);
    }

    /** 둘 다 없으면 null(기간 제한 없음). */
    public static MealPeriod parseOrNull(String from, String to, LocalDate today) {
        if (isBlank(from) && isBlank(to)) return null;
        return parse(from, to, today);
    }

    private static MealPeriod parse(String from, String to, LocalDate today) {
        // 한쪽만 주면 기간을 알 수 없다
        if (isBlank(from) || isBlank(to)) throw invalid();
        LocalDate f = date(from);
        LocalDate t = date(to);
        if (f.isAfter(t) || t.isAfter(today)) throw invalid();
        if (ChronoUnit.DAYS.between(f, t) + 1 > MAX_DAYS) throw invalid();
        return new MealPeriod(f, t);
    }

    private static LocalDate date(String raw) {
        String s = raw.trim();
        // YYYY-MM-DD 만 받는다(+2025-01-01 같은 확장 형식 거절)
        if (!s.matches("\\d{4}-\\d{2}-\\d{2}")) throw invalid();
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw invalid();
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static CustomException invalid() {
        return new CustomException(MemberErrorCode.INVALID_PERIOD);
    }
}
