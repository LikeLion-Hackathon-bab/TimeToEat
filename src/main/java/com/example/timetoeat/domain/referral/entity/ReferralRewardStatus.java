package com.example.timetoeat.domain.referral.entity;

/**
 * 추천 관계의 보상 상태(#354).
 * PENDING: 코드를 등록함. 가입한 사람의 첫 식사 인증을 기다린다(가입만으로는 보상 없음).
 * QUALIFIED: 첫 인증을 했지만 보상 재고가 없어 기다린다. 재고가 생기면 다시 지급한다.
 * REWARDED: 보상 쿠폰을 줬다. 이후 글을 지워도 회수하지 않는다.
 * EXPIRED: 등록 뒤 정한 기간 안에 첫 인증이 없었다.
 */
public enum ReferralRewardStatus { PENDING, QUALIFIED, REWARDED, EXPIRED }
