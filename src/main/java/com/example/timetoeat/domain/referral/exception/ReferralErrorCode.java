package com.example.timetoeat.domain.referral.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ReferralErrorCode implements BaseError {

    CODE_NOT_FOUND(HttpStatus.NOT_FOUND, "REFERRAL_CODE_NOT_FOUND", "유효하지 않은 추천 코드입니다."),
    CODE_EXPIRED(HttpStatus.BAD_REQUEST, "REFERRAL_CODE_EXPIRED", "만료된 추천 코드입니다."),
    CODE_ALREADY_USED(HttpStatus.CONFLICT, "REFERRAL_CODE_ALREADY_USED", "이미 사용된 추천 코드입니다."),
    ALREADY_REDEEMED(HttpStatus.CONFLICT, "REFERRAL_ALREADY_REDEEMED", "추천 코드는 한 번만 등록할 수 있어요."),
    SELF_REFERRAL_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "SELF_REFERRAL_NOT_ALLOWED", "자기 자신은 추천 등록할 수 없습니다."),
    // 아래 셋은 보상만 노린 등록을 막는다(#354)
    NOT_NEW_MEMBER(HttpStatus.BAD_REQUEST, "REFERRAL_NOT_NEW_MEMBER", "초대 코드는 가입하고 7일 안에만 등록할 수 있어요."),
    MUTUAL_REFERRAL(HttpStatus.BAD_REQUEST, "REFERRAL_MUTUAL", "서로의 초대 코드는 등록할 수 없어요."),
    REJOINED_ACCOUNT(HttpStatus.CONFLICT, "REFERRAL_REJOINED_ACCOUNT", "이 카카오 계정은 이미 초대 코드를 등록한 적이 있어요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    ReferralErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus; this.code = code; this.message = message;
    }
}
