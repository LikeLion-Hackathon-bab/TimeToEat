package com.example.timetoeat.domain.recommendation;

import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.recommendation.dto.MenuRecommendationResponse;
import com.example.timetoeat.domain.recommendation.service.MenuRecommendationService;
import com.example.timetoeat.infra.ai.RecommendGateway;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 개인 추천은 최근 3일 식사 기록의 코드를 추천 서버에 넘긴다(#297). */
class MenuRecommendationServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-29T09:00:00Z");
    private final RecommendGateway gateway = mock(RecommendGateway.class);
    private final MealLogRepository mealLogs = mock(MealLogRepository.class);
    private final MenuRecommendationService service =
            new MenuRecommendationService(gateway, mealLogs, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));

    @Test
    void passesCodesEatenInLastThreeDays() {
        when(mealLogs.findCodesSince(7L, Instant.parse("2026-11-26T09:00:00Z"))).thenReturn(List.of("06011001"));
        var answer = new MenuRecommendationResponse(List.of(), List.of("06011001"));
        when(gateway.recommendForMember(7L, 3, 5, List.of("06011001"))).thenReturn(answer);

        assertSame(answer, service.recommendForMe(7L, 5));
    }

    @Test
    void topKIsKeptBetweenOneAndTen() {
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of());
        service.recommendForMe(7L, 99);
        service.recommendForMe(7L, 0);
        verify(gateway).recommendForMember(7L, 3, 10, List.of());
        verify(gateway).recommendForMember(7L, 3, 1, List.of());
    }

    @Test
    void recommendServerFailureBecomes503() {
        when(mealLogs.findCodesSince(anyLong(), any())).thenReturn(List.of());
        when(gateway.recommendForMember(anyLong(), anyInt(), anyInt(), anyList())).thenThrow(new IllegalStateException("down"));

        var ex = assertThrows(ResponseStatusException.class, () -> service.recommendForMe(7L, 5));
        assertEquals(503, ex.getStatusCode().value());
    }
}
