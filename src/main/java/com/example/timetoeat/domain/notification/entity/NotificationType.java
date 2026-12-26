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
    /** 참여한 공고의 시간·장소가 바뀌어 참여가 풀림(E2E-11). 다시 참여해야 한다. */
    ANNOUNCEMENT_UPDATED,
    /** 참여한 공고를 작성자가 취소함(E2E-11). */
    ANNOUNCEMENT_CANCELED,
    /** 참여자 없이 모집 시간이 끝난 공고(작성자에게, #501). */
    ANNOUNCEMENT_EXPIRED,
    /** 빈자리 알림을 켠 공고에 자리가 다시 생김(E2E-12). 자동 참여는 없다. */
    SEAT_OPENED,
    /** 승인제 공고에 참가 신청이 옴(작성자에게, E2E-12). */
    JOIN_REQUESTED,
    /** 참가 신청이 승인됨(E2E-12). */
    JOIN_APPROVED,
    /** 참가 신청이 거절됨(E2E-12). */
    JOIN_REJECTED,
    MATCHING_COMPLETED,
    INVITATION_SENT,
    INVITATION_ACCEPTED,
    INVITATION_REJECTED,
    MEETING_COORDINATING,
    MEETING_CONFIRMED,
    MEETING_REMINDER,
    MEETING_CANCELLED,  // 확정된 밥약 취소(#331)
    MEETING_LEFT,       // 참가자가 확정된 밥약에서 빠짐(#331)
    /** 대기실에 있는 친구가 아직 안 온 나를 기다림(재촉 알림). 같은 대기실의 같은 사람에게 5분에 한 번. */
    WAITING_NUDGE,
    REFERRAL_ACTIVITY,
    CHALLENGE_ACHIEVED,
    COUPON_ISSUED,
    // 친구 요청(#352). 기획 §14.2 밖이지만 받은 요청함으로 이끄는 알림이 필요하다. ENUM 인 DB 는 db/notification_friend_types.sql 로 더한다
    FRIEND_REQUEST_RECEIVED,
    FRIEND_REQUEST_ACCEPTED,
    /** 운영자가 내 글·댓글을 숨김(E-05). 사유와 이의 제기(문의하기)로 이끈다. 신고한 사람은 알리지 않는다. */
    CONTENT_HIDDEN,
    /** 운영자가 숨겼던 내 글·댓글을 다시 보이게 함(E-05). */
    CONTENT_RESTORED,
    /** 정지 이의 제기를 받아들여 정지를 풂. 다시 로그인하면 쓸 수 있다. */
    MEMBER_REACTIVATED,
    /** 운영자가 내 문의에 답함(#826). 처음 답했을 때 한 번. 누르면 내 문의 상세. */
    INQUIRY_ANSWERED,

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
            case POST_TAGGED, POST_LIKED, COMMENT_CREATED, REPLY_CREATED,
                 FRIEND_REQUEST_RECEIVED, FRIEND_REQUEST_ACCEPTED,
                 CONTENT_HIDDEN, CONTENT_RESTORED, MEMBER_REACTIVATED, INQUIRY_ANSWERED -> NotificationGroup.ACTIVITY;
            case ANNOUNCEMENT_JOINED, ANNOUNCEMENT_UPDATED, ANNOUNCEMENT_CANCELED, ANNOUNCEMENT_EXPIRED, MATCHING_COMPLETED,
                 SEAT_OPENED, JOIN_REQUESTED, JOIN_APPROVED, JOIN_REJECTED,
                 INVITATION_SENT, INVITATION_ACCEPTED, INVITATION_REJECTED,
                 MEETING_COORDINATING, MEETING_CONFIRMED, MEETING_REMINDER, MEETING_CANCELLED, MEETING_LEFT,
                 WAITING_NUDGE -> NotificationGroup.MEAL;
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
