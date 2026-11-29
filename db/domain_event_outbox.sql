-- 브로커로 아직 못 보낸 도메인 이벤트(공고 마감·초대 이벤트). AfterCommitPublisher 가 쓴다.
-- 이벤트를 만든 트랜잭션과 같이 저장하고, 브로커가 받았다고 확인하면 지운다. 브로커가 멈춘 동안 쌓인 행은 다시 보낸다.
-- 평소에는 비어 있거나 몇 행뿐이다. 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 여러 번 실행해도 된다.
-- 형식은 Hibernate 6(MySQL 8)이 DomainEventOutbox 엔티티에서 만드는 DDL과 같다.
-- 되돌리기: 이전 버전 서버는 이 표를 쓰지 않으니 그대로 둬도 된다. 지우려면 DROP TABLE domain_event_outbox;
CREATE TABLE IF NOT EXISTS domain_event_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT,
    routing_key VARCHAR(100) NOT NULL,
    type_id VARCHAR(100) NOT NULL,
    payload MEDIUMTEXT NOT NULL,
    attempts INT NOT NULL,
    last_error VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id)
);
