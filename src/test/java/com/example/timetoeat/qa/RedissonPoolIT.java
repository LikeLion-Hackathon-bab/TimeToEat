package com.example.timetoeat.qa;

import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** PB-5: 앱이 실제로 띄운 Redisson 이 줄인 풀 크기를 쓰고, 잠금이 그대로 된다. */
class RedissonPoolIT extends QaIntegrationSupport {
    @Autowired RedissonClient redissonClient;

    @Test
    void appRedissonUsesSmallPoolAndLocksStillWork() {
        var c = redissonClient.getConfig();
        assertThat(c.getNettyThreads()).isEqualTo(4);
        assertThat(c.getThreads()).isEqualTo(2);
        var lock = redissonClient.getLock("qa:redisson-pool-it");
        assertThat(lock.tryLock()).isTrue();
        lock.unlock();
    }
}
