package com.example.timetoeat.domain.merchant.dto;

import com.example.timetoeat.domain.merchant.dto.OwnerDtos.MerchantView;
import com.example.timetoeat.domain.merchant.entity.Merchant;
import com.example.timetoeat.domain.merchant.entity.OwnerApplication;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 관리자 신청 목록은 그 신청 때 적은 가게 값을 보인다. 상태는 지금 가게(#819) */
class SubmittedMerchantViewTest {

    @Test
    void 지난_신청은_그때_값을_보이고_상태는_지금_가게() {
        Merchant m = Merchant.applied("정가네", "서울 마포구 1", "02-123-4567", "1", "https://place.map.kakao.com/1");
        OwnerApplication first = new OwnerApplication(42L, m, "h", "3455", null, "UNCHECKED", "v");
        m.reject();
        first.decide(false, "등록증이 흐려요", 1L, LocalDateTime.of(2026, 12, 22, 10, 0));
        m.reapply("정가네 본점", "서울 마포구 2", "02-765-4321", null, null);

        MerchantView v = MerchantView.submitted(first);

        assertEquals("정가네", v.name());
        assertEquals("서울 마포구 1", v.address());
        assertEquals("02-123-4567", v.phone());
        assertEquals("1", v.kakaoPlaceId());
        assertEquals("https://place.map.kakao.com/1", v.kakaoPlaceUrl());
        assertEquals("PENDING", v.status());
    }

    @Test
    void 링크_없이_낸_신청은_링크도_id_도_없다() {
        Merchant m = Merchant.applied("정가네", null, "02-123-4567", null, null);
        MerchantView v = MerchantView.submitted(new OwnerApplication(42L, m, "h", "3455", null, "UNCHECKED", "v"));
        assertNull(v.kakaoPlaceId());
        assertNull(v.kakaoPlaceUrl());
        assertNull(v.address());
    }
}
