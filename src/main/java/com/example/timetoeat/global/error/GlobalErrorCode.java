package com.example.timetoeat.global.error;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum GlobalErrorCode implements BaseError {
    /**
     * 200 : 요청 성공
     */
    SUCCESS(HttpStatus.OK, "SUCCESS", "요청에 성공했습니다."),
    CREATED(HttpStatus.CREATED, "CREATED", "요청에 성공했으며 리소스가 정상적으로 생성되었습니다."),
    ACCEPTED(HttpStatus.ACCEPTED, "ACCEPTED", "요청에 성공했으나 처리가 완료되지 않았습니다."),

    /**
     * 300 : 리다이렉션
     */
    SEE_OTHER(HttpStatus.SEE_OTHER, "REDIRECT", "다른 주소로 요청해주세요."),

    /**
     * 400 : 요청 실패
     */
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "REQUEST_001", "잘못된 요청입니다."),
    INVALID_ENUM(HttpStatus.BAD_REQUEST, "REQUEST_002", "요청 값이 올바르지 않습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "REQUEST_003", "로그인이 필요합니다."),
    INVALID_PERMISSION(HttpStatus.FORBIDDEN, "REQUEST_004", "접근 권한이 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "REQUEST_005", "요청한 정보를 찾을 수 없습니다."),
    REQUEST_TIMEOUT(HttpStatus.REQUEST_TIMEOUT, "REQUEST_006", "요청 시간이 지났습니다. 다시 시도해 주세요."),
    NOT_SUPPORTED_URI(HttpStatus.NOT_FOUND, "REQUEST_007", "요청한 경로를 찾을 수 없습니다."),
    NOT_SUPPORTED_METHOD(HttpStatus.METHOD_NOT_ALLOWED, "REQUEST_008", "지원하지 않는 요청 방식입니다."),
    NOT_SUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "REQUEST_009", "지원하지 않는 요청 형식입니다."),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "REQUEST_010", "로그인 정보가 올바르지 않습니다. 다시 로그인해 주세요."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "REQUEST_011", "로그인 정보가 맞지 않습니다. 다시 로그인해 주세요."),
    EXPIRED_TOKEN(HttpStatus.UNAUTHORIZED, "REQUEST_012", "로그인이 만료되었습니다. 다시 로그인해 주세요."),
    PROVIDER_NOT_FOUND(HttpStatus.NOT_FOUND, "REQUEST_013", "지원하지 않는 로그인 방식입니다."),
    COOKIE_NOT_FOUND(HttpStatus.NOT_FOUND, "REQUEST_014", "로그인 정보를 찾을 수 없습니다. 다시 로그인해 주세요."),
    SESSION_REVOKED(HttpStatus.UNAUTHORIZED, "REQUEST_015", "모든 기기에서 로그아웃되었습니다. 다시 로그인해 주세요."),
    DEMO_LOGOUT_ALL_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "REQUEST_016", "시연 계정은 이 기기에서만 로그아웃할 수 있어요."),

    /**
     * 500 : 응답 실패
     */
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "RESPONSE_001", "일시적인 오류가 발생했습니다. 잠시 후 다시 시도해 주세요."),
    BAD_GATEWAY(HttpStatus.BAD_GATEWAY, "RESPONSE_002", "연결된 서비스에서 응답을 받지 못했습니다. 잠시 후 다시 시도해 주세요."),
    INSUFFICIENT_STORAGE(HttpStatus.INSUFFICIENT_STORAGE, "RESPONSE_003", "서버 저장 공간이 부족합니다. 잠시 후 다시 시도해 주세요."),
    ;

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    GlobalErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
