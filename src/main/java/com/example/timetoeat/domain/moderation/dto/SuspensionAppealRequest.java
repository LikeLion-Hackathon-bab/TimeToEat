package com.example.timetoeat.domain.moderation.dto;

/** 정지 이의 제기 본문. 길이·글자 검사는 서비스에서 한다(다듬은 뒤 길이로 본다). */
public record SuspensionAppealRequest(String reason) {}
