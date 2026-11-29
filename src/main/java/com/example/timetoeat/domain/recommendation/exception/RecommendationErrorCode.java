package com.example.timetoeat.domain.recommendation.exception;

import com.example.timetoeat.global.error.BaseError;
import org.springframework.http.HttpStatus;

public enum RecommendationErrorCode implements BaseError {

    // 남의 기록도 같은 404(있는지 알려 주지 않는다)
    RECOMMENDATION_NOT_FOUND(HttpStatus.NOT_FOUND, "추천 기록을 찾을 수 없어요."),
    INVALID_RECOMMENDATION_ITEM(HttpStatus.BAD_REQUEST, "추천 목록에 없는 메뉴예요."),
    ;

    private final HttpStatus httpStatus;
    private final String message;

    RecommendationErrorCode(HttpStatus httpStatus, String message) {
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
