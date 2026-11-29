package com.example.timetoeat.domain.member.export;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum DataExportErrorCode implements BaseError {
    REAUTH_REQUIRED(HttpStatus.FORBIDDEN, "REAUTH_REQUIRED", "안전을 위해 다시 로그인한 뒤 요청해 주세요."),
    EXPORT_DAILY_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "EXPORT_DAILY_LIMIT", "내 정보 내려받기는 하루 3번까지 요청할 수 있어요."),
    EXPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "EXPORT_NOT_FOUND", "내려받기 요청을 찾을 수 없습니다."),
    EXPORT_EXPIRED(HttpStatus.GONE, "EXPORT_EXPIRED", "내려받기 기간이 지났어요. 다시 요청해 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    DataExportErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
