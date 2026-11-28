package com.example.timetoeat.global.event;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 아직 브로커가 받았다고 확인하지 않은 도메인 이벤트(db/domain_event_outbox.sql).
 * 이벤트를 만든 트랜잭션과 같이 저장되고, 브로커가 받으면 지운다. 남은 행은 AfterCommitPublisher 가 다시 보낸다.
 * payload 는 RabbitTemplate 메시지 변환기가 만든 JSON 그대로이고, typeId 는 그 메시지의 __TypeId__ 헤더다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "domain_event_outbox")
public class DomainEventOutbox {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "routing_key", nullable = false, length = 100)
    private String routingKey;

    @Column(name = "type_id", nullable = false, length = 100)
    private String typeId;

    @Column(name = "payload", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String payload;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    DomainEventOutbox(String routingKey, String typeId, String payload, LocalDateTime createdAt) {
        this.routingKey = routingKey;
        this.typeId = typeId;
        this.payload = payload;
        this.createdAt = createdAt;
    }
}
