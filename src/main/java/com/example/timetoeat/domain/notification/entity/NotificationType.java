package com.example.timetoeat.domain.notification.entity;

/**
 * 알림 유형. ALARM 은 기획 문서 §14.2 일반 알림 14행(15종), LOCAL_NEWS 는 §14.3 다섯 분류.
 * 문구·이동 경로·수신자는 기획 §14.2를 따른다.
 * 값을 추가하면 db/notification.sql 과 db/notification_types.sql 의 ENUM 도 같이 늘린다(ddl-auto=validate).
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

    /** 알림 설정에서 이 유형이 속한 묶음. */
    public NotificationGroup group() {
        return switch (this) {
            case POST_TAGGED, POST_LIKED, COMMENT_CREATED, REPLY_CREATED -> NotificationGroup.ACTIVITY;
            case ANNOUNCEMENT_JOINED, MATCHING_COMPLETED, INVITATION_SENT, INVITATION_ACCEPTED, INVITATION_REJECTED,
                 MEETING_COORDINATING, MEETING_CONFIRMED, MEETING_REMINDER -> NotificationGroup.MEAL;
            case REFERRAL_ACTIVITY, CHALLENGE_ACHIEVED, COUPON_ISSUED -> NotificationGroup.BENEFIT;
            case SCHOOL_NEWS, AREA_NEWS, COMMERCIAL_NEWS, DISCOUNT_NEWS, MEAL_NEWS -> NotificationGroup.NEWS;
        };
    }

    /**
     * 광고성 정보(정보통신망법 제50조). 가게 홍보·할인 소식만 해당한다.
     * 쿠폰 지급·챌린지 달성처럼 회원 본인의 거래·활동 결과를 알리는 것은 광고가 아니다.
     * 광고성 알림은 수신 동의한 회원에게만, 밤 9시~아침 8시에는 푸시하지 않는다.
     */
    public boolean advertising() {
        return this == COMMERCIAL_NEWS || this == DISCOUNT_NEWS;
    }
}
