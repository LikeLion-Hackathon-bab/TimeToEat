package com.example.timetoeat.global.config;

import com.example.timetoeat.domain.notification.listener.NotificationTriggerListener;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.global.event.AfterCommitPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 종료 대기 시간 합이 컨테이너 정지 제한보다 짧은지(#579).
 * 넘으면 docker 가 SIGKILL 로 끝내 알림 큐 꼬리와 못 보낸 이벤트 발행이 잘린다.
 * 단계는 차례로 돈다: 웹 요청 마무리 → RabbitMQ 소비자 정지 → 빈 정리(알림 실행기, 푸시 실행기, outbox 발행 스레드).
 * 대기 시간을 늘리거나 정지 제한을 줄이면 이 시험이 깨진다. 그때는 둘을 같이 맞춘다.
 */
class ShutdownBudgetTest {
    /** 로그·DB 연결 닫기 등 나머지 정리에 남겨 둘 여유. */
    private static final Duration MARGIN = Duration.ofSeconds(10);

    @Test
    void shutdownWaitsFitInTheStopGracePeriod() throws Exception {
        var app = new YamlPropertiesFactoryBean();
        app.setResources(new FileSystemResource("src/main/resources/application.yml"));
        var yml = app.getObject();
        assertThat(yml.getProperty("server.shutdown")).isEqualTo("graceful");
        Duration phase = DurationStyle.detectAndParse(defaultOf(yml.getProperty("spring.lifecycle.timeout-per-shutdown-phase")));

        Map<String, Duration> waits = new LinkedHashMap<>();
        waits.put("웹 요청 마무리(timeout-per-shutdown-phase)", phase);
        waits.put("RabbitMQ 소비자 정지", min(phase, Duration.ofMillis(AbstractMessageListenerContainer.DEFAULT_SHUTDOWN_TIMEOUT)));
        waits.put("앱 안 알림 실행기", notificationExecutorWait());
        waits.put("outbox 발행 스레드", Duration.ofSeconds(AfterCommitPublisher.SHUTDOWN_WAIT_SECONDS));
        waits.put("웹 푸시 실행기", pushExecutorWait());
        Duration total = waits.values().stream().reduce(Duration.ZERO, Duration::plus);

        Duration grace = stopGracePeriod();
        assertThat(total.plus(MARGIN))
                .as("종료 대기 %s 합 %ss + 여유 %ss 가 정지 제한 %ss 보다 길다", waits, total.toSeconds(), MARGIN.toSeconds(), grace.toSeconds())
                .isLessThanOrEqualTo(grace);
    }

    /** 서버 compose 를 맞추는 server-ops stop-grace 작업, deploy.sh 의 docker stop -t, 저장소 compose 가 같은 값인지. */
    private static Duration stopGracePeriod() throws Exception {
        String ops = Files.readString(Path.of(".github/workflows/server-ops.yml"));
        int compose = group(ops, "\"application\":\\s*\"(\\d+)s\"");
        int dockerStop = group(ops, "replace\\(\"docker stop -t \\d+\", \"docker stop -t (\\d+)\"\\)");
        int repoCompose = group(Files.readString(Path.of("docker-compose.prod.yml")),
                "(?s)\\n  application:\\n.*?stop_grace_period:\\s*(\\d+)s");
        assertThat(dockerStop).as("deploy.sh docker stop -t").isEqualTo(compose);
        assertThat(repoCompose).as("docker-compose.prod.yml").isEqualTo(compose);
        return Duration.ofSeconds(compose);
    }

    private static Duration notificationExecutorWait() {
        var listener = new NotificationTriggerListener(mock(NotificationTriggerRecorder.class));
        try {
            Object executor = ReflectionTestUtils.getField(listener, "executor");
            return Duration.ofMillis((Long) ReflectionTestUtils.getField(executor, "awaitTerminationMillis"));
        } finally {
            ReflectionTestUtils.invokeMethod(listener, "shutdown");
        }
    }

    /** 웹 푸시 전용 실행기(#566)가 있으면 그 대기 시간. 없으면 0. */
    private static Duration pushExecutorWait() throws Exception {
        try {
            Class<?> c = Class.forName("com.example.timetoeat.infra.push.AsyncPushSender");
            return Duration.ofSeconds(c.getField("AWAIT_TERMINATION_SECONDS").getInt(null));
        } catch (ClassNotFoundException e) {
            return Duration.ZERO;
        }
    }

    private static String defaultOf(String value) {
        Matcher m = Pattern.compile("^\\$\\{[^:}]+:([^}]+)}$").matcher(value);
        return m.matches() ? m.group(1) : value;
    }

    private static int group(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        assertThat(m.find()).as("찾지 못함: %s", regex).isTrue();
        return Integer.parseInt(m.group(1));
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
