package com.example.timetoeat.infra.ai;

/**
 * AI 서버가 오류 코드로 답했다(다시 해 볼 만한 것). 메시지에는 코드만 넣는다(주소·응답 본문 없음).
 * 다시 해도 같은 4xx 는 {@link AiRequestRejectedException}.
 */
public class AiHttpFailureException extends RuntimeException {
    private final int status;

    public AiHttpFailureException(int status) {
        super("http " + status);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
