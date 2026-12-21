package com.example.timetoeat.domain.merchant.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** 거절된 가게로 다시 신청하면 같은 가게 줄을 확인 중으로 돌린다(FX-17) */
class MerchantReapplyTest {

    private static Merchant applied() {
        return Merchant.applied("정가네", "서울 마포구 1", "02-123-4567", "1", "https://place.map.kakao.com/1");
    }

    @Test
    void 거절된_가게는_적은_값을_바꿔_확인_중으로_돌린다() {
        Merchant m = applied();
        m.reject();
        assertTrue(m.canReapply());

        m.reapply("정가네 본점", "서울 마포구 2", "02-765-4321", "2", "https://place.map.kakao.com/2");

        assertEquals(MerchantStatus.PENDING, m.getStatus());
        assertEquals("정가네 본점", m.getName());
        assertEquals("서울 마포구 2", m.getAddress());
        assertEquals("02-765-4321", m.getPhone());
        assertEquals("2", m.getKakaoPlaceId());
        assertEquals("https://place.map.kakao.com/2", m.getKakaoPlaceUrl());
        assertNull(m.getApprovedAt());
    }

    @Test
    void 확인_중이거나_승인된_가게는_다시_신청으로_바꾸지_않는다() {
        Merchant pending = applied();
        assertFalse(pending.canReapply());
        assertThrows(IllegalStateException.class, () -> pending.reapply("a", null, null, null, null));

        Merchant approved = applied();
        approved.approve(1L, LocalDateTime.of(2026, 12, 21, 10, 0));
        assertFalse(approved.canReapply());

        Merchant suspended = applied();
        suspended.approve(1L, LocalDateTime.of(2026, 12, 21, 10, 0));
        suspended.suspend();
        assertFalse(suspended.canReapply());
        assertThrows(IllegalStateException.class, () -> suspended.reapply("a", null, null, null, null));
    }
}
