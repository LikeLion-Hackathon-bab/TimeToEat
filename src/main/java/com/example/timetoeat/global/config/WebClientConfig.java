package com.example.timetoeat.global.config;

import com.example.timetoeat.infra.ai.AiProperties;

import io.netty.channel.ChannelOption;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.handler.timeout.WriteTimeoutHandler;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;

import reactor.netty.http.client.HttpClient;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableConfigurationProperties(AiProperties.class)
@RequiredArgsConstructor
public class WebClientConfig {

    private final AiProperties props;

    @Bean("aiWebClient") // 이름 고정
    public WebClient aiWebClient() {
        return build(props.getTimeoutMillis(), props.getTimeoutMillis());
    }

    /** food-ai 사진 추론 전용. 연결은 짧게, 응답은 foodTimeoutMillis 까지 기다린다. */
    @Bean("foodAiWebClient")
    public WebClient foodAiWebClient() {
        return build(props.getTimeoutMillis(), props.getFoodTimeoutMillis());
    }

    private static WebClient build(int connectMillis, int responseMillis) {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, connectMillis)
                .responseTimeout(Duration.ofMillis(responseMillis))
                .doOnConnected(c -> c
                        .addHandlerLast(new ReadTimeoutHandler(responseMillis, TimeUnit.MILLISECONDS))
                        .addHandlerLast(new WriteTimeoutHandler(responseMillis, TimeUnit.MILLISECONDS)));

        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .exchangeStrategies(ExchangeStrategies.builder()
                        .codecs(cfg -> cfg.defaultCodecs().maxInMemorySize(2 * 1024 * 1024))
                        .build())
                .build();
    }

    /**
     * Socket 서버 호출용(MatchingPostService). 이전에는 시간 제한이 없어, Socket 이 연결만 받고 답하지 않으면
     * 비동기 호출(sendAnnouncement 등)이 연결을 무기한 붙잡았다. 동기 호출은 block(4초)로 끊기지만 연결은 남았다.
     */
    @Bean
    @Primary
    public WebClient defaultWebClient(
            @org.springframework.beans.factory.annotation.Value("${matching.socket-timeout-millis:5000}") int timeoutMillis) {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, Math.min(timeoutMillis, 3000))
                .responseTimeout(Duration.ofMillis(timeoutMillis));
        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
    }
}
