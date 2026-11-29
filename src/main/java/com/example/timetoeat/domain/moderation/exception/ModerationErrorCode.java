package com.example.timetoeat.domain.moderation.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ModerationErrorCode implements BaseError {
    NOT_ADMIN(HttpStatus.FORBIDDEN, "ADMIN_ONLY", "관리자만 쓸 수 있어요."),
    REPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND", "신고를 찾을 수 없어요."),
    REPORT_ALREADY_RESOLVED(HttpStatus.CONFLICT, "REPORT_ALREADY_RESOLVED", "이미 처리된 신고예요. 목록을 새로 고쳐 주세요."),
    REPORT_CONFLICT(HttpStatus.CONFLICT, "REPORT_CONFLICT", "다른 관리자가 먼저 처리했어요. 목록을 새로 고쳐 주세요."),
    ACTION_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "MODERATION_ACTION_NOT_ALLOWED", "이 대상에는 할 수 없는 조치예요."),
    REASON_REQUIRED(HttpStatus.BAD_REQUEST, "MODERATION_REASON_REQUIRED", "조치 사유를 적어 주세요."),
    TARGET_GONE(HttpStatus.NOT_FOUND, "MODERATION_TARGET_GONE", "대상이 이미 지워졌어요."),
    CANNOT_SUSPEND_ADMIN(HttpStatus.FORBIDDEN, "MODERATION_ADMIN_TARGET", "관리자 계정은 여기서 바꿀 수 없어요."),
    MEMBER_WITHDRAWN(HttpStatus.CONFLICT, "MODERATION_MEMBER_WITHDRAWN", "탈퇴한 회원이에요."),
    INVALID_STATUS(HttpStatus.BAD_REQUEST, "MODERATION_INVALID_STATUS", "바꿀 수 없는 상태예요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    ModerationErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
