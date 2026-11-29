package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.event.InvitationRejectedEvent;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.event.AfterCommitPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.AbstractJavaTypeMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * domain_event_outbox: 보내면 지우고, 남은 행(예: 보내기 전에 서버가 죽음)은 다시 보내기가 원래 형식 그대로 보낸다.
 * db/domain_event_outbox.sql 은 Hibernate 가 만든 표와 같아야 한다(운영은 ddl-auto=validate).
 */
@DirtiesContext
@TestPropertySource(properties = {
        "app.event-outbox.relay-enabled=true",
        "app.event-outbox.relay-delay-ms=600000" // 자동으로 돌지 않게 하고 relay() 를 직접 부른다
})
class EventOutboxIT extends QaIntegrationSupport {
    @Autowired AfterCommitPublisher publisher;
    @Autowired RabbitTemplate rabbit;
    @Autowired AmqpAdmin admin;
    @Autowired DataSource dataSource;

    @BeforeEach
    void clean() {
        jdbc.update("delete from domain_event_outbox");
        admin.purgeQueue("notification-queue", false);
    }

    private InvitationRejectedEvent event(long id) {
        return new InvitationRejectedEvent(new Invitation(new InvitationId(id), new MemberId(1L), new MemberId(2L),
                "점심", InvitationStatus.REJECTED, LocalDateTime.now()));
    }

    private int rows() {
        return jdbc.queryForObject("select count(*) from domain_event_outbox", Integer.class);
    }

    private Object receive() {
        Message m = rabbit.receive("notification-queue", 10_000);
        assertNotNull(m, "notification-queue 에 메시지가 없다");
        return rabbit.getMessageConverter().fromMessage(m);
    }

    @Test
    void sentEventIsConfirmedThenDeleted() throws Exception {
        publisher.publish(event(71L)); // 트랜잭션 밖: 바로 저장하고 보낸다
        long deadline = System.currentTimeMillis() + 10_000;
        while (rows() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals(0, rows(), "브로커가 받았는데 행이 남았다");
        var got = (InvitationRejectedEvent) receive();
        assertEquals(71L, got.invitation().invitationId().id());
    }

    @Test
    void leftoverRowIsRelayedWithSameTypeAndRemoved() throws Exception {
        // 커밋은 됐지만 보내기 전에 서버가 죽은 상황: 행만 있다
        Message m = rabbit.getMessageConverter().toMessage(event(72L), new MessageProperties());
        jdbc.update("insert into domain_event_outbox (routing_key, type_id, payload, attempts, created_at) values (?, ?, ?, 0, ?)",
                "invitation.event.rejected", m.getMessageProperties().getHeaders().get(AbstractJavaTypeMapper.DEFAULT_CLASSID_FIELD_NAME),
                new String(m.getBody(), StandardCharsets.UTF_8), LocalDateTime.now());

        publisher.relay();

        var got = (InvitationRejectedEvent) receive();
        assertEquals(72L, got.invitation().invitationId().id());
        long deadline = System.currentTimeMillis() + 5_000;
        while (rows() > 0 && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals(0, rows());
    }

    @Test
    void sqlFileMatchesHibernateTableAndIsRepeatable() {
        List<Map<String, Object>> hibernate = columns();
        jdbc.execute("drop table domain_event_outbox");
        var sql = new ResourceDatabasePopulator(new FileSystemResource("db/domain_event_outbox.sql"));
        sql.execute(dataSource);
        sql.execute(dataSource); // 두 번째는 아무 일도 없다
        assertEquals(hibernate, columns());
    }

    private List<Map<String, Object>> columns() {
        return jdbc.queryForList("select column_name, column_type, is_nullable, column_key, extra from information_schema.columns "
                + "where table_schema = database() and table_name = 'domain_event_outbox' order by column_name");
    }
}
