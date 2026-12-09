package com.example.timetoeat.domain.notification.event;

import com.example.timetoeat.domain.notification.event.NotificationEvents.AnnouncementCanceled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.DurableNotice;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingCancelled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed;
import com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind;
import com.example.timetoeat.global.config.RabbitMqConfig;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.DefaultJacksonJavaTypeMapper;
import org.springframework.amqp.support.converter.MessageConverter;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 꼭 가야 하는 알림 사건의 메시지 형식(#564). outbox 행에 저장된 뒤 다른 버전의 서버가 읽을 수 있어
 * 형식 이름(__TypeId__)과 필드 이름이 바뀌면 안 된다.
 */
class DurableNoticeMessageTest {
    private final MessageConverter converter = new RabbitMqConfig().messageConverter(JsonMapper.builder().build());

    private static Stream<DurableNotice> samples() {
        return Stream.of(
                new MeetingConfirmed(RoomKind.INVITATION_GROUP, 3L),
                new MeetingCancelled(RoomKind.ANNOUNCEMENT, 9L, 1L, false, List.of(1L, 2L, 3L), "비가 와요"),
                new MeetingCancelled(RoomKind.INVITATION, 5L, 2L, true, List.of(1L)),
                new AnnouncementCanceled(9L, 1L, List.of(2L, 3L), "강남역"));
    }

    @Test
    void eachNoticeSurvivesTheRoundTripWithItsTypeName() {
        samples().forEach(event -> {
            Message m = converter.toMessage(event, new MessageProperties());
            String typeId = (String) m.getMessageProperties().getHeaders().get(DefaultJacksonJavaTypeMapper.DEFAULT_CLASSID_FIELD_NAME);
            assertEquals(event.getRoutingKey(), DurableNotice.ROUTING_PREFIX + typeId, "형식 이름과 라우팅 키가 어긋났다");
            assertFalse(new String(m.getBody(), StandardCharsets.UTF_8).contains("routingKey"), "라우팅 키는 본문에 넣지 않는다");
            assertEquals(event, converter.fromMessage(m));
        });
    }

    @Test
    void frozenPayloadsStillParse() {
        // 이미 outbox 나 큐에 들어간 메시지 모양. 필드를 지우거나 이름을 바꾸면 이 시험이 깨진다
        assertEquals(new MeetingCancelled(RoomKind.ANNOUNCEMENT, 9L, 1L, false, List.of(1L, 2L), "비가 와요"),
                read("meeting-cancelled", "{\"kind\":\"ANNOUNCEMENT\",\"roomId\":9,\"cancelledBy\":1,\"tooFewMembers\":false,"
                        + "\"receivers\":[1,2],\"note\":\"비가 와요\"}"));
        assertEquals(new MeetingConfirmed(RoomKind.INVITATION, 5L),
                read("meeting-confirmed", "{\"kind\":\"INVITATION\",\"roomId\":5}"));
        assertEquals(new AnnouncementCanceled(9L, 1L, List.of(2L), null),
                read("announcement-canceled", "{\"postId\":9,\"ownerId\":1,\"participants\":[2],\"location\":null}"));
    }

    @Test
    void routingKeysAreDistinctAndUnderTheNoticePrefix() {
        var keys = samples().map(DurableNotice::getRoutingKey).distinct().toList();
        assertEquals(List.of("notice.event.meeting-confirmed", "notice.event.meeting-cancelled", "notice.event.announcement-canceled"), keys);
    }

    private Object read(String typeId, String json) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setHeader(DefaultJacksonJavaTypeMapper.DEFAULT_CLASSID_FIELD_NAME, typeId);
        return converter.fromMessage(new Message(json.getBytes(StandardCharsets.UTF_8), props));
    }
}
