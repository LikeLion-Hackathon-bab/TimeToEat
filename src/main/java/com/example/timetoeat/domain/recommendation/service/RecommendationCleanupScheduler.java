package com.example.timetoeat.domain.recommendation.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 하루 한 번(기본 04:30 KST) 90일 지난 추천 기록을 지운다.
 * 끄기: recommendation.history.cleanup.enabled=false (통합 시험은 끄고 purgeExpired()를 직접 부른다).
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "recommendation.history.cleanup", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RecommendationCleanupScheduler {
    private final RecommendationCleanupService cleanup;

    @Scheduled(cron = "${recommendation.history.cleanup.cron:0 30 4 * * *}", zone = "Asia/Seoul")
    public void run() {
        cleanup.purgeExpired();
    }
}
