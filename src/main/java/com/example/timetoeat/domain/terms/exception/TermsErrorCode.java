package com.example.timetoeat.domain.terms.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum TermsErrorCode implements BaseError {

    REQUIRED_TERMS_NOT_AGREED(HttpStatus.BAD_REQUEST, "REQUIRED_TERMS_NOT_AGREED", "필수 약관에 동의해 주세요."),
    REQUIRED_TERMS_CANNOT_WITHDRAW(HttpStatus.BAD_REQUEST, "REQUIRED_TERMS_CANNOT_WITHDRAW",
            "필수 약관 동의는 철회할 수 없어요. 회원 탈퇴로 철회할 수 있어요."),
    NOT_CONSENT_TERMS(HttpStatus.BAD_REQUEST, "NOT_CONSENT_TERMS", "동의를 받는 항목이 아니에요."),
    DUPLICATED_TERMS(HttpStatus.BAD_REQUEST, "DUPLICATED_TERMS", "같은 항목이 두 번 들어 있어요."),
    TERMS_VERSION_MISMATCH(HttpStatus.CONFLICT, "TERMS_VERSION_MISMATCH", "약관이 바뀌었어요. 새 약관을 확인해 주세요."),
    ALLERGY_CONSENT_REQUIRED(HttpStatus.BAD_REQUEST, "ALLERGY_CONSENT_REQUIRED",
            "알레르기 정보를 저장하려면 알레르기 정보 수집·이용에 동의해 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    TermsErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
