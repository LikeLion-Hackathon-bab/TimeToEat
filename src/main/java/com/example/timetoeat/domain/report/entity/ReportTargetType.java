package com.example.timetoeat.domain.report.entity;

/**
 * 신고 대상. 채팅은 Socket 서버에만 있어 아직 받지 않는다.
 * OWNER_NEWS(사장님 동네소식)는 신고할 수 있다. MERCHANT(가게)는 관리자 조치 기록에만 쓴다(신고하면 없는 대상과 같은 404).
 */
public enum ReportTargetType { MEMBER, ARTICLE, COMMENT, POST, OWNER_NEWS, MERCHANT }
