package com.example.timetoeat.domain.coupon.service;

import com.example.timetoeat.domain.coupon.entity.MemberCoupon;
import com.example.timetoeat.domain.coupon.exception.CouponErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;

import java.time.LocalDateTime;
import java.time.LocalTime;

/** 쿠폰을 지금 쓸 수 있는지(#355). 사용 코드를 받을 때와 직원이 승인할 때 같은 규칙을 쓴다. 시각은 KST. */
public final class CouponRules {

    private CouponRules() {}

    /** 쓸 수 없으면 그 이유의 오류 코드, 쓸 수 있으면 null */
    public static CouponErrorCode unusableReason(MemberCoupon c, LocalDateTime now) {
        if (c.isUsed()) return CouponErrorCode.COUPON_ALREADY_USED;
        if (c.isExpired(now.toLocalDate())) return CouponErrorCode.COUPON_EXPIRED;
        if (c.getValidFrom() != null && now.toLocalDate().isBefore(c.getValidFrom())) return CouponErrorCode.COUPON_NOT_STARTED;
        if (!withinHours(c.getUsableFrom(), c.getUsableUntil(), now.toLocalTime())) return CouponErrorCode.COUPON_OUTSIDE_HOURS;
        return null;
    }

    public static void checkUsable(MemberCoupon c, LocalDateTime now) {
        CouponErrorCode reason = unusableReason(c, now);
        if (reason != null) throw new CustomException(reason);
    }

    /** from 이상 until 미만. from > until 이면 자정을 넘기는 시간대(예: 22:00~02:00). 하나라도 없으면 제한 없음 */
    static boolean withinHours(LocalTime from, LocalTime until, LocalTime t) {
        if (from == null || until == null || from.equals(until)) return true;
        if (from.isBefore(until)) return !t.isBefore(from) && t.isBefore(until);
        return !t.isBefore(from) || t.isBefore(until);
    }

    /** 직원 화면에 보여 줄 이름: 첫 글자와 끝 글자만(김*수, 두 글자면 김*) */
    public static String maskName(String name) {
        if (name == null || name.isBlank()) return "회원";
        int[] cps = name.strip().codePoints().toArray();
        if (cps.length == 1) return new String(cps, 0, 1) + "*";
        if (cps.length == 2) return new String(cps, 0, 1) + "*";
        return new String(cps, 0, 1) + "*".repeat(cps.length - 2) + new String(cps, cps.length - 1, 1);
    }
}
