package com.example.timetoeat.infra.ai;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@ConfigurationProperties(prefix = "app.ai")
public class AiProperties {

    private final String foodBaseUrl;
    private final String recoBaseUrl;
    private final String tasteBaseUrl;
    private final String outboundKey;
    private final int timeoutMillis;
    /**
     * 사진 추론(food-ai) 응답 제한. CPU 추론이라 동시 5건이면 3초를 넘는다(부하 측정).
     * 글쓰기 요청과 떨어져 뒤에서 돌기 때문에 추천(timeoutMillis)보다 길게 둔다.
     */
    private final int foodTimeoutMillis;
    /** food-ai 에 동시에 보내는 추론 수. 같은 CPU 를 Spring·Socket 과 나눠 쓰므로 작게 둔다. */
    private final int foodConcurrency;

    public AiProperties(String foodBaseUrl, String recoBaseUrl, String tasteBaseUrl,
                        String outboundKey, Integer timeoutMillis) {
        this(foodBaseUrl, recoBaseUrl, tasteBaseUrl, outboundKey, timeoutMillis, null, null);
    }

    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public AiProperties(String foodBaseUrl, String recoBaseUrl, String tasteBaseUrl,
                        String outboundKey, Integer timeoutMillis,
                        Integer foodTimeoutMillis, Integer foodConcurrency) {

        this.foodBaseUrl = foodBaseUrl;
        this.recoBaseUrl = recoBaseUrl;
        this.tasteBaseUrl = tasteBaseUrl;
        this.outboundKey = outboundKey;
        this.timeoutMillis = timeoutMillis == null ? 3000 : timeoutMillis;
        this.foodTimeoutMillis = foodTimeoutMillis == null ? 15000 : foodTimeoutMillis;
        this.foodConcurrency = foodConcurrency == null || foodConcurrency < 1 ? 2 : foodConcurrency;
    }

    /**
     * AI 서버로 나가는 호출에 붙일 키가 있을 때만 호출한다(보안 점검 M4).
     * 공개 기본값을 없앴으므로 AI_OUTBOUND_KEY가 비면 AI 호출을 끈다(기동은 막지 않는다).
     */
    public boolean isEnabled() {
        return outboundKey != null && !outboundKey.isBlank();
    }

    /** 꺼져 있으면 HTTP 호출 전에 실패시킨다. 호출부는 지금처럼 RuntimeException으로 처리한다(추천 503 등). */
    public void requireEnabled() {
        if (!isEnabled()) throw new AiDisabledException();
    }

    public static class AiDisabledException extends IllegalStateException {
        public AiDisabledException() { super("AI_OUTBOUND_KEY가 없어 AI 호출이 꺼져 있습니다."); }
    }
}
