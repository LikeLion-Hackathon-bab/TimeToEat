package com.example.timetoeat.domain.friend.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum FriendErrorCode implements BaseError {

    INVALID_TARGET(HttpStatus.BAD_REQUEST, "FRIEND_INVALID_TARGET", "끊을 친구가 올바르지 않습니다."),
    DEMO_PAIR(HttpStatus.BAD_REQUEST, "FRIEND_DEMO_PAIR", "시연 계정끼리는 친구를 끊을 수 없습니다."),
    NOT_FRIEND(HttpStatus.NOT_FOUND, "FRIEND_NOT_FOUND", "친구가 아닙니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    FriendErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus; this.code = code; this.message = message;
    }
}
