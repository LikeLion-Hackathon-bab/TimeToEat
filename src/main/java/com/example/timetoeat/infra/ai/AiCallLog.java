package com.example.timetoeat.infra.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.concurrent.Callable;
import java.util.regex.Pattern;

/**
 * AI 서버 호출마다 남기는 한 줄 로그(로거 이름 ai_call). 운영에서 grep·awk 로 보기 쉽게 key=value 고정 순서로 쓴다.
 * <pre>ai_call service=food op=infer status=ok http=200 ms=840 model_version=... article=12 decided=01011001 cands=3 items=2 attempt=1</pre>
 * 값이 없으면 "-". 회원 id·사진 주소·AI 서버 주소·키는 넣지 않는다.
 * status 는 ok | http_4xx | http_5xx | timeout | error. http 는 응답이 없으면 "-".
 * attempt 는 같은 작업의 몇 번째 시도인지(1부터). 호출부가 {@link #withAttempt} 로 알려 주지 않으면 1.
 */
public final class AiCallLog {

    static final Logger LOG = LoggerFactory.getLogger("ai_call");

    /** model_version 에 허용하는 글자. 응답에 이상한 값이 와도 로그 줄이 깨지지 않게 한다. */
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._@+\\-]{1,120}");

    private static final ThreadLocal<Integer> ATTEMPT = new ThreadLocal<>();

    private AiCallLog() {
    }

    /** 이 스레드에서 work 가 부르는 AI 호출에 attempt 번호를 붙인다. */
    public static <T> T withAttempt(int attempt, Callable<T> work) throws Exception {
        Integer before = ATTEMPT.get();
        ATTEMPT.set(attempt);
        try {
            return work.call();
        } finally {
            if (before == null) ATTEMPT.remove(); else ATTEMPT.set(before);
        }
    }

    static int currentAttempt() {
        Integer a = ATTEMPT.get();
        return a == null ? 1 : a;
    }

    /** 성공한 호출. */
    static void ok(String service, String op, int http, long ms, String modelVersion,
                   Long articleId, String decided, Integer cands, Integer items) {
        LOG.info(line(service, op, "ok", String.valueOf(http), ms, modelVersion, articleId, decided, cands, items, currentAttempt()));
    }

    /**
     * 실패한 호출. httpStatus 는 응답 코드를 알면 그 값, 모르면 0(예외에서 찾아 본다).
     * 시간 초과·연결 실패는 http=-.
     */
    static void failed(String service, String op, Throwable e, int httpStatus, long ms, Long articleId) {
        int http = httpStatus > 0 ? httpStatus : httpOf(e);
        String status = http >= 500 ? "http_5xx" : http >= 400 ? "http_4xx" : isTimeout(e) ? "timeout" : "error";
        LOG.warn(line(service, op, status, http > 0 ? String.valueOf(http) : "-", ms, null, articleId, null, null, null, currentAttempt()));
    }

    static String line(String service, String op, String status, String http, long ms, String modelVersion,
                       Long articleId, String decided, Integer cands, Integer items, int attempt) {
        return "ai_call service=" + service
                + " op=" + op
                + " status=" + status
                + " http=" + http
                + " ms=" + ms
                + " model_version=" + (modelVersion != null && SAFE.matcher(modelVersion).matches() ? modelVersion : "-")
                + " article=" + (articleId == null ? "-" : articleId)
                + " decided=" + (decided == null || decided.isBlank() ? "-" : decided)
                + " cands=" + (cands == null ? "-" : cands)
                + " items=" + (items == null ? "-" : items)
                + " attempt=" + attempt;
    }

    static long msSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private static int httpOf(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof WebClientResponseException r) return r.getStatusCode().value();
        }
        return 0;
    }

    static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.util.concurrent.TimeoutException
                    || t instanceof java.net.SocketTimeoutException
                    || t instanceof io.netty.handler.timeout.TimeoutException
                    || t instanceof io.netty.channel.ConnectTimeoutException) {
                return true;
            }
            if (t.getCause() == t) break;
        }
        return false;
    }
}
