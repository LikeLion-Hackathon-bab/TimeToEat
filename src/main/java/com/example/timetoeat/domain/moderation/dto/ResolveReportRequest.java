package com.example.timetoeat.domain.moderation.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 신고 처리. action: DISMISS(기각), HIDE_CONTENT(글·댓글 숨김), SUSPEND_MEMBER(작성자 정지).
 * version: 화면이 읽은 신고 버전. 그 사이 다른 관리자가 처리했으면 409.
 */
public record ResolveReportRequest(
        @NotNull(message = "조치를 골라 주세요.") Action action,
        @Size(max = 500, message = "사유는 500자까지 쓸 수 있습니다.") String note,
        Long version
) {
    public enum Action { DISMISS, HIDE_CONTENT, SUSPEND_MEMBER }
}
