package com.example.timetoeat.domain.block.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum BlockErrorCode implements BaseError {
    CANNOT_BLOCK_SELF(HttpStatus.BAD_REQUEST, "BLOCK_SELF", "자기 자신은 차단할 수 없습니다."),
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "BLOCK_MEMBER_NOT_FOUND", "회원을 찾을 수 없습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    BlockErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
