package com.example.timetoeat.domain.report.entity;

/**
 * 신고 사유. ETC(기타)는 내용(detail)을 꼭 적어야 한다.
 * NO_SHOW·MEETING_MISCONDUCT·MINOR_SUSPECTED 는 밥약에서 만난 사람을 신고할 때 쓴다(E-06). 열은 VARCHAR(20)이라 SQL 없이 더한다.
 */
public enum ReportReason {
    SPAM, ABUSE, SEXUAL, FRAUD, PRIVACY, ETC,
    /** 약속 불이행(노쇼) */
    NO_SHOW,
    /** 만남 중 불쾌하거나 위협적인 행동 */
    MEETING_MISCONDUCT,
    /** 미성년자로 의심됨 */
    MINOR_SUSPECTED
}
