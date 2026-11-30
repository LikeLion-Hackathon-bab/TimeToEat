package com.example.timetoeat.domain.post.application.port.dto.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 공고 작성 요청. 열 크기(location 255, message 100)를 넘거나 필수 값이 빠지면 400.
 * targetCount 는 상한이 없다: Client 가 "제한 없음"을 int 최댓값(2147483647)으로 보낸다(targetCount.ts).
 */
@Schema(description = "공지 요청")
public record PostReq(
        @Schema(description = "인원 수(제한 없음 = 2147483647)")
        @Min(value = 1, message = "모집 인원은 1명 이상이어야 합니다.")
        int targetCount,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm", timezone = "Asia/Seoul")
        @Schema(
                description = "시간",
                example = "2025-08-20T15:30",
                pattern = "yyyy-MM-dd'T'HH:mm"
        )
        @NotNull(message = "만날 시간을 입력해야 합니다.")
        LocalDateTime meetingAt,
        @Schema(description = "만날 장소")
        @NotBlank(message = "만날 장소를 입력해야 합니다.")
        @Size(max = 255, message = "장소는 255자 이내여야 합니다.")
        String location,
        @Schema(description = "친구에게 전할 메세지")
        @NotBlank(message = "메시지를 입력해야 합니다.")
        @Size(max = 100, message = "메시지는 100자 이내여야 합니다.")
        String message,
        @Schema(description = "승인 후 참여(생략하면 false, 바로 참여)")
        Boolean approvalRequired
) {
    public boolean approval() {
        return Boolean.TRUE.equals(approvalRequired);
    }
}
