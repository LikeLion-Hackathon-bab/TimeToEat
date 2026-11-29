package com.example.timetoeat.domain.meal.service;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.friend.service.FriendMealQueryService;
import com.example.timetoeat.domain.meal.dto.request.UpdateMealStatusRequest.Action;
import com.example.timetoeat.domain.meal.dto.response.MealStatusResponse.Status;
import com.example.timetoeat.domain.meal.entity.MemberMealStatus;
import com.example.timetoeat.domain.meal.repository.MemberMealStatusRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 마지막 식사 시각이 미래로 남아 있어도 토글로 배고파를 바로 켤 수 있는지,
 * 그리고 내 화면과 친구 목록이 같은 상태를 보여 주는지(#376).
 */
class MealStatusManualOffTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 2026-11-30 06:15 KST */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 6, 15);
    private static final LocalDateTime BREAKFAST = NOW.withHour(9).withMinute(0);
    private static final long ME = 1L;

    private final MemberMealStatusRepository repo = mock(MemberMealStatusRepository.class);
    private final MemberJpaRepository memberRepo = mock(MemberJpaRepository.class);
    private final FriendDirectory friends = mock(FriendDirectory.class);
    private final MemberEntity me = MemberEntity.builder().id(ME).username("나").build();

    private MealStatusService serviceAt(LocalDateTime now) {
        return new MealStatusService(repo, memberRepo, mock(ShortLockWait.class), mock(EntityManager.class),
                Clock.fixed(now.atZone(KST).toInstant(), KST));
    }

    private boolean hungryInFriendList(MemberMealStatus row, LocalDateTime now) {
        var svc = new FriendMealQueryService(Clock.fixed(now.atZone(KST).toInstant(), KST), friends, repo, false);
        when(friends.friendsOf(2L)).thenReturn(List.of(me));
        when(repo.findByMember_IdIn(any())).thenReturn(List.of(row));
        return svc.getDemoList(2L, "ALL").get(0).isHungry();
    }

    private MemberMealStatus row(LocalDateTime last, LocalDateTime manual) {
        var row = MemberMealStatus.builder().member(me).lastMealAt(last).manualFastingSince(manual).build();
        when(memberRepo.existsById(ME)).thenReturn(true);
        when(repo.existsByMember_Id(ME)).thenReturn(true);
        when(repo.findByMemberIdForUpdate(ME)).thenReturn(Optional.of(row));
        when(repo.findByMember_Id(ME)).thenReturn(Optional.of(row));
        return row;
    }

    @Test
    void manualOffWinsOverFutureMealTime() {
        // #307 배포 전 아침 6시에 '아침'(09:00)으로 올린 글이 남긴 미래 시각
        var row = row(BREAKFAST, null);
        var svc = serviceAt(NOW);
        assertEquals(Status.FED, svc.getMyStatus(ME).getStatus());
        assertFalse(hungryInFriendList(row, NOW));

        svc.update(ME, Action.SET_OFF);

        assertEquals(Status.FASTING, svc.getMyStatus(ME).getStatus());
        assertTrue(hungryInFriendList(row, NOW), "친구 목록도 같은 상태");
        // 09:00이 지나도 다시 배불러로 돌아가지 않는다
        var later = NOW.withHour(10);
        assertEquals(Status.FASTING, serviceAt(later).getMyStatus(ME).getStatus());
        assertTrue(hungryInFriendList(row, later));
    }

    @Test
    void rowTurnedOffBeforeThisFixIsHungryToo() {
        // 운영에 남은 모양: 06:19에 껐지만 식사 시각은 09:00
        var row = row(BREAKFAST, NOW.withMinute(19));
        var at = NOW.withMinute(30);
        assertEquals(Status.FASTING, serviceAt(at).getMyStatus(ME).getStatus());
        assertTrue(hungryInFriendList(row, at));
    }

    @Test
    void manualOffInSameSecondAsMealStillWins() {
        var row = row(NOW, null);
        var svc = serviceAt(NOW);
        svc.update(ME, Action.SET_OFF);
        assertEquals(Status.FASTING, svc.getMyStatus(ME).getStatus());
        assertTrue(hungryInFriendList(row, NOW));
    }

    @Test
    void olderManualOffDoesNotBeatRealMeal() {
        var row = row(NOW.minusHours(1), NOW.minusHours(6));
        assertEquals(Status.FED, serviceAt(NOW).getMyStatus(ME).getStatus());
        assertFalse(hungryInFriendList(row, NOW));
    }

    @Test
    void eatAgainAfterManualOffTurnsFedAgain() {
        row(NOW.minusHours(1), null);
        var svc = serviceAt(NOW);
        svc.update(ME, Action.SET_OFF);
        assertEquals(Status.FASTING, svc.getMyStatus(ME).getStatus());
        svc.update(ME, Action.ATE_NOW);
        assertEquals(Status.FED, svc.getMyStatus(ME).getStatus());
    }
}
