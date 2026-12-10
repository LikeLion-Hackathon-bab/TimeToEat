package com.example.timetoeat.global.ratelimit;

import com.example.timetoeat.global.error.exception.CustomException;
import lombok.Getter;

/** 회원별 쓰기 한도를 넘었다. 429 + Retry-After(초). */
@Getter
public class ActionLimitExceededException extends CustomException {
    private final long retryAfterSeconds;

    public ActionLimitExceededException(ActionType type, long retryAfterSeconds) {
        super(type);
        this.retryAfterSeconds = retryAfterSeconds;
    }
}
