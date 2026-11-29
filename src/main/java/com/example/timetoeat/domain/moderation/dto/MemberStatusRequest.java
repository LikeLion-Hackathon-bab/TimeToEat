package com.example.timetoeat.domain.moderation.dto;

import com.example.timetoeat.domain.member.entity.MemberStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 관리자가 회원을 정지(SUSPENDED)하거나 정지를 푼다(ACTIVE). WITHDRAWN은 받지 않는다. */
public record MemberStatusRequest(
        @NotNull(message = "상태를 골라 주세요.") MemberStatus status,
        @Size(max = 500, message = "사유는 500자까지 쓸 수 있습니다.") String reason
) {}
