package com.example.timetoeat.domain.moderation.dto;

import jakarta.validation.constraints.NotNull;

/** 관리자가 이의 제기를 처리한다. accept=true 면 정지를 푼다. 받아들이지 않을 때는 note(회원에게 보이는 답)가 필요하다. */
public record AppealDecisionRequest(@NotNull Boolean accept, String note) {}
