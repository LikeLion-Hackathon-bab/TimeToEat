package com.example.timetoeat.domain.notification.entity;

/**
 * 알림 유형. ALARM 은 기획 문서 §14.2 일반 알림 14행(15종), LOCAL_NEWS 는 §14.3 다섯 분류.
 * 문구·이동 경로·수신자는 기획 §14.2를 따른다.
 * 열은 VARCHAR 다(db/notification_type_varchar.sql). 아직 ENUM 인 DB 에는 db/notification_friend_types.sql 처럼
 * 지금 목록에 덧붙이는 SQL 을 둔다(ddl-auto=validate 는 ENUM 값을 보지 않는다).
 */
public enum NotificationType {
    // ALARM (§14.2)
    POST_TAGGED,
    POST_LIKED,
    COMMENT_CREATED,
    REPLY_CREATED,
    ANNOUNCEMENT_JOINED,
    MATCHING_COMPLETED,
    INVITATION_SENT,
    INVITATION_ACCEPTED,
    INVITATION_REJECTED,
    MEETING_COORDINATING,
    MEETING_CONFIRMED,
    MEETING_REMINDER,
    REFERRAL_ACTIVITY,
    CHALLENGE_ACHIEVED,
    COUPON_ISSUED,
    // 친구 요청(#352). 기획 §14.2 밖이지만 받은 요청함으로 이끄는 알림이 필요하다. ENUM 인 DB 는 db/notification_friend_types.sql 로 더한다
    FRIEND_REQUEST_RECEIVED,
    FRIEND_REQUEST_ACCEPTED,

    // LOCAL_NEWS (§14.3)
    SCHOOL_NEWS,
    AREA_NEWS,
    COMMERCIAL_NEWS,
    DISCOUNT_NEWS,
    MEAL_NEWS;

    public NotificationCategory category() {
        return switch (this) {
            case SCHOOL_NEWS, AREA_NEWS, COMMERCIAL_NEWS, DISCOUNT_NEWS, MEAL_NEWS -> NotificationCategory.LOCAL_NEWS;
            default -> NotificationCategory.ALARM;
        };
    }
}
