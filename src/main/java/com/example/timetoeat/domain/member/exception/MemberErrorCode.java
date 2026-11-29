package com.example.timetoeat.domain.member.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum MemberErrorCode implements BaseError {

    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "MEMBER_NOT_FOUND", "멤버를 찾을 수 없습니다."),
    INVALID_USERNAME(HttpStatus.BAD_REQUEST, "INVALID_USERNAME", "표시 이름이 올바르지 않습니다."),
    INVALID_PROFILE_IMAGE_URL(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_IMAGE_URL", "허용하지 않는 프로필 사진 주소입니다."),
    PROFILE_VERSION_CONFLICT(HttpStatus.CONFLICT, "PROFILE_VERSION_CONFLICT", "다른 기기에서 내 정보가 먼저 바뀌었습니다. 최신 내용을 다시 불러와 저장해 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    MemberErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
