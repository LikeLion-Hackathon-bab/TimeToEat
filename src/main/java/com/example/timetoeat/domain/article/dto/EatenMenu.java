package com.example.timetoeat.domain.article.dto;

import java.time.Instant;

/** 한 회원이 어느 시각에 먹은 메뉴 하나. 같이 먹은 메뉴를 최근 먹은 메뉴에 더할 때 쓴다. */
public record EatenMenu(Long memberId, String code, String label, Instant tsUtc) {
}
