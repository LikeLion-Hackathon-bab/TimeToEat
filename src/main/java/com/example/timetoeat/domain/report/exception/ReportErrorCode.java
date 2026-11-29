package com.example.timetoeat.domain.report.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ReportErrorCode implements BaseError {
    TARGET_NOT_FOUND(HttpStatus.NOT_FOUND, "REPORT_TARGET_NOT_FOUND", "신고할 대상을 찾을 수 없어요."),
    CANNOT_REPORT_SELF(HttpStatus.BAD_REQUEST, "REPORT_SELF", "내 글이나 나 자신은 신고할 수 없어요."),
    DETAIL_REQUIRED(HttpStatus.BAD_REQUEST, "REPORT_DETAIL_REQUIRED", "기타 사유는 내용을 적어 주세요."),
    DUPLICATE(HttpStatus.CONFLICT, "REPORT_DUPLICATE", "이미 신고했어요. 확인 후 처리할게요."),
    TOO_MANY(HttpStatus.TOO_MANY_REQUESTS, "REPORT_TOO_MANY", "오늘은 더 신고할 수 없어요. 내일 다시 시도해 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    ReportErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
