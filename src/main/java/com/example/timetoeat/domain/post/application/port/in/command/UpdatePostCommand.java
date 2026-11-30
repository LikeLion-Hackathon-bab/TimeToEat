package com.example.timetoeat.domain.post.application.port.in.command;

import java.time.LocalDateTime;

/**
 * 공고 수정 값. null 인 칸은 바꾸지 않는다(PATCH). version 은 화면이 보고 있던 공고 버전이다.
 */
public record UpdatePostCommand(
        String message,
        LocalDateTime meetingAt,
        String location,
        Integer targetCount,
        long version
) {
}
