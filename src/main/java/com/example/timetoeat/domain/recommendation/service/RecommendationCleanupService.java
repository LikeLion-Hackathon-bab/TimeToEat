package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.recommendation.repository.MenuRecommendationFeedbackRepository;
import com.example.timetoeat.domain.recommendation.repository.MenuRecommendationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/** 90일 지난 추천 기록과 그 피드백을 지운다. 잠금을 짧게 잡도록 500행씩 나눠 지운다. */
@Slf4j
@Service
public class RecommendationCleanupService {

    public static final Duration RETENTION = Duration.ofDays(90);
    private static final int CHUNK = 500;

    private final MenuRecommendationRepository recommendations;
    private final MenuRecommendationFeedbackRepository feedbacks;
    private final Clock clock;
    private final TransactionTemplate tx;

    public RecommendationCleanupService(MenuRecommendationRepository recommendations, MenuRecommendationFeedbackRepository feedbacks,
                                        Clock clock, PlatformTransactionManager txManager) {
        this.recommendations = recommendations;
        this.feedbacks = feedbacks;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    /** 지운 추천 행 수. */
    public int purgeExpired() {
        LocalDateTime cutoff = LocalDateTime.ofInstant(clock.instant(), ZoneId.systemDefault()).minus(RETENTION);
        int total = 0;
        while (true) {
            Integer n = tx.execute(s -> {
                List<Long> ids = recommendations.findIdsCreatedBefore(cutoff, PageRequest.of(0, CHUNK));
                if (ids.isEmpty()) return 0;
                feedbacks.deleteByRecommendationIds(ids);
                recommendations.deleteAllByIdInBatch(ids);
                return ids.size();
            });
            if (n == null || n == 0) break;
            total += n;
            if (n < CHUNK) break;
        }
        if (total > 0) log.info("menu_recommendation purged rows={} before={}", total, cutoff);
        return total;
    }
}
