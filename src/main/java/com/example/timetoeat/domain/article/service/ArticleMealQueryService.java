package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.response.RecentMealsResponse;
import com.example.timetoeat.domain.article.entity.MealLog;
import com.example.timetoeat.domain.article.repository.MealLogRepository;
import com.example.timetoeat.domain.preference.exception.PreferenceErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ArticleMealQueryService {

    private final MealLogRepository mealLogRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public RecentMealsResponse getMyRecentMeals(Long memberId) {

        if (memberId == null) {
            throw new CustomException(PreferenceErrorCode.UNAUTHENTICATED);
        }

        Instant to = Instant.now(clock);
        Instant from = to.minus(72, ChronoUnit.HOURS);

        List<MealLog> logs = mealLogRepository.findAllByMember_IdAndTsUtcBetweenOrderByTsUtcDesc(memberId, from, to);
        return RecentMealsResponse.from(memberId, logs);
    }

    /** 여러 회원 각각의 {@link #getMyRecentMeals}. 쿼리 1번. 넘긴 회원 id 는 모두 키로 들어간다(기록이 없으면 빈 목록). */
    public java.util.Map<Long, RecentMealsResponse> getRecentMealsOf(java.util.Collection<Long> memberIds) {
        java.util.Map<Long, List<MealLog>> byMember = new java.util.LinkedHashMap<>();
        for (Long id : memberIds) byMember.put(id, new java.util.ArrayList<>());
        if (!byMember.isEmpty()) {
            Instant to = Instant.now(clock);
            Instant from = to.minus(72, ChronoUnit.HOURS);
            // 최근 순 한 목록을 회원별로 나눠도 회원마다 최근 순이 유지된다
            for (MealLog log : mealLogRepository.findAllByMember_IdInAndTsUtcBetweenOrderByTsUtcDesc(byMember.keySet(), from, to)) {
                List<MealLog> list = byMember.get(log.getMember().getId());
                if (list != null) list.add(log);
            }
        }
        java.util.Map<Long, RecentMealsResponse> out = new java.util.LinkedHashMap<>();
        byMember.forEach((id, logs) -> out.put(id, RecentMealsResponse.from(id, logs)));
        return out;
    }
}
