package com.example.timetoeat.infra.ai.retry;

/**
 * 재시도 큐에서 다시 해 본 추론이 실패했다. 원래 예외를 원인으로 달지 않는다.
 * 리스너 실패는 Spring AMQP 가 스택과 함께 남기는데, 원래 예외 메시지에는 AI 서버 내부 주소가 들어 있다.
 */
public class AiRetryFailedException extends RuntimeException {
    public AiRetryFailedException(String reason) {
        super("AI retry failed: " + reason);
    }
}
