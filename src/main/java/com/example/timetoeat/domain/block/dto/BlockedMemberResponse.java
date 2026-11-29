package com.example.timetoeat.domain.block.dto;

import java.time.LocalDateTime;

/** 내가 차단한 회원 한 명(설정 > 차단한 회원). */
public record BlockedMemberResponse(Long memberId, String username, String profileImageUrl, LocalDateTime blockedAt) {}
