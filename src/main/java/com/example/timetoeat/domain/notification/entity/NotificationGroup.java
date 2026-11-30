package com.example.timetoeat.domain.notification.entity;

/**
 * 알림 설정 화면에서 켜고 끄는 묶음. 유형 하나하나를 고르게 하면 목록이 길어져서 넷으로 묶는다.
 * 묶음을 끄면 푸시만 막는다. 알림함에는 그대로 남는다.
 */
public enum NotificationGroup {
    /** 좋아요·댓글·답글·태그·친구 요청 */
    ACTIVITY,
    /** 공고 참여·변경·취소, 참가 신청, 빈자리, 매칭, 초대, 약속 조율·확정·취소·미리 알림 */
    MEAL,
    /** 추천인·챌린지·쿠폰 */
    BENEFIT,
    /** 동네 소식 */
    NEWS
}
