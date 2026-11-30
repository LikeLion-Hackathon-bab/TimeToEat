package com.example.timetoeat.domain.coupon.entity;

/**
 * 쿠폰 사용 코드 상태(#355).
 * PENDING: 회원이 코드를 받았다. 120초 안에 직원이 승인해야 한다. 아직 쿠폰은 사용 전이다.
 * APPROVED: 직원이 승인했다. 이때 쿠폰이 사용 처리된다.
 * CANCELLED: 회원이 취소했거나 새 코드를 받아 옛 코드가 무효가 됐다.
 * EXPIRED: 120초가 지났다.
 */
public enum RedemptionStatus { PENDING, APPROVED, CANCELLED, EXPIRED }
