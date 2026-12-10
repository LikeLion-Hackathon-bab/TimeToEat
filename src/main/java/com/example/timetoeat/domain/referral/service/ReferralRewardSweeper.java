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

    // 주기 실행만 끈다(시험은 sweep()·purgeBefore() 를 직접 부른다). app.referral.sweep-enabled=false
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
        }

        // 1년 지난 카카오 계정 기록 정리. 보관 기간이 1년이라 5분마다 할 일이 아니다. 하루 한 번(기본 04:50 KST).
        // 다른 하루 정리(추천 기록 04:30, 알림 04:40)와 시각을 나눈다.
        @Scheduled(cron = "${app.referral.identity-purge-cron:0 50 4 * * *}", zone = "Asia/Seoul")
        void purgeIdentities() {
            int n = identities.purgeBefore(java.time.LocalDateTime.now(clock));
            if (n > 0) log.info("referral identity purge deleted={}", n);
        }
    }
}
