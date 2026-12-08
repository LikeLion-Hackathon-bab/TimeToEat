package com.example.timetoeat.global.config;

import com.example.timetoeat.domain.invitation.domain.event.InvitationAcceptedEvent;
import com.example.timetoeat.domain.invitation.domain.event.InvitationRejectedEvent;
import com.example.timetoeat.domain.invitation.domain.event.InvitationSentEvent;
import com.example.timetoeat.domain.notification.event.NotificationEvents.AnnouncementCanceled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.DurableNotice;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingCancelled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed;
import com.example.timetoeat.domain.post.domain.event.PostClosedEvent;
import com.example.timetoeat.domain.post.domain.event.PostCompletedEvent;
import com.example.timetoeat.domain.post.domain.event.PostEvent;
import com.example.timetoeat.domain.post.domain.event.PostExpiredEvent;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.DefaultJacksonJavaTypeMapper;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

import java.util.HashMap;
import java.util.Map;

@Configuration
public class RabbitMqConfig {

    @Value("${spring.rabbitmq.host}")
    private String host;
    @Value("${spring.rabbitmq.port}")
    private int port;
    @Value("${spring.rabbitmq.username}")
    private String username;
    @Value("${spring.rabbitmq.password}")
    private String password;
    // R18-1: 기본값(amqp-client 60초·핸드셰이크 10초)이면 브로커가 사라졌을 때 발행 스레드가 오래 묶인다
    @Value("${app.rabbitmq.connection-timeout-ms:2000}")
    private int connectionTimeoutMs;
    @Value("${app.rabbitmq.handshake-timeout-ms:3000}")
    private int handshakeTimeoutMs;

    public static final String DOMAIN_EVENTS_EXCHANGE = "domain-events-exchange";
    private static final String NOTIFICATION_QUEUE = "notification-queue";
    private static final String MATCHING_QUEUE = "matching-queue";

    private static final String POST_EVENT_PATTERN = "post.event.#";
    private static final String INVITATION_EVENT_PATTERN = "invitation.event.#";
    private static final String INVITATION_ACCEPTED_KEY = "invitation.event.accepted";
    // 꼭 가야 하는 알림(약속 확정·취소, 공고 취소, #564). notification-queue 에만 묶는다
    private static final String NOTICE_EVENT_PATTERN = DurableNotice.ROUTING_PREFIX + "#";

    @Bean
    public TopicExchange domainEventsExchange() {
        return new TopicExchange(DOMAIN_EVENTS_EXCHANGE);
    }

    @Bean
    public Queue notificationQueue() {
        return new Queue(NOTIFICATION_QUEUE);
    }

    @Bean
    public Queue matchingQueue() {
        return new Queue(MATCHING_QUEUE);
    }

    @Bean
    public Binding notificationBindingForPosts(Queue notificationQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(notificationQueue).to(domainEventsExchange).with(POST_EVENT_PATTERN);
    }

    @Bean
    public Binding notificationBindingForInvitations(Queue notificationQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(notificationQueue).to(domainEventsExchange).with(INVITATION_EVENT_PATTERN);
    }

    @Bean
    public Binding notificationBindingForNotices(Queue notificationQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(notificationQueue).to(domainEventsExchange).with(NOTICE_EVENT_PATTERN);
    }

    @Bean
    public Binding matchingBindingForPosts(Queue matchingQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(matchingQueue).to(domainEventsExchange).with(POST_EVENT_PATTERN);
    }

    @Bean
    public Binding matchingBindingForInvitations(Queue matchingQueue, TopicExchange domainEventsExchange) {
        return BindingBuilder.bind(matchingQueue).to(domainEventsExchange).with(INVITATION_ACCEPTED_KEY);
    }

    @Bean
    public CachingConnectionFactory connectionFactory() {
        CachingConnectionFactory connectionFactory = new CachingConnectionFactory();
        connectionFactory.setHost(host);
        connectionFactory.setPort(port);
        connectionFactory.setUsername(username);
        connectionFactory.setPassword(password);
        connectionFactory.setConnectionTimeout(connectionTimeoutMs);
        connectionFactory.getRabbitConnectionFactory().setHandshakeTimeout(handshakeTimeoutMs);
        // 브로커가 메시지를 받았는지 확인한다(publisher confirm). AfterCommitPublisher 는 확인을 받은 뒤에만 저장한 이벤트를 지운다
        connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.SIMPLE);
        return connectionFactory;
    }

    @Bean
    public MessageConverter messageConverter(JsonMapper jsonMapper) {
        // Jackson 3 는 날짜·시간(java.time)을 기본으로 다룬다. 앱 공용 설정(JsonMapper)을 그대로 쓴다
        JacksonJsonMessageConverter converter = new JacksonJsonMessageConverter(jsonMapper);

        DefaultJacksonJavaTypeMapper typeMapper = new DefaultJacksonJavaTypeMapper();
        Map<String, Class<?>> idClassMapping = new HashMap<>();
        idClassMapping.put("post-closed", PostClosedEvent.class);
        idClassMapping.put("post-expired", PostExpiredEvent.class);
        idClassMapping.put("post-completed", PostCompletedEvent.class);
        idClassMapping.put("invitation-sent", InvitationSentEvent.class);
        idClassMapping.put("invitation-accepted", InvitationAcceptedEvent.class);
        idClassMapping.put("invitation-rejected", InvitationRejectedEvent.class);
        // 새 형식은 소비자가 먼저 알게 배포한 뒤에 발행한다. 옛 서버가 모르는 형식을 받으면 재시도 뒤 dead-letter 로 간다(#564)
        idClassMapping.put(MeetingConfirmed.TYPE_ID, MeetingConfirmed.class);
        idClassMapping.put(MeetingCancelled.TYPE_ID, MeetingCancelled.class);
        idClassMapping.put(AnnouncementCanceled.TYPE_ID, AnnouncementCanceled.class);
        typeMapper.setIdClassMapping(idClassMapping);
        converter.setJavaTypeMapper(typeMapper);

        return converter;
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter messageConverter) {
        // 재시도 템플릿은 두지 않는다: 발행 실패한 이벤트는 AfterCommitPublisher가 표에 남겨 두고 다시 보낸다
        RabbitTemplate rabbitTemplate = new RabbitTemplate(connectionFactory);
        rabbitTemplate.setMessageConverter(messageConverter);
        return rabbitTemplate;
    }
}
