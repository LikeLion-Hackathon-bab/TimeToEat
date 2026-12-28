package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.application.service.MatchingPostService;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.global.auth.model.Role;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
// MockMvc 를 쓰는 시험과 안 쓰는 시험이 같은 컨텍스트를 나눠 쓰게 여기서 켠다. 하위 클래스마다 붙였다 말았다 하면
// 설정이 달라 컨텍스트(스키마 생성 포함)를 하나 더 띄운다. 하위 클래스에 같은 애너테이션이 있어도 결과는 같다
@AutoConfigureMockMvc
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
        // 추천 보상 주기 점검도 끈다. 시험은 ReferralRewardSweeper.sweep() 을 직접 부른다
        "app.referral.sweep-enabled=false",
        // 사용 코드 만료 정리도 끈다. 시험은 CouponCodeExpirer.expire() 를 직접 부른다
        "app.coupon.expire-enabled=false",
        // 사장님 등록증 사진 정리도 끈다. 시험은 OwnerDocumentSweeper.purge() 를 직접 부른다
        "app.owner.document-sweep-enabled=false",
        // 90일 추천 기록 정리가 다른 시험의 행을 지우지 않게 끈다. 시험은 purgeExpired()를 직접 부른다
        "recommendation.history.cleanup.enabled=false",
        // 약속 전 알림·오래된 알림 정리도 끈다. 다른 시험의 알림을 몰래 만들거나 지우지 않게(#627)
        "notification.reminder.scheduler.enabled=false",
        "notification.retention.enabled=false",
        // dead-letter 큐 길이 주기 확인도 끈다. 다른 시험이 남긴 메시지로 경고 로그가 쌓이지 않게. 시험은 check() 를 직접 부른다
        "app.dead-letter.watch-enabled=false",
        "logging.level.org.hibernate.SQL=warn",
        // Socket 결과 저장 키. 셸 환경값이 없거나 달라도 시험이 같은 키를 쓰게 고정한다
        "ROOM_RESULT_KEY=" + QaIntegrationSupport.ROOM_KEY
})
public abstract class QaIntegrationSupport {
    /**
     * 회원별 쓰기 횟수 제한(ActionLimiter)은 시험에서도 켠 채로 둔다(정상 흐름이 한도에 걸리지 않는지 같이 본다).
     * 컨텍스트마다 표를 새로 만들어 회원 id 가 1부터 다시 시작하므로, Redis 키 앞부분을 컨텍스트마다 다르게 한다.
     * 그러지 않으면 앞 실행의 "회원 1" 칸을 이어서 세어 엉뚱한 429 가 난다.
     */
    @org.springframework.test.context.DynamicPropertySource
    static void actionLimitKeys(org.springframework.test.context.DynamicPropertyRegistry registry) {
        String prefix = "rl:qa:" + UUID.randomUUID() + ":";
        registry.add("app.action-limit.key-prefix", () -> prefix);
    }

    /** 시험용 X-Room-Key. 운영 값이 아니다. */
    protected static final String ROOM_KEY = "qa-room-key";
    @Autowired protected MemberJpaRepository members;
    @Autowired protected PostRepository posts;
    @Autowired protected JdbcTemplate jdbc;
    @MockitoBean protected MatchingPostService socket;

    /** 글을 식사로 확인된 글로 만든다(사진에서 음식을 찾았거나 메뉴를 고른 것처럼 글쓴이 식사 기록을 넣는다). 챌린지·추천 보상은 이런 글만 센다. */
    protected void mealLogged(long articleId, long memberId) {
        jdbc.update("insert into meal_log (article_id, member_id, code, label, confidence, ts_utc, created_at, updated_at) "
                + "values (?, ?, '01014004', '김치찌개', 1.0, now(), now(), now())", articleId, memberId);
    }

    /** 약관(필수·선택 모두)에 지금 버전으로 동의한 회원. 가입 저장·알레르기 저장이 동의를 확인하므로 기본은 동의한 회원이다. */
    protected MemberEntity member(String name) {
        MemberEntity m = memberWithoutAgreements(name);
        for (TermsType t : TermsType.values()) {
            if (!t.isConsent()) continue;
            jdbc.update("insert into member_agreement (member_id, terms_type, terms_version, agreed, created_at) "
                    + "values (?, ?, ?, ?, ?)", m.getId(), t.name(), t.getVersion(), true, LocalDateTime.now());
        }
        return m;
    }

    /** 가입 저장(온보딩)을 마친 회원으로 만든다. 가입 저장이 남기는 취향 프로필 행을 넣는다. 검색·추천은 이런 회원만 보여 준다(#500). */
    protected MemberEntity onboarded(MemberEntity m) {
        jdbc.update("insert into member_preference_profile (member_id, revision, created_at, updated_at) values (?, 0, now(), now())",
                m.getId());
        return m;
    }

    /** 약관 동의 기록이 하나도 없는 회원(가입 직후, 또는 약관 기능 전에 가입한 회원) */
    protected MemberEntity memberWithoutAgreements(String name) {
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
