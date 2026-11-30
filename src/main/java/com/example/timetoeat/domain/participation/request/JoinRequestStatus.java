package com.example.timetoeat.domain.participation.request;

/** 승인제 공고 참가 신청 상태(E2E-12). 승인되면 참여 행이 생긴다. 신청을 거두면 행을 지운다. */
public enum JoinRequestStatus {
    PENDING, APPROVED, REJECTED
}
