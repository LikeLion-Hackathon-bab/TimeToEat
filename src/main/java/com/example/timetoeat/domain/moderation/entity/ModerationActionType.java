package com.example.timetoeat.domain.moderation.entity;

/** 관리자 조치 종류(감사 기록). */
public enum ModerationActionType { REPORT_DISMISS, REPORT_BULK_CLOSE, CONTENT_HIDE, CONTENT_RESTORE, MEMBER_SUSPEND, MEMBER_ACTIVATE,
    /** 정지 이의 제기를 받아들임(정지 해제는 MEMBER_ACTIVATE 로 따로 남는다) */
    APPEAL_ACCEPT,
    /** 정지 이의 제기를 받아들이지 않음 */
    APPEAL_REJECT,
    // 사장님 웹(#805)
    OWNER_APPROVE, OWNER_REJECT, OWNER_NEWS_HIDE, MERCHANT_SUSPEND, MERCHANT_ACTIVATE,
    /** 사업자등록증 사진을 열어 봄(개인정보 접근 기록) */
    OWNER_CERT_VIEW }
