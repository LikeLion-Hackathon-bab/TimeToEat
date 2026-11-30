package com.example.timetoeat.domain.report.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ReportErrorCode implements BaseError {
    TARGET_NOT_FOUND(HttpStatus.NOT_FOUND, "REPORT_TARGET_NOT_FOUND", "신고할 대상을 찾을 수 없습니다."),
    CANNOT_REPORT_SELF(HttpStatus.BAD_REQUEST, "REPORT_SELF", "자기 글이나 자기 자신은 신고할 수 없습니다."),
    DETAIL_REQUIRED(HttpStatus.BAD_REQUEST, "REPORT_DETAIL_REQUIRED", "기타 사유를 고르면 내용을 적어야 합니다."),
    DUPLICATE(HttpStatus.CONFLICT, "REPORT_DUPLICATE", "같은 대상을 신고한 적이 있습니다. 확인 후 처리하겠습니다."),
    TOO_MANY(HttpStatus.TOO_MANY_REQUESTS, "REPORT_TOO_MANY", "신고는 하루 20건까지 할 수 있습니다. 내일 다시 시도해 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    ReportErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
