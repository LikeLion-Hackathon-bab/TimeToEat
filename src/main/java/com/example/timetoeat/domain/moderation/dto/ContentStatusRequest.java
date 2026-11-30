package com.example.timetoeat.domain.moderation.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 글·댓글 숨김(true)과 복구(false). */
public record ContentStatusRequest(
        @NotNull(message = "숨김 여부를 골라 주세요.") Boolean hidden,
        @Size(max = 500, message = "사유는 500자까지 쓸 수 있습니다.") String reason
) {}
