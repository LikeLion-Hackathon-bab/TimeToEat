package com.example.timetoeat.domain.meal.service;

import com.example.timetoeat.domain.friend.dto.response.FriendMealItemResponse;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.friend.service.FriendMealQueryService;
import com.example.timetoeat.domain.meal.dto.response.MealStatusResponse;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 공복 판정 결과를 고정한다. 내 상태 조회(MealStatusService)와 친구 식사 목록(FriendMealQueryService)이
 * 같은 행을 같은 시각에 보고 내는 값. 판정을 한 곳으로 모아도(#571) 값이 그대로인지 본다.
 */
class MealStatusStatePinTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);
    private static final long ME = 1L;

    private final MemberMealStatusRepository repo = mock(MemberMealStatusRepository.class);
    private final FriendDirectory friends = mock(FriendDirectory.class);
    private final MemberEntity me = MemberEntity.builder().id(ME).username("나").build();
    private final Clock clock = Clock.fixed(NOW.atZone(KST).toInstant(), KST);

    private MealStatusResponse mine(MemberMealStatus row) {
        when(repo.findByMember_Id(ME)).thenReturn(Optional.ofNullable(row));
        return new MealStatusService(repo, mock(MemberJpaRepository.class), mock(ShortLockWait.class),
                mock(EntityManager.class), clock).getMyStatus(ME);
    }

    private FriendMealItemResponse friend(MemberMealStatus row) {
        when(friends.friendsOf(2L)).thenReturn(List.of(me));
        when(repo.findByMember_IdIn(any())).thenReturn(row == null ? List.of() : List.of(row));
        return new FriendMealQueryService(clock, friends, repo, false).getDemoList(2L, "ALL").get(0);
    }

    private MemberMealStatus row(LocalDateTime last, LocalDateTime manual) {
        return MemberMealStatus.builder().member(me).lastMealAt(last).manualFastingSince(manual).build();
    }

    private static void assertFasting(MealStatusResponse r, LocalDateTime last, long minutes, long hours) {
        assertEquals(Status.FASTING, r.getStatus());
        assertEquals(last, r.getLastMealAt());
        assertEquals(minutes, r.getFastingMinutes());
        assertEquals(hours, r.getFastingHours());
        assertEquals(0, r.getSecondsToAutoOff());
    }

    private static void assertFed(MealStatusResponse r, LocalDateTime last, long secondsLeft) {
        assertEquals(Status.FED, r.getStatus());
        assertEquals(last, r.getLastMealAt());
        assertEquals(0, r.getFastingMinutes());
        assertEquals(0, r.getFastingHours());
        assertEquals(secondsLeft, r.getSecondsToAutoOff());
    }

    private static void assertFriend(FriendMealItemResponse f, boolean hungry, String label) {
        assertEquals(hungry, f.isHungry());
        assertEquals(label, f.getLabel());
    }

    @Test
    void noRowIsFastingWithoutTime() {
        assertFasting(mine(null), null, 0, 0);
        assertFriend(friend(null), true, "공복이에요");
    }

    @Test
    void rowWithoutAnyTimeIsFastingWithoutTime() {
        assertFasting(mine(row(null, null)), null, 0, 0);
        assertFriend(friend(row(null, null)), true, "공복이에요");
    }

    @Test
    void oneMinuteBeforeTheFourHourWindowEndsIsFed() {
        var last = NOW.minusHours(3).minusMinutes(59);
        assertFed(mine(row(last, null)), last, 60);
        assertFriend(friend(row(last, null)), false, "방금 먹었어요");
    }

    @Test
    void exactlyFourHoursIsFasting() {
        var last = NOW.minusHours(4);
        assertFasting(mine(row(last, null)), last, 240, 4);
        assertFriend(friend(row(last, null)), true, "4시간 공복이에요");
    }

    @Test
    void hoursAreTruncated() {
        var last = NOW.minusHours(5).minusMinutes(59).minusSeconds(30);
        assertFasting(mine(row(last, null)), last, 359, 5);
        assertFriend(friend(row(last, null)), true, "5시간 공복이에요");
    }

    @Test
    void manualFastingNewerThanMealCountsFromTheToggle() {
        var last = NOW.minusHours(1);
        var manual = NOW.minusMinutes(30);
        assertFasting(mine(row(last, manual)), last, 30, 0);
        assertFriend(friend(row(last, manual)), true, "공복이에요");
    }

    @Test
    void manualFastingOverAnHourShowsHours() {
        var manual = NOW.minusHours(2).minusMinutes(10);
        assertFasting(mine(row(null, manual)), null, 130, 2);
        assertFriend(friend(row(null, manual)), true, "2시간 공복이에요");
    }

    @Test
    void manualFastingOlderThanMealIsIgnored() {
        var last = NOW.minusHours(1);
        assertFed(mine(row(last, NOW.minusHours(6))), last, 3 * 3600);
        assertFriend(friend(row(last, NOW.minusHours(6))), false, "방금 먹었어요");
    }

    @Test
    void futureMealWithoutToggleIsFedUntilFourHoursAfterIt() {
        var last = NOW.plusHours(1);
        assertFed(mine(row(last, null)), last, 5 * 3600);
        assertFriend(friend(row(last, null)), false, "방금 먹었어요");
    }

    @Test
    void futureMealWithToggleFollowsTheToggle() {
        var last = NOW.plusHours(1);
        var manual = NOW.minusMinutes(90);
        assertFasting(mine(row(last, manual)), last, 90, 1);
        assertFriend(friend(row(last, manual)), true, "1시간 공복이에요");
    }
}
