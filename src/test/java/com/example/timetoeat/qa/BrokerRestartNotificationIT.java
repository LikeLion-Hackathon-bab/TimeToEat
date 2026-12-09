package com.example.timetoeat.qa;

import com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P-1: RabbitMQ 가 멈춘 동안 마감된 공고의 매칭 완료 알림이 영영 생기지 않았다.
 * 실제 RabbitMQ 컨테이너를 멈췄다가 다시 켠다(QA_RABBIT_CONTAINER 에 컨테이너 이름, docker CLI 필요).
 * 다시 켠 뒤 밀린 이벤트가 나가서 공고마다 3명(모집자 + 참여자 2명)에게 알림이 생겨야 한다.
 */
@DirtiesContext
@TestPropertySource(properties = {
        // 소비자는 남은 메시지를 지운 뒤 시험 안에서 켠다. 뜰 때 켜면 앞 시험의 메시지를 먼저 받는다(#677)
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "app.event-outbox.relay-enabled=true",
        "app.event-outbox.relay-delay-ms=1000"
})
class BrokerRestartNotificationIT extends QaIntegrationSupport {
    private static final String CONTAINER = System.getenv("QA_RABBIT_CONTAINER");
    private static final int POSTS = 5;

    @Autowired ParticipationUseCase participation;
    @Autowired AmqpAdmin admin;
    @Autowired RabbitListenerEndpointRegistry listeners;

    @BeforeAll
    static void needsContainer() {
        assumeTrue(CONTAINER != null && !CONTAINER.isBlank(), "QA_RABBIT_CONTAINER 가 없어 건너뜀");
    }

    @AfterAll
    static void brokerBackOn() throws Exception {
        if (CONTAINER != null && !CONTAINER.isBlank()) { docker("start", CONTAINER); waitBroker(); }
    }

    @Test
    void matchingNotificationsArriveAfterBrokerRestart() throws Exception {
        listeners.stop(); // 이전 시험이 남긴 메시지를 지운다
        admin.purgeQueue("matching-queue", false);
        admin.purgeQueue("notification-queue", false);
        // auto-startup=false 라 registry.start() 는 stop() 뒤에 소비자를 켜지 않는다. 하나씩 켠다
        listeners.getListenerContainers().forEach(c -> c.start());

        List<Long> postIds = new ArrayList<>();
        List<Long> lastJoiners = new ArrayList<>();
        for (int i = 0; i < POSTS; i++) {
            var owner = member("모집자" + i);
            var first = member("첫친구" + i);
            var post = openPost(owner, 2);
            participation.apply(new MemberId(first.getId()), new PostId(post.getId()));
            postIds.add(post.getId());
            lastJoiners.add(member("막친구" + i).getId());
        }

        docker("stop", CONTAINER);
        for (int i = 0; i < POSTS; i++) {
            participation.apply(new MemberId(lastJoiners.get(i)), new PostId(postIds.get(i)));
            assertEquals("CLOSED", jdbc.queryForObject("select status from post where id=?", String.class, postIds.get(i)));
        }
        Thread.sleep(5_000); // 커밋 뒤 발행 시도가 실패할 시간
        assertEquals(0, matchedNotifications(postIds), "브로커가 멈췄는데 알림이 생겼다");

        docker("start", CONTAINER);
        waitBroker();

        long deadline = System.currentTimeMillis() + 60_000;
        int count = 0;
        while (System.currentTimeMillis() < deadline) {
            count = matchedNotifications(postIds);
            if (count >= POSTS * 3) break;
            Thread.sleep(500);
        }
        System.out.println("QA P-1 matching notifications after restart = " + count + " / " + POSTS * 3);
        assertEquals(POSTS * 3, count, "브로커가 돌아온 뒤 매칭 완료 알림 수");
        assertEquals(POSTS * 3, jdbc.queryForObject("select count(*) from notification where type='MATCHING_COMPLETED' and body like '강남역 %'",
                Integer.class), "다시 보낸 이벤트의 한글(장소)이 깨졌다");
    }

    private int matchedNotifications(List<Long> postIds) {
        int n = 0;
        for (Long id : postIds) {
            n += jdbc.queryForObject("select count(*) from notification where type='MATCHING_COMPLETED' and url=?",
                    Integer.class, "/announcement/waiting/" + id);
        }
        return n;
    }

    static void docker(String... args) throws Exception {
        var cmd = new ArrayList<String>();
        cmd.add("docker");
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).inheritIO().start();
        assertTrue(p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0, "docker " + String.join(" ", args) + " 실패");
    }

    static void waitBroker() throws Exception {
        long deadline = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < deadline) {
            Process p = new ProcessBuilder("docker", "exec", CONTAINER, "rabbitmq-diagnostics", "-q", "check_port_connectivity")
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            if (p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0) return;
            Thread.sleep(1_000);
        }
        fail("RabbitMQ 가 다시 뜨지 않았다");
    }
}
