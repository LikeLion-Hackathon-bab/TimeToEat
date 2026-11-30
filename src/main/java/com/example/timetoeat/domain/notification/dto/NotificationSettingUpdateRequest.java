package com.example.timetoeat.domain.notification.dto;

import jakarta.validation.constraints.Pattern;

/**
 * 바꿀 항목만 보낸다. 빠진 항목(null)은 그대로 둔다.
 * quietStart·quietEnd 는 "HH:mm"(00:00~23:59).
 */
public record NotificationSettingUpdateRequest(
        Boolean pushEnabled,
        Boolean activity,
        Boolean meal,
        Boolean benefit,
        Boolean news,
        Boolean quietEnabled,
        @Pattern(regexp = HHMM, message = "시간은 00:00~23:59 형식으로 보내 주세요.") String quietStart,
        @Pattern(regexp = HHMM, message = "시간은 00:00~23:59 형식으로 보내 주세요.") String quietEnd
) {
    static final String HHMM = "^([01]\\d|2[0-3]):[0-5]\\d$";
}
