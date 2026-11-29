package com.example.timetoeat.domain.coupon.service;

import com.example.timetoeat.domain.coupon.dto.response.CouponResponse.CouponType;
import com.example.timetoeat.domain.coupon.entity.MemberCoupon;
import com.example.timetoeat.domain.coupon.exception.CouponErrorCode;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

/** 쿠폰 사용 조건(#355): 사용함·만료·시작 전·시간대(자정 넘김 포함), 이름 가리기. */
class CouponRulesTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 12, 0);

    private MemberCoupon coupon(LocalDate expires) {
        return MemberCoupon.builder().member(MemberEntity.builder().id(1L).build()).title("t").shopName("s")
                .type(CouponType.SERVICE).conditionText("c").expiresAt(expires).build();
    }

    @Test
    void plainCouponIsUsableUntilTheEndOfItsLastDay() {
        assertNull(CouponRules.unusableReason(coupon(NOW.toLocalDate()), NOW));
        assertEquals(CouponErrorCode.COUPON_EXPIRED, CouponRules.unusableReason(coupon(NOW.toLocalDate().minusDays(1)), NOW));
    }

    @Test
    void usedAndNotStarted() {
        var used = MemberCoupon.builder().member(MemberEntity.builder().id(1L).build()).title("t").shopName("s")
                .type(CouponType.SERVICE).conditionText("c").expiresAt(NOW.toLocalDate()).usedAt(NOW).build();
        assertEquals(CouponErrorCode.COUPON_ALREADY_USED, CouponRules.unusableReason(used, NOW));
        var later = coupon(NOW.toLocalDate().plusDays(5));
        ReflectionTestUtils.setField(later, "validFrom", NOW.toLocalDate().plusDays(1));
        assertEquals(CouponErrorCode.COUPON_NOT_STARTED, CouponRules.unusableReason(later, NOW));
        ReflectionTestUtils.setField(later, "validFrom", NOW.toLocalDate());
        assertNull(CouponRules.unusableReason(later, NOW));
    }

    @Test
    void hoursIncludeStartExcludeEndAndCanCrossMidnight() {
        assertTrue(CouponRules.withinHours(LocalTime.of(14, 0), LocalTime.of(17, 0), LocalTime.of(14, 0)));
        assertFalse(CouponRules.withinHours(LocalTime.of(14, 0), LocalTime.of(17, 0), LocalTime.of(17, 0)));
        assertFalse(CouponRules.withinHours(LocalTime.of(14, 0), LocalTime.of(17, 0), LocalTime.of(13, 59, 59)));
        assertTrue(CouponRules.withinHours(LocalTime.of(22, 0), LocalTime.of(2, 0), LocalTime.of(23, 30)));
        assertTrue(CouponRules.withinHours(LocalTime.of(22, 0), LocalTime.of(2, 0), LocalTime.of(1, 59)));
        assertFalse(CouponRules.withinHours(LocalTime.of(22, 0), LocalTime.of(2, 0), LocalTime.of(2, 0)));
        assertTrue(CouponRules.withinHours(null, LocalTime.of(2, 0), LocalTime.of(5, 0)));

        var c = coupon(NOW.toLocalDate());
        ReflectionTestUtils.setField(c, "usableFrom", LocalTime.of(14, 0));
        ReflectionTestUtils.setField(c, "usableUntil", LocalTime.of(17, 0));
        assertEquals(CouponErrorCode.COUPON_OUTSIDE_HOURS, CouponRules.unusableReason(c, NOW));
        assertNull(CouponRules.unusableReason(c, NOW.withHour(15)));
    }

    @Test
    void namesAreMasked() {
        assertEquals("김*수", CouponRules.maskName("김민수"));
        assertEquals("김*", CouponRules.maskName("김민"));
        assertEquals("남**궁", CouponRules.maskName("남궁민궁"));
        assertEquals("회원", CouponRules.maskName(" "));
    }
}
