package com.example.timetoeat.infra.ai.retry;

import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.infra.ai.AiImageFiles;
import com.example.timetoeat.infra.ai.AiRequestRejectedException;
import com.example.timetoeat.infra.ai.FoodInferenceRunner;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 재시도 소비자는 메시지의 사진 주소를 FoodInferenceRunner 로 넘긴다. 허용되지 않은 주소(로컬 경로 등)와 업무 오류는 버리고, 일시 오류는 재전달되게 던진다. */
class AiRetryConsumerTest {
    private static final LocalDateTime MEAL = LocalDateTime.of(2026, 11, 29, 12, 0);
    private final FoodInferenceRunner runner = mock(FoodInferenceRunner.class);
    private final AiRetryConsumer consumer = new AiRetryConsumer(runner);

    private static AiInferRequestMessage msg(String url) {
        return new AiInferRequestMessage(7L, 3L, url, MEAL);
    }

    @Test
    void passesImageUrlToRunner() throws Exception {
        consumer.consume(msg("https://cdn.example.invalid/a.jpg"));
        verify(runner).inferAndSave(7L, 3L, "https://cdn.example.invalid/a.jpg", MEAL);
    }

    @Test
    void localPathRejectedByFetcherIsDropped() throws Exception {
        doThrow(new AiImageFiles.RejectedImageException("https 아님"))
                .when(runner).inferAndSave(anyLong(), anyLong(), eq("/etc/hostname"), any());
        assertDoesNotThrow(() -> consumer.consume(msg("/etc/hostname")));
    }

    @Test
    void businessErrorIsDropped() throws Exception {
        doThrow(new CustomException(GlobalErrorCode.NOT_FOUND))
                .when(runner).inferAndSave(anyLong(), anyLong(), anyString(), any());
        assertDoesNotThrow(() -> consumer.consume(msg("https://cdn.example.invalid/a.jpg")));
    }

    @Test
    void requestRejectedByAiIsDropped() throws Exception {
        doThrow(new AiRequestRejectedException("422"))
                .when(runner).inferAndSave(anyLong(), anyLong(), anyString(), any());
        assertDoesNotThrow(() -> consumer.consume(msg("https://cdn.example.invalid/a.jpg")));
    }

    @Test
    void transientFailureIsRethrownForRedelivery() throws Exception {
        doThrow(new IllegalStateException("down"))
                .when(runner).inferAndSave(anyLong(), anyLong(), anyString(), any());
        assertThrows(AiRetryFailedException.class, () -> consumer.consume(msg("https://cdn.example.invalid/a.jpg")));
    }
}
