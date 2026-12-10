package com.example.timetoeat.domain.coupon.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

/** 쿠폰 사용 코드·가맹점 승인 오류(#355). 문구는 화면에 그대로 띄울 수 있게 쓴다. */
@Getter
public enum CouponErrorCode implements BaseError {

    COUPON_NOT_FOUND(HttpStatus.NOT_FOUND, "COUPON_NOT_FOUND", "쿠폰을 찾을 수 없어요."),
    COUPON_ALREADY_USED(HttpStatus.CONFLICT, "COUPON_ALREADY_USED", "이미 사용한 쿠폰이에요."),
    COUPON_EXPIRED(HttpStatus.CONFLICT, "COUPON_EXPIRED", "사용 기간이 지난 쿠폰이에요."),
    COUPON_NOT_STARTED(HttpStatus.CONFLICT, "COUPON_NOT_STARTED", "아직 사용 기간이 아니에요."),
    COUPON_OUTSIDE_HOURS(HttpStatus.CONFLICT, "COUPON_OUTSIDE_HOURS", "지금은 쓸 수 없는 시간이에요."),
    CODE_ISSUE_BUSY(HttpStatus.CONFLICT, "COUPON_CODE_ISSUE_BUSY", "사용 코드를 만들지 못했어요. 잠시 후 다시 시도해 주세요."),
    // 예전 본인 사용 처리(POST /coupons/{id}/use)는 닫았다. 사용 코드 + 직원 승인으로만 쓴다(SA-5)
    COUPON_LEGACY_USE_CLOSED(HttpStatus.GONE, "COUPON_LEGACY_USE_CLOSED", "매장에서 사용 코드로 확인받아 주세요."),

    NOT_MERCHANT_STAFF(HttpStatus.FORBIDDEN, "NOT_MERCHANT_STAFF", "가맹점 직원만 쓸 수 있어요."),
    CODE_NOT_FOUND(HttpStatus.NOT_FOUND, "COUPON_CODE_NOT_FOUND", "코드를 찾을 수 없어요. 숫자를 다시 확인해 주세요."),
    CODE_EXPIRED(HttpStatus.CONFLICT, "COUPON_CODE_EXPIRED", "코드 시간이 지났어요. 손님에게 새 코드를 받아 주세요."),
    CODE_CANCELLED(HttpStatus.CONFLICT, "COUPON_CODE_CANCELLED", "손님이 취소했거나 다시 받은 코드예요. 새 코드를 받아 주세요."),
    CODE_ALREADY_APPROVED(HttpStatus.CONFLICT, "COUPON_CODE_ALREADY_APPROVED", "이미 승인한 코드예요."),
    MIN_ORDER_NOT_CONFIRMED(HttpStatus.BAD_REQUEST, "MIN_ORDER_NOT_CONFIRMED", "최소 주문 금액을 확인하고 체크해 주세요."),
    OWN_COUPON(HttpStatus.FORBIDDEN, "COUPON_OWN_COUPON", "내 쿠폰은 직접 승인할 수 없어요. 다른 직원에게 부탁해 주세요."),
    TOO_MANY_CODE_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "COUPON_TOO_MANY_CODE_ATTEMPTS", "없는 코드를 여러 번 넣었어요. 1분 뒤에 다시 해 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    CouponErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus; this.code = code; this.message = message;
    }
}
