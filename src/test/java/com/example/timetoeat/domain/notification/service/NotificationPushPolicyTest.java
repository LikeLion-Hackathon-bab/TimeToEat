package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.entity.NotificationGroup;
import com.example.timetoeat.domain.notification.entity.NotificationSetting;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** 알림 설정에 따른 푸시 판단: 전체·묶음 끄기, 방해 금지 시간(자정 넘김), 광고성 알림 동의·야간. */
class NotificationPushPolicyTest {
    private static final LocalDate DAY = LocalDate.of(2026, 11, 29);

    private static LocalDateTime at(int h, int m) {
        return LocalDateTime.of(DAY, LocalTime.of(h, m));
    }

    @Test
    void defaultsSendEveryNonAdTypeAnyTime() {
        var s = NotificationSetting.defaults(1L);
        for (var type : NotificationType.values()) {
            if (type.advertising()) continue;
            assertTrue(NotificationPushPolicy.allows(s, type, false, at(3, 0)), type.name());
        }
    }

    @Test
    void everyTypeHasAGroup() {
        assertTrue(Arrays.stream(NotificationType.values()).allMatch(t -> t.group() != null));
        assertEquals(NotificationGroup.ACTIVITY, NotificationType.POST_LIKED.group());
        assertEquals(NotificationGroup.MEAL, NotificationType.MEETING_REMINDER.group());
        assertEquals(NotificationGroup.BENEFIT, NotificationType.COUPON_ISSUED.group());
        assertEquals(NotificationGroup.NEWS, NotificationType.DISCOUNT_NEWS.group());
        assertFalse(NotificationType.COUPON_ISSUED.advertising(), "내 쿠폰 지급은 광고가 아니다");
    }

    @Test
    void masterSwitchOffBlocksEverything() {
        var s = NotificationSetting.defaults(1L);
        s.changePush(false);
        for (var type : NotificationType.values()) {
            assertFalse(NotificationPushPolicy.allows(s, type, true, at(12, 0)), type.name());
        }
    }

    @Test
    void groupOffBlocksOnlyThatGroup() {
        var s = NotificationSetting.defaults(1L);
        s.changeActivity(false);
        assertFalse(NotificationPushPolicy.allows(s, NotificationType.POST_LIKED, false, at(12, 0)));
        assertFalse(NotificationPushPolicy.allows(s, NotificationType.COMMENT_CREATED, false, at(12, 0)));
        assertTrue(NotificationPushPolicy.allows(s, NotificationType.INVITATION_SENT, false, at(12, 0)));
        assertTrue(NotificationPushPolicy.allows(s, NotificationType.COUPON_ISSUED, false, at(12, 0)));

        s.changeActivity(true);
        s.changeMeal(false);
        assertFalse(NotificationPushPolicy.allows(s, NotificationType.MEETING_REMINDER, false, at(12, 0)));
        assertTrue(NotificationPushPolicy.allows(s, NotificationType.POST_LIKED, false, at(12, 0)));
    }

    @Test
    void quietHoursAcrossMidnight() {
        var s = NotificationSetting.defaults(1L);
        s.changeQuietEnabled(true); // 기본 22:00~08:00
        var t = NotificationType.COMMENT_CREATED;
        assertTrue(NotificationPushPolicy.allows(s, t, false, at(21, 59)));
        assertFalse(NotificationPushPolicy.allows(s, t, false, at(22, 0)), "시작 시각 포함");
        assertFalse(NotificationPushPolicy.allows(s, t, false, at(0, 30)));
        assertFalse(NotificationPushPolicy.allows(s, t, false, at(7, 59)));
        assertTrue(NotificationPushPolicy.allows(s, t, false, at(8, 0)), "끝 시각은 포함하지 않음");
    }

    @Test
    void quietHoursWithinOneDayAndOffSwitch() {
        var s = NotificationSetting.defaults(1L);
        s.changeQuietHours(LocalTime.of(13, 0), LocalTime.of(14, 30));
        var t = NotificationType.MEETING_CONFIRMED;
        assertTrue(NotificationPushPolicy.allows(s, t, false, at(13, 10)), "꺼져 있으면 시간 무시");
        s.changeQuietEnabled(true);
        assertTrue(NotificationPushPolicy.allows(s, t, false, at(12, 59)));
        assertFalse(NotificationPushPolicy.allows(s, t, false, at(13, 0)));
        assertFalse(NotificationPushPolicy.allows(s, t, false, at(14, 29)));
        assertTrue(NotificationPushPolicy.allows(s, t, false, at(14, 30)));
    }

    @Test
    void adsNeedConsentAndNeverAtNight() {
        var s = NotificationSetting.defaults(1L);
        var ad = NotificationType.DISCOUNT_NEWS;
        assertFalse(NotificationPushPolicy.allows(s, ad, false, at(12, 0)), "동의 안 하면 낮에도 안 감");
        assertTrue(NotificationPushPolicy.allows(s, ad, true, at(12, 0)));
        assertTrue(NotificationPushPolicy.allows(s, ad, true, at(8, 0)));
        assertTrue(NotificationPushPolicy.allows(s, ad, true, at(20, 59)));
        assertFalse(NotificationPushPolicy.allows(s, ad, true, at(21, 0)), "밤 9시부터 안 감");
        assertFalse(NotificationPushPolicy.allows(s, ad, true, at(7, 59)));
        s.changeNews(false);
        assertFalse(NotificationPushPolicy.allows(s, ad, true, at(12, 0)), "동네 소식 묶음을 끄면 광고도 안 감");
    }

    @Test
    void sameStartAndEndIsNoWindow() {
        assertFalse(NotificationPushPolicy.within(LocalTime.NOON, LocalTime.NOON, LocalTime.NOON));
    }
}
