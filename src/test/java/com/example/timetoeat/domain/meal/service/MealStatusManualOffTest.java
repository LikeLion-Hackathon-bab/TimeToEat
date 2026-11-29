package com.example.timetoeat.domain.meal.service;

import com.example.timetoeat.domain.meal.dto.request.UpdateMealStatusRequest.Action;
import com.example.timetoeat.domain.meal.dto.response.MealStatusResponse.Status;
import com.example.timetoeat.domain.meal.entity.MemberMealStatus;
import com.example.timetoeat.domain.meal.repository.MemberMealStatusRepository;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 마지막 식사 시각이 미래로 남아 있어도 토글로 배고파(공복)를 바로 켤 수 있는지(#376). */
class MealStatusManualOffTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 2026-11-30 06:15 KST */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 6, 15);
    private static final long ME = 1L;

    private final MemberMealStatusRepository repo = mock(MemberMealStatusRepository.class);
    private final MemberJpaRepository memberRepo = mock(MemberJpaRepository.class);
    private final MealStatusService service = new MealStatusService(
            repo, memberRepo, mock(ShortLockWait.class), mock(EntityManager.class),
            Clock.fixed(NOW.atZone(KST).toInstant(), KST));

    private MemberMealStatus rowAte(LocalDateTime when) {
        var row = MemberMealStatus.of(null);
        row.ate(when);
        when(memberRepo.existsById(ME)).thenReturn(true);
        when(repo.existsByMember_Id(ME)).thenReturn(true);
        when(repo.findByMemberIdForUpdate(ME)).thenReturn(Optional.of(row));
        when(repo.findByMember_Id(ME)).thenReturn(Optional.of(row));
        return row;
    }

    @Test
    void manualOffWinsOverFutureMealTime() {
        // #307 배포 전 아침 6시에 '아침'(09:00)으로 올린 글이 남긴 미래 시각
        var row = rowAte(NOW.withHour(9).withMinute(0));
        assertEquals(Status.FED, service.getMyStatus(ME).getStatus());

        service.update(ME, Action.SET_OFF);

        assertEquals(Status.FASTING, service.getMyStatus(ME).getStatus());
        assertEquals(NOW, row.getLastMealAt(), "미래 식사 시각은 끄는 시각으로 당긴다");
    }

    @Test
    void manualOffInSameSecondAsMealStillWins() {
        rowAte(NOW);
        service.update(ME, Action.SET_OFF);
        assertEquals(Status.FASTING, service.getMyStatus(ME).getStatus());
    }

    @Test
    void futureMealTimeNeverLeavesMoreThanFourHours() {
        rowAte(NOW.withHour(20).withMinute(0));
        var res = service.getMyStatus(ME);
        assertEquals(Status.FED, res.getStatus());
        assertEquals(4 * 3600, res.getSecondsToAutoOff());
    }

    @Test
    void eatAgainAfterManualOffTurnsFedAgain() {
        rowAte(NOW.minusHours(1));
        service.update(ME, Action.SET_OFF);
        assertEquals(Status.FASTING, service.getMyStatus(ME).getStatus());
        service.update(ME, Action.ATE_NOW);
        assertEquals(Status.FED, service.getMyStatus(ME).getStatus());
    }
}
