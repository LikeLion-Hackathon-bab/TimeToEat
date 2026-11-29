package com.example.timetoeat.domain.referral.service;

import com.example.timetoeat.domain.referral.entity.ReferralRewardStatus;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 끝나지 않은 추천(PENDING·QUALIFIED)을 주기적으로 다시 본다(#354).
 * 커밋 뒤 처리가 서버 재시작 등으로 빠진 건, 재고가 다시 채워진 건, 기한이 지난 건(EXPIRED)을 정리한다.
 * 서버 한 대 기준이다. 여러 대여도 추천 행 잠금 때문에 중복 지급은 없고, 같은 건을 두 번 볼 뿐이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReferralRewardSweeper {

    static final int BATCH = 200;

    private final ReferralCodeRepository referrals;
    private final ReferralRewardService rewards;

    public void sweep() {
        // id 순서로 끝까지 넘겨 본다. 오래 기다리는 PENDING 이 앞을 막아 뒤의 건을 못 보는 일이 없게
        long after = 0L;
        while (true) {
            List<Long> ids = referrals.findIdsByRewardStatusIn(
                    List.of(ReferralRewardStatus.PENDING, ReferralRewardStatus.QUALIFIED), after, PageRequest.of(0, BATCH));
            for (Long id : ids) {
                try {
                    rewards.process(id);
                } catch (RuntimeException ex) {
                    log.warn("referral reward sweep failed referralId={} msg={}", id, ex.getMessage());
                }
            }
            if (ids.size() < BATCH) return;
            after = ids.get(ids.size() - 1);
        }
    }

    // 주기 실행만 끈다(시험은 sweep() 을 직접 부른다). app.referral.sweep-enabled=false
    @Component
    @RequiredArgsConstructor
    @ConditionalOnProperty(name = "app.referral.sweep-enabled", havingValue = "true", matchIfMissing = true)
    static class Schedule {
        private final ReferralRewardSweeper sweeper;
        private final ReferralIdentityGuard identities;
        private final java.time.Clock clock;

        @Scheduled(initialDelayString = "${app.referral.sweep-initial-ms:60000}",
                fixedDelayString = "${app.referral.sweep-ms:300000}")
        void run() {
            sweeper.sweep();
            identities.purgeBefore(java.time.LocalDateTime.now(clock));
        }
    }
}
