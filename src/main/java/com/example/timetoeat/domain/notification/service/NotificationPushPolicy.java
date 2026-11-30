package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.entity.NotificationSetting;
import com.example.timetoeat.domain.notification.entity.NotificationType;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 알림 하나를 푸시로 보낼지 정한다. 알림함 저장과는 관계없다.
 * 순서: 전체 끄기 → 묶음 끄기 → 광고성(동의·야간) → 방해 금지 시간.
 */
public final class NotificationPushPolicy {

    /** 정보통신망법 제50조 제3항: 오후 9시부터 다음 날 오전 8시까지는 광고성 정보를 보내려면 따로 동의가 필요하다. 따로 받지 않으므로 보내지 않는다. */
    static final LocalTime AD_NIGHT_START = LocalTime.of(21, 0);
    static final LocalTime AD_NIGHT_END = LocalTime.of(8, 0);

    private NotificationPushPolicy() {}

    public static boolean allows(NotificationSetting setting, NotificationType type, boolean marketingAgreed, LocalDateTime now) {
        if (!setting.isPushEnabled()) return false;
        if (!setting.groupEnabled(type.group())) return false;
        LocalTime t = now.toLocalTime();
        if (type.advertising()) {
            if (!marketingAgreed) return false;
            if (within(t, AD_NIGHT_START, AD_NIGHT_END)) return false;
        }
        if (setting.isQuietEnabled() && within(t, setting.getQuietStart(), setting.getQuietEnd())) return false;
        return true;
    }

    /** [start, end) 구간에 t 가 있는지. start 가 end 보다 늦으면 자정을 넘는 구간(예: 22:00~08:00)으로 본다. */
    static boolean within(LocalTime t, LocalTime start, LocalTime end) {
        if (start.equals(end)) return false;
        if (start.isBefore(end)) return !t.isBefore(start) && t.isBefore(end);
        return !t.isBefore(start) || t.isBefore(end);
    }
}
