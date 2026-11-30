package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.event.InvitationRejectedEvent;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.event.AfterCommitPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.AbstractJavaTypeMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static com.example.timetoeat.global.config.RabbitMqConfig.DOMAIN_EVENTS_EXCHANGE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * #402: outbox 다시 보내기가 첫 실패에서 멈춰, 계속 실패하는 행 하나가 뒤의 모든 이벤트를 막았다.
 * 그 행만의 실패면 건너뛰고 다음 행을 보낸다. 브로커 연결 실패면 지금처럼 멈추고 다음 차례에 다시 한다.
 * 실패 행은 RabbitTemplate 스파이가 특정 routing key 에만 예외를 던져 만든다(나머지는 실제 브로커로 간다).
 */
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "app.event-outbox.relay-enabled=true",
        "app.event-outbox.relay-delay-ms=600000" // 자동으로 돌지 않게 하고 relay() 를 직접 부른다
})
class OutboxPoisonRowIT extends QaIntegrationSupport {
    private static final String POISON = "invitation.event.qa-poison";
    private static final String DOWN = "invitation.event.qa-down";
    // 묶인 큐가 없는 키. invitation.event.* 로 보내면 notification-queue 에 들어가, 캐시된 다른 시험 컨텍스트의
    // 소비자가 먼저 가져가거나(이 시험은 못 받음) 그 컨텍스트 DB 에 엉뚱한 알림을 만든다. 보낸 것은 spy 로 확인한다.
    private static final String OK = "qa.outbox.ok";

    @Autowired AfterCommitPublisher publisher;
    @MockitoSpyBean RabbitTemplate rabbit;

    @BeforeEach
    void clean() {
        jdbc.update("delete from domain_event_outbox");
        clearInvocations(rabbit);
        doThrow(new AmqpException("qa: 이 메시지만 실패")).when(rabbit).send(eq(DOMAIN_EVENTS_EXCHANGE), eq(POISON), any(Message.class));
        doThrow(new AmqpConnectException(new ConnectException("qa: broker down")))
                .when(rabbit).send(eq(DOMAIN_EVENTS_EXCHANGE), eq(DOWN), any(Message.class));
    }

    private long row(String routingKey, long invitationId, int attempts) {
        Message m = rabbit.getMessageConverter().toMessage(new InvitationRejectedEvent(new Invitation(new InvitationId(invitationId),
                new MemberId(1L), new MemberId(2L), "점심", InvitationStatus.REJECTED, LocalDateTime.now())), new MessageProperties());
        jdbc.update("insert into domain_event_outbox (routing_key, type_id, payload, attempts, created_at) values (?, ?, ?, ?, ?)",
                routingKey, m.getMessageProperties().getHeaders().get(AbstractJavaTypeMapper.DEFAULT_CLASSID_FIELD_NAME),
                new String(m.getBody(), StandardCharsets.UTF_8), attempts, LocalDateTime.now());
        return jdbc.queryForObject("select max(id) from domain_event_outbox", Long.class);
    }

    private int rows(String routingKey) {
        return jdbc.queryForObject("select count(*) from domain_event_outbox where routing_key=?", Integer.class, routingKey);
    }

    private int attempts(long id) {
        return jdbc.queryForObject("select attempts from domain_event_outbox where id=?", Integer.class, id);
    }

    /** 브로커에 실제로 보낸(send 를 부른) OK 메시지의 초대 id. */
    private Set<Long> sent() {
        var captor = ArgumentCaptor.forClass(Message.class);
        verify(rabbit, atLeast(0)).send(eq(DOMAIN_EVENTS_EXCHANGE), eq(OK), captor.capture());
        Set<Long> ids = new HashSet<>();
        for (Message m : captor.getAllValues()) {
            ids.add(((InvitationRejectedEvent) rabbit.getMessageConverter().fromMessage(m)).invitation().invitationId().id());
        }
        return ids;
    }

    private static void until(BooleanSupplier ok, long ms) throws InterruptedException {
        long deadline = System.currentTimeMillis() + ms;
        while (!ok.getAsBoolean() && System.currentTimeMillis() < deadline) Thread.sleep(100);
    }

    @Test
    void failingRowIsSkippedAndLaterRowsAreSent() throws Exception {
        long poison = row(POISON, 80L, 0);
        row(OK, 81L, 0);
        row(OK, 82L, 0);

        publisher.relay();
        until(() -> rows(OK) == 0, 10_000);

        assertEquals(0, rows(OK), "실패하는 앞 행 때문에 뒤 행이 막혔다");
        assertEquals(Set.of(81L, 82L), sent());
        assertEquals(1, attempts(poison), "실패한 행은 남고 시도 수가 늘어야 한다");
    }

    @Test
    void moreFailingRowsThanOneBatchDoNotHideLaterRows() throws Exception {
        var poison = new ArrayList<Long>();
        for (int i = 0; i < 101; i++) poison.add(row(POISON, 1000L + i, 0));
        row(OK, 90L, 0);

        publisher.relay();
        until(() -> rows(OK) == 0, 20_000);

        assertEquals(0, rows(OK), "한 번에 읽는 100행이 모두 실패 행이면 뒤 행을 영영 못 보냈다");
        assertEquals(Set.of(90L), sent());
        until(() -> attempts(poison.get(100)) == 1, 5_000);
        for (long id : poison) assertEquals(1, attempts(id), "행마다 한 번만 시도해야 한다(같은 묶음을 되풀이하지 않음) #" + id);
    }

    @Test
    void rowFailingManyTimesIsLoggedAsError(CapturedOutput out) throws Exception {
        long poison = row(POISON, 83L, 9);

        publisher.relay();
        until(() -> attempts(poison) == 10, 10_000);
        Thread.sleep(300);

        assertEquals(10, attempts(poison));
        assertTrue(out.getAll().lines().anyMatch(l -> l.contains("ERROR") && l.contains("#" + poison)),
                "10번 넘게 실패한 행은 ERROR 로 알려야 한다");
        assertEquals(1, rows(POISON), "실패한 행은 지우지 않고 계속 다시 시도한다");
    }

    @Test
    void brokerConnectionFailureStopsTheDrain() throws Exception {
        long down = row(DOWN, 84L, 0);
        long ok = row(OK, 85L, 0);

        publisher.relay();
        until(() -> attempts(down) == 1, 10_000);
        Thread.sleep(1_000);

        assertEquals(1, attempts(down));
        assertEquals(0, attempts(ok), "브로커 연결이 안 되면 뒤 행은 이번 차례에 시도하지 않는다");
        assertEquals(1, rows(OK));
    }
}
