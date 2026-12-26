package com.example.timetoeat.domain.inquiry.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum InquiryErrorCode implements BaseError {

    INQUIRY_NOT_FOUND(HttpStatus.NOT_FOUND, "INQUIRY_NOT_FOUND", "문의를 찾을 수 없습니다."),
    INQUIRY_DAILY_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "INQUIRY_DAILY_LIMIT", "문의는 하루 5건까지 보낼 수 있어요. 내일 다시 시도해 주세요."),
    INVALID_INQUIRY_CATEGORY(HttpStatus.BAD_REQUEST, "INVALID_INQUIRY_CATEGORY", "문의 유형을 골라 주세요."),
    INVALID_INQUIRY_TITLE(HttpStatus.BAD_REQUEST, "INVALID_INQUIRY_TITLE", "제목은 2자 이상 60자 이하로 적어 주세요."),
    INVALID_INQUIRY_CONTENT(HttpStatus.BAD_REQUEST, "INVALID_INQUIRY_CONTENT", "내용은 10자 이상 2000자 이하로 적어 주세요."),
    INVALID_INQUIRY_EMAIL(HttpStatus.BAD_REQUEST, "INVALID_INQUIRY_EMAIL", "답변 받을 메일 주소 형식이 올바르지 않습니다."),
    INVALID_INQUIRY_APP_VERSION(HttpStatus.BAD_REQUEST, "INVALID_INQUIRY_APP_VERSION", "앱 버전은 32자 이하로 보내 주세요."),
    INVALID_INQUIRY_ANSWER(HttpStatus.BAD_REQUEST, "INVALID_INQUIRY_ANSWER", "답변은 1자 이상 2000자 이하로 적어 주세요."),
    INVALID_IDEMPOTENCY_KEY(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY", "Idempotency-Key 는 1자 이상 64자 이하여야 합니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    InquiryErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
