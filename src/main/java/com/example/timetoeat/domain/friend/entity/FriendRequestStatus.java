package com.example.timetoeat.domain.friend.entity;

/** 친구 요청 상태. PENDING 만 열린 요청이고 나머지는 닫힌 상태다(다시 열지 않는다). */
public enum FriendRequestStatus {
    PENDING,
    ACCEPTED,
    DECLINED,
    CANCELED,
    /** 차단 등으로 서버가 닫음 */
    CLOSED
}
