package com.example.timetoeat.domain.merchant.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

/** 사장님 웹 오류(#805) */
@Getter
public enum OwnerErrorCode implements BaseError {
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "OWNER_INVALID_INPUT", "입력한 내용을 다시 확인해 주세요."),
    INVALID_BUSINESS_NUMBER(HttpStatus.BAD_REQUEST, "OWNER_INVALID_BUSINESS_NUMBER", "사업자등록번호 10자리를 다시 확인해 주세요."),
    BUSINESS_CLOSED(HttpStatus.BAD_REQUEST, "OWNER_BUSINESS_CLOSED", "휴업이나 폐업으로 조회되는 사업자등록번호예요."),
    TERMS_REQUIRED(HttpStatus.BAD_REQUEST, "OWNER_TERMS_REQUIRED", "사장님 이용 약관에 동의해 주세요."),
    LINK_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "OWNER_LINK_NOT_ALLOWED", "소식에는 인터넷 주소를 넣을 수 없어요."),
    IMAGE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "OWNER_IMAGE_NOT_ALLOWED", "사진을 다시 올려 주세요."),
    INVALID_PERIOD(HttpStatus.BAD_REQUEST, "OWNER_INVALID_PERIOD", "게시 기간을 다시 확인해 주세요. 최대 60일까지 올릴 수 있어요."),
    INVALID_KIND(HttpStatus.BAD_REQUEST, "OWNER_INVALID_KIND", "소식 종류는 상권·할인·식사 중에서 골라 주세요."),
    APPLICATION_PENDING(HttpStatus.CONFLICT, "OWNER_APPLICATION_PENDING", "이미 확인 중인 신청이 있어요."),
    ALREADY_OWNER(HttpStatus.CONFLICT, "OWNER_ALREADY_OWNER", "이미 가게가 연결된 계정이에요."),
    NOT_APPROVED(HttpStatus.FORBIDDEN, "OWNER_NOT_APPROVED", "가게 승인이 끝난 뒤에 쓸 수 있어요."),
    MERCHANT_SUSPENDED(HttpStatus.FORBIDDEN, "OWNER_MERCHANT_SUSPENDED", "가게가 정지되어 쓸 수 없어요. 문의해 주세요."),
    NEWS_NOT_FOUND(HttpStatus.NOT_FOUND, "OWNER_NEWS_NOT_FOUND", "소식을 찾을 수 없어요."),
    NEWS_CONFLICT(HttpStatus.CONFLICT, "OWNER_NEWS_CONFLICT", "다른 곳에서 먼저 고쳤어요. 새로 불러온 뒤 다시 해 주세요."),
    NEWS_HIDDEN(HttpStatus.CONFLICT, "OWNER_NEWS_HIDDEN", "운영자가 내린 소식은 고칠 수 없어요."),
    TOO_MANY_NEWS(HttpStatus.CONFLICT, "OWNER_TOO_MANY_NEWS", "게시 중인 소식은 10개까지예요. 끝난 소식을 지운 뒤 올려 주세요."),
    APPLICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "OWNER_APPLICATION_NOT_FOUND", "신청을 찾을 수 없어요."),
    APPLICATION_DECIDED(HttpStatus.CONFLICT, "OWNER_APPLICATION_DECIDED", "이미 처리한 신청이에요. 목록을 새로 고쳐 주세요."),
    APPLICANT_UNAVAILABLE(HttpStatus.CONFLICT, "OWNER_APPLICANT_UNAVAILABLE", "신청한 회원이 정지·탈퇴했거나 다른 가게에 연결되어 승인할 수 없어요."),
    MERCHANT_NOT_FOUND(HttpStatus.NOT_FOUND, "OWNER_MERCHANT_NOT_FOUND", "가게를 찾을 수 없어요."),
    CERTIFICATE_GONE(HttpStatus.GONE, "OWNER_CERTIFICATE_GONE", "등록증 사진은 보관 기간이 지나 지웠어요."),
    CERTIFICATE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "OWNER_CERTIFICATE_UNAVAILABLE", "등록증 사진을 불러오지 못했어요. 잠시 뒤 다시 눌러 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    OwnerErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }
}
