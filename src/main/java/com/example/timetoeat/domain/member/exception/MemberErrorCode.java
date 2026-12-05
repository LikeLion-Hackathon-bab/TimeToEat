package com.example.timetoeat.domain.member.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum MemberErrorCode implements BaseError {

    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "MEMBER_NOT_FOUND", "멤버를 찾을 수 없습니다."),
    INVALID_USERNAME(HttpStatus.BAD_REQUEST, "INVALID_USERNAME", "표시 이름이 올바르지 않습니다."),
    INVALID_PROFILE_IMAGE_URL(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_IMAGE_URL", "허용하지 않는 프로필 사진 주소입니다."),
    ONBOARDING_ALREADY_DONE(HttpStatus.CONFLICT, "ONBOARDING_ALREADY_DONE", "이미 가입을 마쳤습니다. 프로필은 내 정보 수정에서 바꿔 주세요."),
    PROFILE_VERSION_CONFLICT(HttpStatus.CONFLICT, "PROFILE_VERSION_CONFLICT", "다른 기기에서 내 정보가 먼저 바뀌었습니다. 최신 내용을 다시 불러와 저장해 주세요."),
    MEMBER_WITHDRAWN(HttpStatus.UNAUTHORIZED, "MEMBER_WITHDRAWN", "탈퇴한 계정입니다. 다시 로그인하면 새로 가입할 수 있습니다."),
    MEMBER_SUSPENDED(HttpStatus.FORBIDDEN, "MEMBER_SUSPENDED", "이용이 정지된 계정입니다."),
    REAUTH_REQUIRED(HttpStatus.FORBIDDEN, "REAUTH_REQUIRED", "안전을 위해 다시 로그인한 뒤 탈퇴해 주세요."),
    DEMO_ACCOUNT_CANNOT_WITHDRAW(HttpStatus.FORBIDDEN, "DEMO_ACCOUNT_CANNOT_WITHDRAW", "시연 계정은 탈퇴할 수 없습니다."),
    WITHDRAW_NOT_CONFIRMED(HttpStatus.BAD_REQUEST, "WITHDRAW_NOT_CONFIRMED", "탈퇴 안내를 확인했다고 체크해 주세요."),
    INVALID_PERIOD(HttpStatus.BAD_REQUEST, "INVALID_PERIOD", "조회 기간이 올바르지 않습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    MemberErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
