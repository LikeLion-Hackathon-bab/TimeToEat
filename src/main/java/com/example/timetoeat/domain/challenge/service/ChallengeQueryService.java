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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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

    /** 연속 일수는 최대 이만큼만 센다(오늘 포함). 예전 반복문의 안전장치와 같은 값. */
    public static final int STREAK_LIMIT_DAYS = 401;

    /**
     * 오늘부터 STREAK_LIMIT_DAYS 일 전까지 글을 올린 날짜. 쿼리 1번.
     * 날짜마다 count 를 부르던 때는 7(주) + 이번 달 일수 + 연속 일수만큼 쿼리가 나갔다(연속 400일이면 430번 넘게).
     */
    public static Set<LocalDate> postedDays(ArticleRepository articles, Long memberId, LocalDate today) {
        LocalDateTime from = today.minusDays(STREAK_LIMIT_DAYS - 1L).atStartOfDay();
        LocalDateTime to = today.plusDays(1).atStartOfDay();
        return new HashSet<>(articles.findPostedDates(memberId, from, to));
    }

    /** 오늘부터 과거로 연속 게시 일수(스트릭). 최대 STREAK_LIMIT_DAYS. */
    public static int streak(Set<LocalDate> posted, LocalDate today) {
        int streak = 0;
        for (LocalDate d = today; streak < STREAK_LIMIT_DAYS && posted.contains(d); d = d.minusDays(1)) streak++;
        return streak;
    }

    public ChallengeStatusResponse getMyStatus(Long memberId) {
        LocalDate today = LocalDate.now(clock);
        YearMonth ym = YearMonth.from(today);
        int daysInMonth = ym.lengthOfMonth();
        Set<LocalDate> posted = postedDays(articleRepository, memberId, today);

        // 1) 최근 7일 표시용
        List<Boolean> weekDays = new ArrayList<>(7);
        for (int i = 6; i >= 0; i--) {
            weekDays.add(posted.contains(today.minusDays(i)));
        }


        // 2) 이번 달 카운트(‘해당 날짜에 1개 이상 올렸는지’ 합계)
        int monthCount = 0;
        boolean monthPerfectSoFar = true;
        for (int d = 1; d <= today.getDayOfMonth(); d++) {
            boolean ok = posted.contains(ym.atDay(d));
            if (ok) monthCount++;
            if (!ok) monthPerfectSoFar = false;
        }

        // 3) 보상 플래그
        int streak = streak(posted, today);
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
