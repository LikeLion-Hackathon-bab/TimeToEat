package com.example.timetoeat.domain.preference.exception;

import com.example.timetoeat.global.error.BaseError;
import org.springframework.http.HttpStatus;

public enum PreferenceErrorCode implements BaseError {

    DUPLICATED_BETWEEN_LIKE_AND_DISLIKE(HttpStatus.BAD_REQUEST, "같은 음식(코드)을 선호와 비선호로 동시에 선택할 수 없습니다."),
    CODE_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 음식 코드입니다."),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    TOO_MANY_CUSTOM_ALLERGIES(HttpStatus.BAD_REQUEST, "직접 입력한 알레르기는 10개까지 저장할 수 있어요."),
    CUSTOM_ALLERGY_TOO_LONG(HttpStatus.BAD_REQUEST, "직접 입력한 알레르기는 20자까지 입력할 수 있어요."),
    TOO_MANY_CUSTOM_FOODS(HttpStatus.BAD_REQUEST, "직접 입력한 음식은 칸마다 10개까지 저장할 수 있어요."),
    CUSTOM_FOOD_TOO_LONG(HttpStatus.BAD_REQUEST, "직접 입력한 음식은 20자까지 입력할 수 있어요."),
    PREFERENCE_REVISION_CONFLICT(HttpStatus.CONFLICT, "다른 기기에서 음식 취향이 먼저 바뀌었습니다. 최신 내용을 다시 불러와 저장해 주세요."),
    ;

    private final HttpStatus httpStatus;
    private final String message;

    PreferenceErrorCode(HttpStatus httpStatus, String message) {
        this.httpStatus = httpStatus;
        this.message = message;
    }

    @Override
    public String getCode() {
        return name();
    }

    @Override
    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    @Override
    public String getMessage() {
        return message;
    }
}
