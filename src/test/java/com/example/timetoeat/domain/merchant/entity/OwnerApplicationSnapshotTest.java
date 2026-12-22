package com.example.timetoeat.domain.merchant.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 신청 줄은 신청할 때 적은 가게 값을 남긴다. 다시 신청해 가게 줄이 바뀌어도 지난 신청 값은 그대로(#819) */
class OwnerApplicationSnapshotTest {

    @Test
    void 다시_신청해도_지난_신청은_그때_값을_남긴다() {
        Merchant m = Merchant.applied("정가네", "서울 마포구 1", "02-123-4567", "1", "https://place.map.kakao.com/1");
        OwnerApplication first = new OwnerApplication(42L, m, "h", "3455", null, "UNCHECKED", "v");
        m.reject();
        first.decide(false, "등록증이 흐려요", 1L, LocalDateTime.of(2026, 12, 22, 10, 0));

        m.reapply("정가네 본점", "서울 마포구 2", "02-765-4321", "2", "https://place.map.kakao.com/2");
        OwnerApplication second = new OwnerApplication(42L, m, "h", "3455", null, "UNCHECKED", "v");

        assertEquals("정가네", first.getSubmittedName());
        assertEquals("서울 마포구 1", first.getSubmittedAddress());
        assertEquals("02-123-4567", first.getSubmittedPhone());
        assertEquals("https://place.map.kakao.com/1", first.getSubmittedKakaoPlaceUrl());
        assertEquals("정가네 본점", second.getSubmittedName());
        assertEquals("서울 마포구 2", second.getSubmittedAddress());
        assertEquals("02-765-4321", second.getSubmittedPhone());
        assertEquals("https://place.map.kakao.com/2", second.getSubmittedKakaoPlaceUrl());
    }
}
