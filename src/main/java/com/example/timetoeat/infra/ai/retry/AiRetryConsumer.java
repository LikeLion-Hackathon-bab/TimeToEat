package com.example.timetoeat.infra.ai.retry;

import com.example.timetoeat.infra.ai.FoodInferenceRunner;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.infra.ai.AiImageFiles;
import com.example.timetoeat.infra.ai.AiRequestRejectedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.rabbitmq", name = "enabled", havingValue = "true")
public class AiRetryConsumer {

    private final FoodInferenceRunner foodInferenceRunner;

    /** 메시지에는 사진 주소가 들어 있다. 다시 내려받아 추론한다(임시 파일은 보낸 쪽에서 이미 지웠다). */
    @RabbitListener(queues = AiRetryConfig.QUEUE)
    public void consume(AiInferRequestMessage msg) throws Exception {
        try {
            foodInferenceRunner.inferAndSave(msg.getArticleId(), msg.getAuthorId(), msg.getImageUrl(), msg.getMealAtKst());
        } catch (AiImageFiles.RejectedImageException | AiRequestRejectedException | CustomException ex) {
            // 다시 해도 같은 결과(허용되지 않은 사진, food-ai 가 거절한 요청, 지워진 글). 재전달하지 않는다.
            log.warn("AI retry dropped. articleId={}, reason={}", msg.getArticleId(), ex.getMessage());
            foodInferenceRunner.markFailed(msg.getArticleId(), msg.getImageUrl());
        }
    }
}
