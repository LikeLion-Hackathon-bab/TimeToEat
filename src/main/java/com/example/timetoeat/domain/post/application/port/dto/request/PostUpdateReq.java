package com.example.timetoeat.domain.post.application.port.dto.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 공고 수정 요청(PATCH). 바꿀 칸만 보낸다. 빈 칸(null)은 그대로 둔다.
 * 값 규칙은 작성(PostReq)과 같다: 메시지 1~100자, 장소 1~255자, 인원 1 이상.
 */
@Schema(description = "공고 수정 요청")
public record PostUpdateReq(
        @Schema(description = "친구에게 전할 메시지")
        @Size(max = 100, message = "메시지는 100자 이내여야 합니다.")
        @Pattern(regexp = "(?s).*\\S.*", message = "메시지를 입력해야 합니다.")
        String message,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm", timezone = "Asia/Seoul")
        @Schema(description = "만날 시간", example = "2025-08-20T15:30", pattern = "yyyy-MM-dd'T'HH:mm")
        LocalDateTime meetingAt,
        @Schema(description = "만날 장소")
        @Size(max = 255, message = "장소는 255자 이내여야 합니다.")
        @Pattern(regexp = "(?s).*\\S.*", message = "만날 장소를 입력해야 합니다.")
        String location,
        @Schema(description = "인원 수(제한 없음 = 2147483647)")
        @Min(value = 1, message = "모집 인원은 1명 이상이어야 합니다.")
        Integer targetCount,
        @Schema(description = "화면이 보고 있던 공고 버전(GET 응답의 version)")
        @NotNull(message = "공고 버전이 필요합니다.")
        Long version
) {
}
