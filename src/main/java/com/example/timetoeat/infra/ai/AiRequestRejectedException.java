package com.example.timetoeat.infra.ai;

/** food-ai 가 요청을 4xx 로 거절했다. 같은 요청을 다시 보내도 같은 답이라 재시도하지 않는다. */
public class AiRequestRejectedException extends RuntimeException {
    public AiRequestRejectedException(String message) {
        super(message);
    }
}
