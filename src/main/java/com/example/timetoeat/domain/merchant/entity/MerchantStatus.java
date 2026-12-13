package com.example.timetoeat.domain.merchant.entity;

/** 가게 상태(#805). SQL 로 등록한 예전 가맹점은 APPROVED. 승인된 가게만 쿠폰 승인·소식 쓰기를 한다. */
public enum MerchantStatus { PENDING, APPROVED, REJECTED, SUSPENDED }
