package com.example.timetoeat.domain.recommendation.service;

import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.infra.ai.RecommendGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** 추천 서버 호출(기록 없음). 기록·캐시는 RecommendationHistoryService. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MenuRecommendationService {

    /** 기획 문서 §8.5: 최근 72시간(3일) 식사 제외 */
    public static final int EXCLUDE_DAYS = 3;

    private final RecommendGateway gateway;
    private final MealLogRepository mealLogRepository;
    private final Clock clock;

    public static int clampTopK(int topK) {
        return Math.max(1, Math.min(topK, 10));
    }

    public MenuRecommendationResponse recommendForMe(Long meId, int topK) {
        return fetch(meId, clampTopK(topK), recentCodes(meId));
    }

    /** 추천 서버는 식사 기록을 모른다. 최근 3일 먹은 코드를 여기서 읽는다. */
    public List<String> recentCodes(Long meId) {
        return mealLogRepository.findCodesSince(meId, Instant.now(clock).minus(Duration.ofDays(EXCLUDE_DAYS)));
    }

    /** excludeCodes 는 exclude_menus 로 가고 결과에서도 빠진다. 실패는 503. */
    public MenuRecommendationResponse fetch(Long meId, int topK, List<String> excludeCodes) {
        return fetch(meId, topK, excludeCodes, EXCLUDE_DAYS);
    }

    /** excludeDays 0 이면 AI 서버가 최근 식사를 따로 빼지 않는다(PENALIZE). */
    public MenuRecommendationResponse fetch(Long meId, int topK, List<String> excludeCodes, int excludeDays) {
        try {
            return gateway.recommendForMember(meId, excludeDays, topK, excludeCodes);
        } catch (RuntimeException e) {
            log.warn("AI recommend failed member={} msg={}", meId, e.getMessage());
            throw unavailable();
        }
    }

    static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "메뉴 추천 서버에 연결하지 못했어요.");
    }
}
