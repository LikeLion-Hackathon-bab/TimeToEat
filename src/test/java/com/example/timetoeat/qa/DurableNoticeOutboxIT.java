package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingCancelled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.plans.meeting.MeetingCancelService;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.event.AfterCommitPublisher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.DefaultJacksonJavaTypeMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 약속 취소 알림이 outbox 를 거친다(#564).
 * - 취소 트랜잭션 안에서 outbox 행이 생기고, 롤백되면 행도 없다.
 * - 커밋 뒤 보내기 전에 서버가 죽은 경우(행만 남음): 다시 보내기가 보내 알림이 생긴다.
 * - 브로커가 멈춘 동안 취소해도, 다시 켜지면 알림이 생긴다(QA_RABBIT_CONTAINER 가 있을 때만).
 */
@TestPropertySource(properties = {
        "notification.reminder.scheduler.enabled=false",
        "app.event-outbox.relay-enabled=true",
        "app.event-outbox.relay-delay-ms=600000" // 자동으로 돌지 않게 하고 relay() 를 직접 부른다
})
class DurableNoticeOutboxIT extends QaQueueListenerSupport {
    private static final String CONTAINER = System.getenv("QA_RABBIT_CONTAINER");

    @Autowired MeetingCancelService cancels;
    @Autowired ParticipationRepository participations;
    @Autowired AfterCommitPublisher publisher;
    @Autowired RabbitTemplate rabbit;
    @Autowired TransactionTemplate tx;

    @BeforeEach
    void cleanOutbox() {
        jdbc.update("delete from domain_event_outbox");
    }

    @AfterAll
    static void brokerBackOn() throws Exception {
        if (CONTAINER != null && !CONTAINER.isBlank()) {
            BrokerRestartNotificationIT.docker("start", CONTAINER);
            BrokerRestartNotificationIT.waitBroker();
        }
    }

    private PostEntity confirmed(MemberEntity owner, MemberEntity... joined) {
        var at = LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusDays(1).withSecond(0).withNano(0);
        var p = savePost(owner, joined.length, Status.CLOSED, at.minusDays(1), at);
        for (var m : joined) participations.save(new ParticipationEntity(p, m));
        jdbc.update("insert into confirmed_meeting(post_id, restaurant) values (?, '국밥집')", p.getId());
        return p;
    }

    private int notices(long receiver) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type='MEETING_CANCELLED'", Integer.class, receiver);
    }

    private int awaitNotices(long receiver, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (notices(receiver) == 0 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        return notices(receiver);
    }

    private int outboxRows(String routingKey) {
        return jdbc.queryForObject("select count(*) from domain_event_outbox where routing_key=?", Integer.class, routingKey);
    }

    @Test
    void cancelWritesTheNoticeInTheSameTransaction() throws Exception {
        var owner = member("모집자"); var a = member("가람");
        var p = confirmed(owner, a);

        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            cancels.cancelAnnouncement(owner.getId(), p.getId());
            assertEquals(1, outboxRows("notice.event.meeting-cancelled"), "취소와 같은 트랜잭션에서 저장한다");
            throw new IllegalStateException("rollback");
        }));
        assertEquals(0, outboxRows("notice.event.meeting-cancelled"), "롤백되면 outbox 행도 없다");
        assertEquals("CONFIRMED", jdbc.queryForObject("select status from confirmed_meeting where post_id=?", String.class, p.getId()));

        cancels.cancelAnnouncement(owner.getId(), p.getId());
        assertEquals(1, awaitNotices(a.getId(), 15_000), "커밋 뒤 큐를 거쳐 알림이 생긴다");
        assertEquals(0, notices(owner.getId()));
    }

    @Test
    void leftoverRowAfterACrashIsRelayedAndTheNoticeArrives() throws Exception {
        var owner = member("모집자"); var a = member("가람"); var b = member("나래");
        var p = confirmed(owner, a, b);
        // 취소는 커밋됐지만 보내기 전에 서버가 죽은 상황: 약속은 취소 상태이고 outbox 행만 남아 있다
        jdbc.update("update confirmed_meeting set status='CANCELLED' where post_id=?", p.getId());
        var event = new MeetingCancelled(RoomKind.ANNOUNCEMENT, p.getId(), owner.getId(), false,
                List.of(owner.getId(), a.getId(), b.getId()));
        Message m = rabbit.getMessageConverter().toMessage(event, new MessageProperties());
        for (int i = 0; i < 2; i++) // 같은 사건이 두 번 남은 경우도 사람마다 1건
            jdbc.update("insert into domain_event_outbox (routing_key, type_id, payload, attempts, created_at) values (?, ?, ?, 0, ?)",
                    event.getRoutingKey(), m.getMessageProperties().getHeaders().get(DefaultJacksonJavaTypeMapper.DEFAULT_CLASSID_FIELD_NAME),
                    new String(m.getBody(), StandardCharsets.UTF_8), LocalDateTime.now());

        publisher.relay();

        for (var who : List.of(a, b)) assertEquals(1, awaitNotices(who.getId(), 15_000));
        Thread.sleep(1_000);
        for (var who : List.of(a, b)) assertEquals(1, notices(who.getId()), "다시 보내도 사람마다 1건");
        long deadline = System.currentTimeMillis() + 5_000;
        while (outboxRows(event.getRoutingKey()) > 0 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals(0, outboxRows(event.getRoutingKey()));
    }

    @Test
    void cancelWhileTheBrokerIsDownIsNotifiedAfterItComesBack() throws Exception {
        Assumptions.assumeTrue(CONTAINER != null && !CONTAINER.isBlank(), "QA_RABBIT_CONTAINER 가 없어 건너뜀");
        var owner = member("모집자"); var a = member("가람");
        var p = confirmed(owner, a);

        BrokerRestartNotificationIT.docker("stop", CONTAINER);
        cancels.cancelAnnouncement(owner.getId(), p.getId());
        Thread.sleep(5_000); // 커밋 뒤 발행 시도가 실패할 시간
        assertEquals(0, notices(a.getId()), "브로커가 멈췄는데 알림이 생겼다");
        assertEquals(1, outboxRows("notice.event.meeting-cancelled"), "못 보낸 사건은 표에 남는다");

        BrokerRestartNotificationIT.docker("start", CONTAINER);
        BrokerRestartNotificationIT.waitBroker();
        long deadline = System.currentTimeMillis() + 60_000;
        while (notices(a.getId()) == 0 && System.currentTimeMillis() < deadline) {
            publisher.relay();
            Thread.sleep(1_000);
        }
        assertEquals(1, notices(a.getId()), "브로커가 돌아온 뒤 취소 알림");
    }
}
