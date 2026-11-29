package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.application.service.MatchingPostService;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.model.Role;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 실제 MySQL·Redis·RabbitMQ 컨테이너에 붙는 통합 테스트 공통 설정.
 * QA_IT=1 과 DB_URL 등 환경변수가 있을 때만 실행된다(CI의 `build -x test`와 무관).
 * Socket 서버 호출(MatchingPostService)은 시험 대역으로 바꾼다.
 */
@SpringBootTest
@QaIT // @Inherited: 하위 *IT 에도 적용(직접 쓴 @EnabledIfEnvironmentVariable 은 상속되지 않았다)
@TestPropertySource(properties = {
        "spring.jpa.hibernate.ddl-auto=create",
        "spring.jpa.show-sql=false",
        // 컨텍스트 캐시 때문에 여러 컨텍스트가 같은 큐를 나눠 소비하지 않도록 기본은 리스너를 끈다
        "spring.rabbitmq.listener.simple.auto-startup=false",
        // 만료 스케줄러가 다른 시험의 공고를 몰래 마감하지 않게 끈다. 시험은 PostExpirySweeper.sweep()을 직접 부른다
        "post.expiry.scheduler.enabled=false",
        "invitation.expiry.scheduler.enabled=false",
        // 다른 시험이 남긴 outbox 행을 몰래 다시 보내지 않게 끈다. BrokerRestartNotificationIT 만 켠다
        "app.event-outbox.relay-enabled=false",
        // 90일 추천 기록 정리가 다른 시험의 행을 지우지 않게 끈다. 시험은 purgeExpired()를 직접 부른다
        "recommendation.history.cleanup.enabled=false",
        "logging.level.org.hibernate.SQL=warn",
        // 캐시된 컨텍스트마다 연결 10개를 쥐고 있으면 MySQL 기본 상한(151)을 넘어 뒤 시험이 연결을 못 얻는다.
        // 쉬는 컨텍스트는 10초 뒤 1개만 남긴다. 한 시험 안에서는 필요한 만큼(최대 10) 다시 늘어난다.
        "spring.datasource.hikari.minimum-idle=1",
        "spring.datasource.hikari.idle-timeout=10000",
        // Socket 결과 저장 키. 셸 환경값이 없거나 달라도 시험이 같은 키를 쓰게 고정한다
        "ROOM_RESULT_KEY=" + QaIntegrationSupport.ROOM_KEY
})
public abstract class QaIntegrationSupport {
    /** 시험용 X-Room-Key. 운영 값이 아니다. */
    protected static final String ROOM_KEY = "qa-room-key";
    @Autowired protected MemberJpaRepository members;
    @Autowired protected PostRepository posts;
    @Autowired protected JdbcTemplate jdbc;
    @MockitoBean protected MatchingPostService socket;

    protected MemberEntity member(String name) {
        return members.save(MemberEntity.builder()
                .username(name)
                .email(name + "-" + UUID.randomUUID() + "@qa.test")
                .role(Role.ROLE_MEMBER)
                .build());
    }

    protected PostEntity savePost(MemberEntity owner, int target, Status status, LocalDateTime expiredAt, LocalDateTime meetingAt) {
        return posts.save(new PostEntity(null, target, status, LocalDateTime.now(), meetingAt, expiredAt,
                "강남역", "점심 같이", null, owner));
    }

    protected PostEntity openPost(MemberEntity owner, int target) {
        return savePost(owner, target, Status.OPEN, LocalDateTime.now().plusHours(2), LocalDateTime.now().plusDays(1));
    }

    /** 친구 맺기: a의 추천 코드를 b가 수령한 행(FriendDirectory의 친구 출처). 초대·태그는 친구에게만 된다. */
    protected void befriend(MemberEntity a, MemberEntity b) {
        jdbc.update("insert into referral_code (inviter_id, code, expires_at, used_by_id, used_at, created_at, updated_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?)",
                a.getId(), UUID.randomUUID().toString().replace("-", "").substring(0, 16),
                LocalDateTime.now().plusDays(7), b.getId(), LocalDateTime.now(), LocalDateTime.now(), LocalDateTime.now());
    }

    protected int participationRows(long postId) {
        return jdbc.queryForObject("select count(*) from participation where post_id=?", Integer.class, postId);
    }

    @Autowired private org.redisson.api.RedissonClient redisson;

    /**
     * 지운 알림 표시(DeletedNotificationKeys, Redis)를 시험마다 비운다. 시험 컨텍스트마다 표를 새로 만들어 id 가 1부터
     * 다시 쓰이므로, 앞 시험에서 지운 알림의 dedup_key 가 뒤 시험의 새 알림을 막을 수 있다.
     */
    @org.junit.jupiter.api.BeforeEach
    void clearDeletedNotificationMarks() {
        redisson.getKeys().deleteByPattern("notification:deleted:*");
    }
}
