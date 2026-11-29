package com.example.timetoeat.domain.member.dto.request;

import com.example.timetoeat.domain.member.entity.WithdrawalReason;

/** confirmed: 안내를 확인했다는 체크(필수). reason: 탈퇴 이유(선택). */
public record WithdrawRequest(Boolean confirmed, WithdrawalReason reason) {}
