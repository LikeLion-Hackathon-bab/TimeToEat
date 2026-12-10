package com.example.timetoeat.global.config;

import org.redisson.config.Config;
import org.redisson.spring.starter.RedissonAutoConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Redisson 풀 크기. 기본값(쉬는 연결 24·최대 64, netty 스레드 32, 작업 스레드 16)은 2 vCPU 서버에 크다.
 * 시작하자마자 Redis 연결 25개와 스레드 수십 개가 생겼다(배포가 겹치면 두 배). Spring 은 잠금과 짧은 키만 쓴다(PB-5).
 * 잠금 대기용 구독 연결은 기본값 그대로 둔다. 단일 서버 설정일 때만 바꾼다.
 */
@Configuration
public class RedissonPoolConfig {
    static final int NETTY_THREADS = 4;
    static final int THREADS = 2;
    static final int MIN_IDLE = 2;
    static final int POOL_SIZE = 16;

    @Bean
    RedissonAutoConfigurationCustomizer redissonPoolSize() {
        return RedissonPoolConfig::apply;
    }

    static void apply(Config c) {
        c.setNettyThreads(NETTY_THREADS);
        c.setThreads(THREADS);
        if (c.isSingleConfig()) {
            c.useSingleServer()
                    .setConnectionMinimumIdleSize(MIN_IDLE)
                    .setConnectionPoolSize(POOL_SIZE);
        }
    }
}
