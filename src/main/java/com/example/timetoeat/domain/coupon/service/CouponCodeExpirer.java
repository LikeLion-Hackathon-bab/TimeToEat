package com.example.timetoeat.domain.coupon.service;

import com.example.timetoeat.domain.coupon.repository.CouponRedemptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 시간이 지난 사용 코드를 EXPIRED 로 바꾼다. 화면과 직원 확인은 expires_at 으로 이미 막으므로
 * 이 작업은 상태 정리용이다. 코드 받기 요청 경로에서 빼서 요청끼리 잠금 경쟁을 없앴다.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.coupon.expire-enabled", havingValue = "true", matchIfMissing = true)
public class CouponCodeExpirer {

    private final CouponRedemptionRepository redemptions;
    private final Clock clock;

    @Scheduled(initialDelayString = "${app.coupon.expire-initial-ms:60000}",
            fixedDelayString = "${app.coupon.expire-ms:60000}")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void expire() {
        redemptions.expirePendingBefore(LocalDateTime.now(clock));
    }
}
