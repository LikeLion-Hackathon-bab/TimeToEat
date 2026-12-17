package com.example.timetoeat.domain.notification.dto;

import com.example.timetoeat.domain.notification.entity.Notification;

import java.time.LocalDateTime;

/**
 * 알림·동네소식 한 줄. source: NOTICE(알림 표) 또는 OWNER(사장님 소식, #805).
 * 사장님 소식의 id 는 소식 번호라 알림 id 와 겹칠 수 있다. 화면 키는 source 와 id 를 함께 쓴다.
 * 사장님 소식은 읽음 처리를 하지 않으므로 read 는 늘 true 다.
 */
public record NotificationResponse(
        Long id,
        String category,
        String type,
        String title,
        String body,
        String url,
        String imageUrl,
        String period,
        boolean read,
        LocalDateTime createdAt,
        String source,
        String merchantName,
        String kakaoPlaceUrl
) {
    public static final String SOURCE_NOTICE = "NOTICE";
    public static final String SOURCE_OWNER = "OWNER";

    public static NotificationResponse from(Notification n) {
        return new NotificationResponse(
                n.getId(), n.getCategory().name(), n.getType().name(), n.getTitle(), n.getBody(),
                n.getUrl(), n.getImageUrl(), n.getPeriod(), n.isRead(), n.getCreatedAt(), SOURCE_NOTICE, null, null);
    }
}
