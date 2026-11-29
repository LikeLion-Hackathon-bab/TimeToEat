package com.example.timetoeat.infra.ai.retry;

import com.example.timetoeat.infra.ai.FoodInferenceRunner;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.rabbitmq", name = "enabled", havingValue = "true")
public class AiRetryConsumer {

    private final FoodInferenceRunner foodInferenceRunner;

    /** 메시지에는 사진 주소가 들어 있다. 다시 내려받아 추론한다(임시 파일은 보낸 쪽에서 이미 지웠다). */
    @RabbitListener(queues = AiRetryConfig.QUEUE)
    public void consume(AiInferRequestMessage msg) throws Exception {
        foodInferenceRunner.inferAndSave(msg.getArticleId(), msg.getAuthorId(), msg.getImageUrl(), msg.getMealAtKst());
    }
}
