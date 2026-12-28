package com.example.timetoeat.domain.merchant.entity;

/**
 * 가게 상태(#805). SQL 로 등록한 예전 가맹점은 APPROVED. 승인된 가게만 쿠폰 승인·소식 쓰기를 한다.
 * CLOSED: 마지막 사장님·직원이 탈퇴해 가게 등록이 끝남(사장님 약관 5장). 이름만 쿠폰 사용 기록용으로 남긴다.
 */
public enum MerchantStatus { PENDING, APPROVED, REJECTED, SUSPENDED, CLOSED }
