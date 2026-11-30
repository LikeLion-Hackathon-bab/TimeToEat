package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.application.service.MatchingPostService;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.event.AfterCommitPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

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
    @Autowired(required = false) private AfterCommitPublisher publisher;

    /**
     * 시험마다 시작 전에 커밋 뒤 발행 스레드를 비운다.
     * 앞 시험이 맡긴 발행이 늦게 돌면 하위 시험이 RabbitTemplate 대역을 설정하는 도중에 그 대역을 불러
     * UnfinishedStubbingException 이 났다. 또 앞 시험이 브로커 멈춤을 흉내 내면 발행기가 실패 시각을 기억해
     * 그 뒤 잠시 바로 보내기를 건너뛰는데, 시험에서는 다시 보내기가 꺼져 있어 이벤트가 끝내 안 나갔다(#443).
     * 상위 클래스의 @BeforeEach 는 하위 클래스의 @BeforeEach 보다 먼저 돈다.
     */
    @BeforeEach
    void quiesceEventPublisher() throws Exception {
        if (publisher == null) return;
        Object target = AopTestUtils.getUltimateTargetObject(publisher);
        var executor = (ExecutorService) ReflectionTestUtils.getField(target, "executor");
        // 발행 스레드는 하나뿐이라, 빈 작업이 끝나면 그 앞에 쌓인 발행도 다 끝난 것이다
        if (executor != null && !executor.isShutdown()) executor.submit(() -> { }).get(30, TimeUnit.SECONDS);
        ReflectionTestUtils.setField(target, "lastFailureAtMs", 0L);
    }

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
}
