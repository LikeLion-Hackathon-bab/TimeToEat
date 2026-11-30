package com.example.timetoeat.global.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #402: 스케줄러 스레드가 1개(Spring 기본값)라 탈퇴 정리의 카카오 호출처럼 느린 작업이 리마인더·공고 만료·outbox
 * 다시 보내기를 늦췄다. application.yml 의 spring.task.scheduling.pool.size 로 서로 다른 작업은 같이 돌게 한다.
 * 같은 작업은 fixedDelay 라 끝난 뒤에야 다음 실행이 잡혀 겹치지 않는다.
 */
class SchedulingPoolTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withInitializer(ctx -> {
                try {
                    for (var ps : new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))) {
                        ctx.getEnvironment().getPropertySources().addLast(ps);
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            })
            .withUserConfiguration(SchedulingConfig.class, Jobs.class);

    @Test
    void slowJobDoesNotDelayOtherJobs() {
        runner.run(ctx -> {
            assertEquals(4, ctx.getBean(ThreadPoolTaskScheduler.class).getScheduledThreadPoolExecutor().getCorePoolSize());
            var jobs = ctx.getBean(Probe.class);
            assertTrue(jobs.slowStarted.await(2, TimeUnit.SECONDS), "느린 작업이 시작하지 않았다");
            assertTrue(jobs.fastRuns.await(1500, TimeUnit.MILLISECONDS), "느린 작업이 도는 동안 다른 작업이 멈췄다");
            assertEquals(1, jobs.maxSlowConcurrent, "같은 작업이 겹쳐 돌았다");
        });
    }

    static class Probe {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch fastRuns = new CountDownLatch(3);
        private int slowRunning;
        volatile int maxSlowConcurrent;

        @Scheduled(fixedDelay = 10, initialDelay = 0)
        public void slow() throws InterruptedException {
            synchronized (this) { maxSlowConcurrent = Math.max(maxSlowConcurrent, ++slowRunning); }
            slowStarted.countDown();
            Thread.sleep(3_000);
            synchronized (this) { slowRunning--; }
        }

        @Scheduled(fixedDelay = 50, initialDelay = 200)
        public void fast() {
            fastRuns.countDown();
        }
    }

    @Configuration
    static class Jobs {
        @Bean Probe probe() { return new Probe(); }
    }
}
