package com.example.timetoeat.domain.member.service;

import com.example.timetoeat.domain.article.repository.ArticleStatisticsRepository;
import com.example.timetoeat.domain.member.dto.response.MemberStatisticsResponse;
import com.example.timetoeat.domain.member.dto.response.MemberStatisticsResponse.TimeOfDay;
import com.example.timetoeat.domain.member.dto.response.MemberStatisticsResponse.TopFood;
import com.example.timetoeat.domain.plans.meeting.CompletedMeetingCounter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberStatisticsQueryService {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final int TOP_FOODS = 5;

    private final ArticleStatisticsRepository stats;
    private final CompletedMeetingCounter meetings;
    private final Clock clock;

    public MemberStatisticsResponse getMyStatistics(Long meId, String fromRaw, String toRaw) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(SEOUL));
        MealPeriod p = MealPeriod.parseOrDefault(fromRaw, toRaw, now.toLocalDate());
        LocalDate from = p.from();
        LocalDate to = p.to();

        long mealCount = stats.countWritten(meId, from, to);
        long taggedCount = stats.countTaggedByOthers(meId, from, to);
        long together = stats.countWrittenWithTags(meId, from, to) + taggedCount;
        long mealDays = stats.countWrittenDays(meId, from, to);

        // 만날 시각이 기간 안이고 지금보다 이전
        LocalDateTime periodEnd = to.plusDays(1).atStartOfDay();
        LocalDateTime until = now.isBefore(periodEnd) ? now : periodEnd;
        long meetingsCompleted = meetings.count(meId, from.atStartOfDay(), until);

        return new MemberStatisticsResponse(from, to, mealCount, taggedCount, together, mealDays, meetingsCompleted,
                topFoods(stats.countFoods(meId, from, to)), timeOfDay(stats.countWrittenByHour(meId, from, to)));
    }

    /** 많은 순, 동률은 label 순(같으면 code 순). 최대 5개. */
    static List<TopFood> topFoods(List<Object[]> rows) {
        return rows.stream()
                .map(r -> new TopFood((String) r[0], (String) r[1], ((Number) r[2]).longValue()))
                .sorted(Comparator.comparingLong(TopFood::count).reversed()
                        .thenComparing(TopFood::label)
                        .thenComparing(TopFood::code))
                .limit(TOP_FOODS)
                .toList();
    }

    /** 아침 05–10시, 점심 11–15시, 저녁 16–20시, 야식 그 밖(시 단위 경계). */
    static TimeOfDay timeOfDay(List<Object[]> hourRows) {
        long breakfast = 0, lunch = 0, dinner = 0, lateNight = 0;
        for (Object[] r : hourRows) {
            int hour = ((Number) r[0]).intValue();
            long n = ((Number) r[1]).longValue();
            if (hour >= 5 && hour <= 10) breakfast += n;
            else if (hour >= 11 && hour <= 15) lunch += n;
            else if (hour >= 16 && hour <= 20) dinner += n;
            else lateNight += n;
        }
        return new TimeOfDay(breakfast, lunch, dinner, lateNight);
    }
}
