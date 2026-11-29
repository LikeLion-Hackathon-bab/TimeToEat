package com.example.timetoeat.domain.member.entity;

/** 탈퇴 이유(선택). 자유 입력은 받지 않는다(개인정보가 섞이지 않게). */
public enum WithdrawalReason {
    NOT_USED,        // 잘 안 쓰게 돼요
    NO_FRIENDS,      // 함께 쓸 친구가 없어요
    INCONVENIENT,    // 쓰기 불편해요
    PRIVACY,         // 개인정보가 걱정돼요
    NEW_ACCOUNT,     // 다른 계정으로 다시 가입할래요
    OTHER            // 기타
}
