package com.example.timetoeat.domain.notification.dto;

import com.example.timetoeat.domain.notification.entity.NotificationSetting;

import java.time.format.DateTimeFormatter;

/** 알림 설정. 시각은 KST, quietStart·quietEnd 는 "HH:mm". */
public record NotificationSettingResponse(
        boolean pushEnabled,
        boolean activity,
        boolean meal,
        boolean benefit,
        boolean news,
        boolean quietEnabled,
        String quietStart,
        String quietEnd
) {
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    public static NotificationSettingResponse from(NotificationSetting s) {
        return new NotificationSettingResponse(
                s.isPushEnabled(), s.isActivityEnabled(), s.isMealEnabled(), s.isBenefitEnabled(), s.isNewsEnabled(),
                s.isQuietEnabled(), s.getQuietStart().format(HHMM), s.getQuietEnd().format(HHMM));
    }
}
