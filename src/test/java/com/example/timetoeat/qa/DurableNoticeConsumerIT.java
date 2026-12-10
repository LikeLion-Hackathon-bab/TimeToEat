package com.example.timetoeat.qa;

import com.example.timetoeat.domain.notification.event.NotificationEvents.AnnouncementCanceled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.DurableNotice;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingCancelled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed;
import com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.config.RabbitDeadLetterConfig;
import com.example.timetoeat.global.config.RabbitMqConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 약속 확정·취소, 공고 취소 알림 사건(#564)이 notification-queue 로 와도 알림이 만들어지는지.
 * 같은 메시지가 두 번 와도(재전달·outbox 다시 보내기) 받는 사람마다 1건이고, dead-letter 로 가지 않는다.
 */
@DirtiesContext
@TestPropertySource(properties = {
        // 소비자는 남은 메시지를 지운 뒤 purge() 에서 켠다. 뜰 때 켜면 앞 시험의 메시지를 먼저 받는다(#677)
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "notification.reminder.scheduler.enabled=false"
})
class DurableNoticeConsumerIT extends QaIntegrationSupport {
    @Autowired RabbitTemplate rabbit;
    @Autowired AmqpAdmin admin;
    @Autowired RabbitListenerEndpointRegistry listeners;
    @Autowired ParticipationRepository participations;

    @BeforeEach
    void purge() {
        listeners.stop();
        admin.purgeQueue("notification-queue", false);
        admin.purgeQueue(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE, false);
        // auto-startup=false 라 registry.start() 는 stop() 뒤에 소비자를 켜지 않는다. 하나씩 켠다
        listeners.getListenerContainers().forEach(c -> c.start());
    }

    private void sendTwice(DurableNotice event) {
        for (int i = 0; i < 2; i++) rabbit.convertAndSend(RabbitMqConfig.DOMAIN_EVENTS_EXCHANGE, event.getRoutingKey(), event);
    }

    private int count(long receiver, String type) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, receiver, type);
    }

    private void await(long receiver, String type) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (count(receiver, type) == 0 && System.currentTimeMillis() < deadline) Thread.sleep(100);
    }

    private int deadLetters() {
        Properties p = admin.getQueueProperties(RabbitDeadLetterConfig.DEAD_LETTER_QUEUE);
        return p == null ? 0 : ((Number) p.get(RabbitAdmin.QUEUE_MESSAGE_COUNT)).intValue();
    }

    @Test
    void confirmedAndCancelledNoticesFromTheQueueReachEveryoneOnce() throws Exception {
        var owner = member("모집자"); var a = member("가람"); var b = member("나래");
        var at = LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusDays(1).withSecond(0).withNano(0);
        var p = savePost(owner, 2, Status.CLOSED, at.minusDays(1), at);
        participations.save(new ParticipationEntity(p, a));
        participations.save(new ParticipationEntity(p, b));
        jdbc.update("insert into confirmed_meeting(post_id, restaurant) values (?, '국밥집')", p.getId());

        sendTwice(new MeetingConfirmed(RoomKind.ANNOUNCEMENT, p.getId()));
        for (var who : List.of(owner, a, b)) await(who.getId(), "MEETING_CONFIRMED");

        jdbc.update("update confirmed_meeting set status='CANCELLED' where post_id=?", p.getId());
        sendTwice(new MeetingCancelled(RoomKind.ANNOUNCEMENT, p.getId(), owner.getId(), false,
                List.of(owner.getId(), a.getId(), b.getId()), "비가 와요"));
        for (var who : List.of(a, b)) await(who.getId(), "MEETING_CANCELLED");
        Thread.sleep(1_000); // 두 번째 메시지까지 처리될 시간

        for (var who : List.of(owner, a, b)) assertEquals(1, count(who.getId(), "MEETING_CONFIRMED"), "확정 알림은 사람마다 1건");
        for (var who : List.of(a, b)) assertEquals(1, count(who.getId(), "MEETING_CANCELLED"), "취소 알림은 사람마다 1건");
        assertEquals(0, count(owner.getId(), "MEETING_CANCELLED"), "취소한 사람에게는 가지 않는다");
        assertEquals(owner.getUsername() + "님이 " + at.format(java.time.format.DateTimeFormatter.ofPattern("M월 d일 HH:mm"))
                        + " 국밥집 밥약을 취소했어요. 이유: 비가 와요",
                jdbc.queryForObject("select body from notification where receiver_id=? and type='MEETING_CANCELLED'", String.class, a.getId()));
        assertEquals(0, deadLetters());
    }

    @Test
    void announcementCanceledNoticeFromTheQueueReachesParticipantsOnce() throws Exception {
        var owner = member("모집자"); var a = member("가람");
        var p = openPost(owner, 3);
        sendTwice(new AnnouncementCanceled(p.getId(), owner.getId(), List.of(a.getId()), "강남역"));
        await(a.getId(), "ANNOUNCEMENT_CANCELED");
        Thread.sleep(1_000);
        assertEquals(1, count(a.getId(), "ANNOUNCEMENT_CANCELED"));
        assertEquals(0, count(owner.getId(), "ANNOUNCEMENT_CANCELED"));
        assertEquals(owner.getUsername() + "님이 강남역 공고를 취소했어요.",
                jdbc.queryForObject("select body from notification where receiver_id=? and type='ANNOUNCEMENT_CANCELED'", String.class, a.getId()));
        assertEquals(0, deadLetters());
    }
}
