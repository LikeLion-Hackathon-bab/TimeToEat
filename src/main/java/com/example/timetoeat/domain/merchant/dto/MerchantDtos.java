package com.example.timetoeat.domain.merchant.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/** 가맹점 직원 화면 요청·응답(#355). 손님 이름은 가려서(김*수) 준다. */
public final class MerchantDtos {

    private MerchantDtos() {}

    @Getter @AllArgsConstructor
    public static class MeResponse {
        private Long merchantId;
        private String merchantName;
    }

    @Getter @NoArgsConstructor @AllArgsConstructor
    public static class VerifyRequest {
        @NotBlank @Pattern(regexp = "\\s*\\d{6}\\s*", message = "코드는 숫자 6자리예요.")
        private String code;
    }

    @Getter @NoArgsConstructor @AllArgsConstructor
    public static class ApproveRequest {
        @NotBlank @Pattern(regexp = "\\s*\\d{6}\\s*", message = "코드는 숫자 6자리예요.")
        private String code;
        /** 쿠폰에 최소 주문 금액이 있으면 직원이 확인했다고 체크해야 한다 */
        private boolean minOrderConfirmed;
    }

    /** 코드 확인 결과. 상태는 바꾸지 않는다. usable=false 면 unusableMessage 에 이유 */
    @Getter @AllArgsConstructor
    public static class VerifyResponse {
        private Long redemptionId;
        private String code;
        private String couponTitle;
        private String shopName;
        private String condition;
        private LocalDate couponExpiresAt;
        private LocalDateTime codeExpiresAt;
        private long remainingSeconds;
        private String memberName;
        private LocalDate validFrom;
        private LocalTime usableFrom;
        private LocalTime usableUntil;
        private Integer minOrderAmount;
        private boolean usable;
        private String unusableMessage;
    }

    @Getter @AllArgsConstructor
    public static class ApproveResponse {
        private Long redemptionId;
        private String couponTitle;
        private String memberName;
        private LocalDateTime approvedAt;
    }

    @Getter @AllArgsConstructor
    public static class HistoryItem {
        private Long redemptionId;
        private String couponTitle;
        private String memberName;
        private String approvedByName;
        private LocalDateTime approvedAt;
    }

    @Getter @AllArgsConstructor
    public static class HistoryResponse {
        private String merchantName;
        private LocalDate date;
        private int count;
        private List<HistoryItem> items;
    }
}
