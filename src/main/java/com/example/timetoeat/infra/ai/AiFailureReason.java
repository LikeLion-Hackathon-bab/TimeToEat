package com.example.timetoeat.infra.ai;

import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * AI 서버 호출 실패를 로그에 남길 짧은 이유. 예외 종류·주소·응답 본문은 넣지 않는다.
 * WebClient 예외 메시지에는 "POST http://food-ai:8000/v1/infer" 같은 내부 주소가 들어 있어
 * ex.toString()·스택을 그대로 남기면 로그를 보는 사람에게 내부 구성이 보인다.
 * 돌려주는 값: "http 503" | "timeout" | "connect failed" | "unknown host" | "connection closed" | "error".
 */
public final class AiFailureReason {

    private AiFailureReason() {
    }

    public static String of(Throwable e) {
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        for (Throwable t = e; t != null && seen.put(t, Boolean.TRUE) == null; t = t.getCause()) {
            if (t instanceof AiHttpFailureException h) return "http " + h.status();
            if (t instanceof WebClientResponseException r) return "http " + r.getStatusCode().value();
            if (t instanceof java.util.concurrent.TimeoutException
                    || t instanceof java.net.SocketTimeoutException
                    || t instanceof io.netty.handler.timeout.TimeoutException
                    || t instanceof io.netty.channel.ConnectTimeoutException) return "timeout";
            if (t instanceof java.net.UnknownHostException) return "unknown host";
            if (t instanceof java.net.ConnectException) return "connect failed";
            if (t instanceof java.nio.channels.ClosedChannelException
                    || t instanceof reactor.netty.http.client.PrematureCloseException) return "connection closed";
        }
        return "error";
    }
}
