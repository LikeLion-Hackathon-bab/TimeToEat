package com.example.timetoeat.domain.moderation.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ModerationErrorCode implements BaseError {
    NOT_ADMIN(HttpStatus.FORBIDDEN, "ADMIN_ONLY", "관리자만 쓸 수 있습니다."),
    REPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND", "신고를 찾을 수 없습니다."),
    REPORT_ALREADY_RESOLVED(HttpStatus.CONFLICT, "REPORT_ALREADY_RESOLVED", "처리가 끝난 신고입니다. 목록을 새로 고쳐 주세요."),
    REPORT_CONFLICT(HttpStatus.CONFLICT, "REPORT_CONFLICT", "다른 관리자가 먼저 처리했습니다. 목록을 새로 고쳐 주세요."),
    ACTION_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "MODERATION_ACTION_NOT_ALLOWED", "이 대상에는 할 수 없는 조치입니다."),
    REASON_REQUIRED(HttpStatus.BAD_REQUEST, "MODERATION_REASON_REQUIRED", "조치 사유를 적어 주세요."),
    TARGET_GONE(HttpStatus.NOT_FOUND, "MODERATION_TARGET_GONE", "대상이 지워져 조치할 수 없습니다."),
    CANNOT_SUSPEND_ADMIN(HttpStatus.FORBIDDEN, "MODERATION_ADMIN_TARGET", "관리자 계정은 여기서 바꿀 수 없습니다."),
    MEMBER_WITHDRAWN(HttpStatus.CONFLICT, "MODERATION_MEMBER_WITHDRAWN", "탈퇴한 회원입니다."),
    INVALID_STATUS(HttpStatus.BAD_REQUEST, "MODERATION_INVALID_STATUS", "바꿀 수 없는 상태입니다."),
    APPEAL_NOT_SUSPENDED(HttpStatus.CONFLICT, "APPEAL_NOT_SUSPENDED", "정지된 계정이 아니에요. 다시 로그인해 주세요."),
    APPEAL_ALREADY_SENT(HttpStatus.CONFLICT, "APPEAL_ALREADY_SENT", "이번 정지에 대한 이의 제기는 이미 보냈어요."),
    APPEAL_REASON_INVALID(HttpStatus.BAD_REQUEST, "APPEAL_REASON_INVALID", "이유를 10자 이상 1000자 이하로 적어 주세요."),
    APPEAL_NOTE_TOO_LONG(HttpStatus.BAD_REQUEST, "APPEAL_NOTE_TOO_LONG", "답은 300자 이하로 적어 주세요."),
    APPEAL_NOT_FOUND(HttpStatus.NOT_FOUND, "APPEAL_NOT_FOUND", "이의 제기를 찾을 수 없습니다."),
    APPEAL_ALREADY_DECIDED(HttpStatus.CONFLICT, "APPEAL_ALREADY_DECIDED", "이미 처리한 이의 제기입니다. 목록을 새로 고쳐 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    ModerationErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
