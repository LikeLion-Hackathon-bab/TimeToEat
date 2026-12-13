package com.example.timetoeat.domain.moderation.entity;

/** 관리자 조치 종류(감사 기록). */
public enum ModerationActionType { REPORT_DISMISS, REPORT_BULK_CLOSE, CONTENT_HIDE, CONTENT_RESTORE, MEMBER_SUSPEND, MEMBER_ACTIVATE,
    // 사장님 웹(#805)
    OWNER_APPROVE, OWNER_REJECT, OWNER_NEWS_HIDE, MERCHANT_SUSPEND, MERCHANT_ACTIVATE }
