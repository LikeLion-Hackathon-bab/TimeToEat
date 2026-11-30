package com.example.timetoeat.domain.challenge.service;

import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.challenge.dto.response.ChallengeStatusResponse;
import com.example.timetoeat.domain.challenge.entity.ChallengeRewardHistory.RewardType;
import com.example.timetoeat.domain.challenge.repository.ChallengeRewardHistoryRepository;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** F74 밥 인증 챌린지 진행: 최근 7일 표시, 이번 달 일수, 7일 연속·월 개근 보상 플래그. KST 고정 시계. */
class ChallengeStatusTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    /** postedDays 날짜에 게시글이 있다고 답하는 저장소 대역으로 서비스를 만든다. 질의 구간도 함께 검사한다. */
    private static ChallengeQueryService service(LocalDate today, Set<LocalDate> postedDays) {
        return service(today, postedDays, mock(ChallengeRewardHistoryRepository.class));
    }

    private static ChallengeQueryService service(LocalDate today, Set<LocalDate> postedDays, ChallengeRewardHistoryRepository rewards) {
        var repo = mock(ArticleRepository.class);
        when(repo.findPostedDates(eq(1L), any(), any())).thenAnswer(inv -> {
            LocalDateTime start = inv.getArgument(1), end = inv.getArgument(2);
            assertEquals(LocalTime.MIDNIGHT, start.toLocalTime(), "구간은 KST 자정부터");
            assertEquals(today.plusDays(1).atStartOfDay(), end, "오늘 다음 자정까지 반열린 구간");
            return postedDays.stream().filter(d -> !d.atStartOfDay().isBefore(start) && d.atStartOfDay().isBefore(end)).toList();
        });
        Clock clock = Clock.fixed(today.atTime(9, 0).atZone(KST).toInstant(), KST);
        return new ChallengeQueryService(clock, repo, rewards);
    }

    private static Set<LocalDate> streak(LocalDate last, int days) {
        Set<LocalDate> s = new HashSet<>();
        for (int i = 0; i < days; i++) s.add(last.minusDays(i));
        return s;
    }

    @Test
    void nothingPosted() {
        var r = service(LocalDate.of(2026, 11, 28), Set.of()).getMyStatus(1L);
        assertEquals(List.of(false, false, false, false, false, false, false), r.getWeek().getDays());
        assertEquals(0, r.getWeek().getCompleted());
        assertEquals(7, r.getWeek().getGoal());
        assertEquals(0, r.getMonth().getCount());
        assertEquals(30, r.getMonth().getGoal());
        assertFalse(r.isWeekRewardAvailable());
        assertFalse(r.isMonthRewardAvailable());
    }

    @Test
    void weekDaysAreOldestFirstEndingToday() {
        LocalDate today = LocalDate.of(2026, 11, 28);
        var r = service(today, Set.of(today, today.minusDays(6))).getMyStatus(1L);
        assertEquals(List.of(true, false, false, false, false, false, true), r.getWeek().getDays());
        assertEquals(2, r.getWeek().getCompleted());
    }

    @Test
    void sixDayStreakIsNotEnoughSevenIs() {
        LocalDate today = LocalDate.of(2026, 11, 28);
        assertFalse(service(today, streak(today, 6)).getMyStatus(1L).isWeekRewardAvailable());
        var seven = service(today, streak(today, 7)).getMyStatus(1L);
        assertTrue(seven.isWeekRewardAvailable());
        assertFalse(seven.isWeekRewardClaimed(), "아직 안 받음");
    }

    @Test
    void streakMustIncludeTodaySoYesterdayEndingStreakGivesNoReward() {
        LocalDate today = LocalDate.of(2026, 11, 28);
        var r = service(today, streak(today.minusDays(1), 10)).getMyStatus(1L);
        assertEquals(6, r.getWeek().getCompleted(), "최근 7일 중 오늘만 빠짐");
        assertFalse(r.isWeekRewardAvailable(), "현재 구현: 오늘 인증 전에는 연속 기록 0");
    }

    @Test
    void streakCrossesMonthBoundary() {
        LocalDate today = LocalDate.of(2026, 12, 3);
        var r = service(today, streak(today, 7)).getMyStatus(1L);
        assertTrue(r.isWeekRewardAvailable(), "11/27~12/3 연속 7일");
        assertEquals(3, r.getMonth().getCount(), "이번 달 일수는 12월 것만");
        assertEquals(31, r.getMonth().getGoal());
    }

    @Test
    void monthRewardOnlyOnLastDayWithEveryDayPosted() {
        LocalDate last = LocalDate.of(2026, 11, 30);
        var perfect = service(last, streak(last, 30)).getMyStatus(1L);
        assertEquals(30, perfect.getMonth().getCount());
        assertTrue(perfect.isMonthRewardAvailable());

        Set<LocalDate> missing = streak(last, 30); missing.remove(LocalDate.of(2026, 11, 15));
        assertFalse(service(last, missing).getMyStatus(1L).isMonthRewardAvailable());

        LocalDate before = LocalDate.of(2026, 11, 29);
        assertFalse(service(before, streak(before, 29)).getMyStatus(1L).isMonthRewardAvailable(), "말일 전에는 false");
    }

    @Test
    void monthRewardHiddenAndClaimedAfterReceivingThisMonth() {
        LocalDate last = LocalDate.of(2026, 11, 30);
        var rewards = mock(ChallengeRewardHistoryRepository.class);
        when(rewards.existsByMember_IdAndTypeAndAchievedAt(1L, RewardType.MONTH, last)).thenReturn(true);
        var r = service(last, streak(last, 30), rewards).getMyStatus(1L);
        assertFalse(r.isMonthRewardAvailable(), "받은 뒤에는 받기 버튼을 띄우지 않음");
        assertTrue(r.isMonthRewardClaimed(), "이미 받았다고 알려 줘서 화면이 '쿠폰 보관함 보기'를 띄움");
        verify(rewards, times(1)).existsByMember_IdAndTypeAndAchievedAt(1L, RewardType.MONTH, last);
    }

    @Test
    void monthClaimedFalseBeforeReceivingAndNoQueryBeforeLastDay() {
        LocalDate last = LocalDate.of(2026, 11, 30);
        var r = service(last, streak(last, 30)).getMyStatus(1L);
        assertTrue(r.isMonthRewardAvailable());
        assertFalse(r.isMonthRewardClaimed());

        LocalDate before = LocalDate.of(2026, 11, 29);
        var rewards = mock(ChallengeRewardHistoryRepository.class);
        var r2 = service(before, streak(before, 29), rewards).getMyStatus(1L);
        assertFalse(r2.isMonthRewardClaimed());
        verify(rewards, never()).existsByMember_IdAndTypeAndAchievedAt(anyLong(), eq(RewardType.MONTH), any());
    }

    @Test
    void februaryOfLeapYear() {
        LocalDate last = LocalDate.of(2028, 2, 29);
        var r = service(last, streak(last, 29)).getMyStatus(1L);
        assertEquals(29, r.getMonth().getGoal());
        assertTrue(r.isMonthRewardAvailable());
    }

    @Test
    void streakStopsAtSafetyLimitWithOneQuery() {
        var repo = mock(ArticleRepository.class);
        LocalDate today = LocalDate.of(2026, 11, 28);
        when(repo.findPostedDates(anyLong(), any(), any())).thenAnswer(inv -> {
            LocalDate d = ((LocalDateTime) inv.getArgument(1)).toLocalDate();
            var all = new java.util.ArrayList<LocalDate>();
            for (; d.isBefore(today.plusDays(1)); d = d.plusDays(1)) all.add(d);
            return all;
        });
        Clock clock = Clock.fixed(Instant.parse("2026-11-28T00:00:00Z"), KST);
        var rewards = mock(ChallengeRewardHistoryRepository.class);
        ChallengeStatusResponse r = new ChallengeQueryService(clock, repo, rewards).getMyStatus(1L);
        assertTrue(r.isWeekRewardAvailable());
        assertEquals(ChallengeQueryService.STREAK_LIMIT_DAYS, ChallengeQueryService.streak(
                ChallengeQueryService.postedDays(repo, 1L, today), today));
        // 날짜 조회는 상태 조회 한 번에 1번(예전에는 7 + 28 + 401번)
        verify(repo, times(2)).findPostedDates(anyLong(), any(), any());
        verify(rewards, times(1)).existsByMember_IdAndTypeAndAchievedAtBetween(anyLong(), any(), any(), any());
        verifyNoMoreInteractions(rewards);
    }

    /** T3 와 같은 창: 오늘 포함 최근 7일 안에 WEEK 를 받았으면 7일 연속이어도 버튼을 띄우지 않는다. 이력 조회 1회. */
    @Test
    void weekRewardHiddenWhenClaimedWithinLastSevenDays() {
        LocalDate today = LocalDate.of(2026, 11, 28);
        var rewards = mock(ChallengeRewardHistoryRepository.class);
        when(rewards.existsByMember_IdAndTypeAndAchievedAtBetween(1L, RewardType.WEEK, today.minusDays(6), today)).thenReturn(true);
        var r = service(today, streak(today, 10), rewards).getMyStatus(1L);
        assertFalse(r.isWeekRewardAvailable());
        assertTrue(r.isWeekRewardClaimed(), "이미 받았다고 알려 줘서 화면이 '쿠폰 보관함 보기'를 띄움");
        verify(rewards, times(1)).existsByMember_IdAndTypeAndAchievedAtBetween(1L, RewardType.WEEK, today.minusDays(6), today);
        verifyNoMoreInteractions(rewards);
    }

    @Test
    void weekRewardShownAgainOnceTheWindowHasPassed() {
        LocalDate today = LocalDate.of(2026, 11, 28);
        var history = Set.of(today.minusDays(7)); // 14일 연속의 7일째에 받음 → 오늘(14일째) 다시 가능
        var rewards = mock(ChallengeRewardHistoryRepository.class);
        when(rewards.existsByMember_IdAndTypeAndAchievedAtBetween(anyLong(), eq(RewardType.WEEK), any(), any())).thenAnswer(i -> {
            LocalDate from = i.getArgument(2), to = i.getArgument(3);
            return history.stream().anyMatch(d -> !d.isBefore(from) && !d.isAfter(to));
        });
        assertTrue(service(today, streak(today, 14), rewards).getMyStatus(1L).isWeekRewardAvailable());
        assertFalse(service(today.minusDays(1), streak(today.minusDays(1), 13), rewards).getMyStatus(1L).isWeekRewardAvailable(),
                "13일째는 아직 창 안");
    }

    @Test
    void noHistoryQueryWhenStreakIsShort() {
        LocalDate today = LocalDate.of(2026, 11, 28);
        var rewards = mock(ChallengeRewardHistoryRepository.class);
        var r = service(today, streak(today, 6), rewards).getMyStatus(1L);
        assertFalse(r.isWeekRewardAvailable());
        assertFalse(r.isWeekRewardClaimed());
        verifyNoInteractions(rewards);
    }
}
