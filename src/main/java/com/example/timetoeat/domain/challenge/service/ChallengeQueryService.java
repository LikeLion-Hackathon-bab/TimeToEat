package com.example.timetoeat.domain.challenge.service;

import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.challenge.dto.response.ChallengeStatusResponse;
import com.example.timetoeat.domain.challenge.entity.ChallengeRewardHistory.RewardType;
import com.example.timetoeat.domain.challenge.repository.ChallengeRewardHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ChallengeQueryService {

    @Qualifier("kstClock")
    private final Clock clock;
    private final ArticleRepository articleRepository;
    private final ChallengeRewardHistoryRepository rewardRepo;

    /** 주간 보상은 연속 7일 한 주기에 1회: 오늘 포함 최근 7일 안에 WEEK 를 받았으면 다시 받을 수 없다. 상태 조회와 수령이 같은 창을 쓴다. */
    static final int WEEK_CLAIM_WINDOW_DAYS = 7;

    static LocalDate weekClaimWindowStart(LocalDate achievedAt) {
        return achievedAt.minusDays(WEEK_CLAIM_WINDOW_DAYS - 1L);
    }

    /** 최근 7일(오늘 포함) 안에 주간 보상을 받았는지. 이력 조회 1회. */
    boolean weekRewardClaimedRecently(Long memberId, LocalDate today) {
        return rewardRepo.existsByMember_IdAndTypeAndAchievedAtBetween(memberId, RewardType.WEEK, weekClaimWindowStart(today), today);
    }

    // 오늘 포함 ‘해당 날짜’에 게시글 1개 이상 올렸는지
    private boolean postedOn(Long memberId, LocalDate date) {
        ZoneId zone = clock.getZone();
        LocalDateTime start = date.atStartOfDay(zone).toLocalDateTime();
        LocalDateTime end   = start.plusDays(1);

        return articleRepository.countByAuthor_IdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(memberId, start, end) > 0;
    }

    // 오늘부터 과거로 연속 게시 일수(스트릭) 계산
    private int currentStreak(Long memberId) {
        LocalDate d = LocalDate.now(clock);

        int streak = 0;
        while (postedOn(memberId, d)) {
            streak++;
            d = d.minusDays(1);
            if (streak > 400) break;  // 안전장치
        }

        return streak;
    }

    public ChallengeStatusResponse getMyStatus(Long memberId) {
        LocalDate today = LocalDate.now(clock);
        YearMonth ym = YearMonth.from(today);
        int daysInMonth = ym.lengthOfMonth();

        // 1) 최근 7일 표시용
        List<Boolean> weekDays = new ArrayList<>(7);
        for (int i = 6; i >= 0; i--) {
            weekDays.add(postedOn(memberId, today.minusDays(i)));
        }


        // 2) 이번 달 카운트(‘해당 날짜에 1개 이상 올렸는지’ 합계)
        int monthCount = 0;
        boolean monthPerfectSoFar = true;
        for (int d = 1; d <= today.getDayOfMonth(); d++) {
            boolean ok = postedOn(memberId, ym.atDay(d));
            if (ok) monthCount++;
            if (!ok) monthPerfectSoFar = false;
        }

        // 3) 보상 플래그
        int streak = currentStreak(memberId);
        // 7일 연속이어도 이번 주기 보상을 이미 받았으면 false(수령 API가 409로 거절할 버튼을 띄우지 않게).
        // 이력 조회는 연속 7일 이상일 때만, 1회.
        // 받았는지도 같은 조회 결과로 알려 준다. 화면이 새로고침 뒤에도 '쿠폰 보관함 보기'를 띄울 수 있게.
        boolean weekClaimed = streak >= 7 && weekRewardClaimedRecently(memberId, today);
        boolean weekReward  = streak >= 7 && !weekClaimed;

        // 해당 달을 하루도 빠지지 않고 채우면 보상(말일에만 true). 이번 달 쿠폰을 이미 받았으면 false 로 내리고 claimed 로 알린다.
        // 수령 기록의 achieved_at 은 그 달의 말일이다. 이력 조회는 말일에 다 채웠을 때만, 1회.
        boolean monthComplete = (today.getDayOfMonth() == daysInMonth) && monthPerfectSoFar;
        boolean monthClaimed = monthComplete && rewardRepo.existsByMember_IdAndTypeAndAchievedAt(memberId, RewardType.MONTH, ym.atEndOfMonth());
        boolean monthReward = monthComplete && !monthClaimed;

        return ChallengeStatusResponse.of(
                weekDays, 7,
                monthCount, daysInMonth,
                weekReward, monthReward, weekClaimed, monthClaimed
        );
    }
}
