package com.example.timetoeat.domain.friend.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum FriendErrorCode implements BaseError {

    INVALID_TARGET(HttpStatus.BAD_REQUEST, "FRIEND_INVALID_TARGET", "끊을 친구가 올바르지 않습니다."),
    DEMO_PAIR(HttpStatus.BAD_REQUEST, "FRIEND_DEMO_PAIR", "시연 계정끼리는 친구를 끊을 수 없습니다."),
    NOT_FRIEND(HttpStatus.NOT_FOUND, "FRIEND_NOT_FOUND", "친구가 아닙니다."),

    // 회원 검색·친구 요청(#352)
    SEARCH_TOO_FAST(HttpStatus.TOO_MANY_REQUESTS, "MEMBER_SEARCH_TOO_FAST", "검색을 너무 자주 했습니다. 잠시 뒤에 다시 시도해 주세요. 하루 한도를 넘었다면 내일 다시 시도해 주세요."),
    SEARCH_QUERY_INVALID(HttpStatus.BAD_REQUEST, "MEMBER_SEARCH_QUERY_INVALID", "검색어는 2자 이상 20자 이하로 입력해 주세요."),
    REQUEST_INVALID_TARGET(HttpStatus.BAD_REQUEST, "FRIEND_REQUEST_INVALID_TARGET", "친구 요청을 보낼 회원이 올바르지 않습니다."),
    /** 없는 회원과 차단 관계(어느 쪽이든)를 같은 답으로 돌려 차단 여부를 드러내지 않는다. */
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "FRIEND_MEMBER_NOT_FOUND", "회원을 찾을 수 없습니다."),
    ALREADY_FRIEND(HttpStatus.CONFLICT, "FRIEND_ALREADY_FRIEND", "이미 친구입니다."),
    REVERSE_PENDING(HttpStatus.CONFLICT, "FRIEND_REQUEST_REVERSE_PENDING", "상대가 먼저 친구 요청을 보냈습니다. 받은 요청에서 수락해 주세요."),
    COOLDOWN(HttpStatus.CONFLICT, "FRIEND_REQUEST_COOLDOWN", "지금은 이 회원에게 다시 요청할 수 없습니다. 내일 다시 시도해 주세요."),
    LIMIT(HttpStatus.CONFLICT, "FRIEND_LIMIT", "친구는 30명까지 맺을 수 있습니다."),
    TOO_MANY_REQUESTS(HttpStatus.CONFLICT, "FRIEND_REQUEST_TOO_MANY", "보낸 친구 요청이 너무 많습니다. 대기 중인 요청을 정리하거나 내일 다시 시도해 주세요."),
    REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "FRIEND_REQUEST_NOT_FOUND", "친구 요청을 찾을 수 없습니다."),
    REQUEST_CLOSED(HttpStatus.CONFLICT, "FRIEND_REQUEST_CLOSED", "이미 처리된 친구 요청입니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    FriendErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus; this.code = code; this.message = message;
    }
}
