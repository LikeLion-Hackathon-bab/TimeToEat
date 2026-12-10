package com.example.timetoeat.qa.concurrency;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 실제 MySQL·Redis 에서 같은 자원에 100개 요청을 동시에 보낸다(HTTP 처리기·오류 처리까지 포함).
 * 정원 초과 0, 중복 0, 500 0 을 확인한다.
 */
@AutoConfigureMockMvc
class HundredConcurrentRequestsIT extends QaIntegrationSupport {
    static final int N = 100;
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** 요청 N개를 한 번에 출발시키고 상태 코드별 개수를 돌려준다. */
    private Map<Integer, Integer> together(IntFunction<RequestBuilder> req) throws Exception {
        var pool = Executors.newFixedThreadPool(N);
        var gate = new CountDownLatch(1);
        var futures = new ArrayList<Future<Integer>>();
        for (int i = 0; i < N; i++) {
            int k = i;
            futures.add(pool.submit(() -> { gate.await(); return mvc.perform(req.apply(k)).andReturn().getResponse().getStatus(); }));
        }
        gate.countDown();
        var out = new TreeMap<Integer, Integer>();
        for (var f : futures) out.merge(f.get(60, TimeUnit.SECONDS), 1, Integer::sum);
        pool.shutdown();
        return out;
    }

    private List<MemberEntity> people(String prefix) {
        var list = new ArrayList<MemberEntity>();
        for (int i = 0; i < N; i++) list.add(member(prefix + i));
        return list;
    }

    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }

    @Test
    void hundredApplicantsForTenSeats() throws Exception {
        var owner = member("모집자");
        var p = openPost(owner, 10);
        var ps = people("신청");
        var r = together(i -> post("/api/v1/participate/" + p.getId()).with(as(ps.get(i).getId())));
        assertEquals(Map.of(200, 10, 409, 90), r, "자리 10개에 10명만 성공");
        assertEquals(10, participationRows(p.getId()));
        assertEquals("CLOSED", jdbc.queryForObject("select status from post where id=?", String.class, p.getId()));
    }

    @Test
    void samePersonHundredTimesIsStoredOnce() throws Exception {
        var owner = member("모집자");
        var p = openPost(owner, 5);
        var me = member("연타");
        var r = together(i -> post("/api/v1/participate/" + p.getId()).with(as(me.getId())));
        assertEquals(Map.of(200, 1, 409, N - 1), r);
        assertEquals(1, participationRows(p.getId()));
    }

    @Test
    void acceptAndRejectRaceResolvesOnce() throws Exception {
        var inviter = member("초대자");
        var invitee = member("받는사람");
        befriend(inviter, invitee);
        jdbc.update("insert into invitation(inviter_id,invitee_id,status,message,created_at) values (?,?,?,?,?)",
                inviter.getId(), invitee.getId(), "PENDING", "밥", Timestamp.valueOf(LocalDateTime.now()));
        long inv = jdbc.queryForObject("select max(id) from invitation", Long.class);
        var r = together(i -> post("/api/v1/invitations/" + inv + (i % 2 == 0 ? "/accept" : "/reject")).with(as(invitee.getId())));
        assertEquals(1, r.getOrDefault(200, 0), "수락·거절 100번 중 한 번만 처리: " + r);
        assertEquals(N - 1, r.getOrDefault(409, 0), r.toString());
        assertEquals(1, count("select count(*) from invitation where id=? and status in ('APPROVED','REJECTED')", inv));
    }

    /** 예전 본인 사용 API 는 닫혀 있다(SA-5). 100번 불러도 모두 410 이고 쿠폰은 그대로 미사용이다.
     *  조건부 UPDATE 로 한 번만 사용되는지는 CouponPersistenceIT 가 서비스로 본다. */
    @Test
    void legacyCouponUseIsClosed() throws Exception {
        var me = member("쿠폰");
        jdbc.update("insert into member_coupon(member_id,type,shop_name,title,condition_text,expires_at,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                me.getId(), "DISCOUNT", "가게", "천원", "만원 이상", LocalDate.now().plusDays(7), Timestamp.valueOf(LocalDateTime.now()), Timestamp.valueOf(LocalDateTime.now()));
        long c = jdbc.queryForObject("select max(id) from member_coupon", Long.class);
        var r = together(i -> post("/api/v1/coupons/" + c + "/use").with(as(me.getId())));
        assertEquals(Map.of(410, N), r);
        assertEquals(0, count("select count(*) from member_coupon where id=? and used_at is not null", c));
    }

    @Test
    void oneReferralCodeRedeemedByOnePerson() throws Exception {
        var inviter = member("추천인");
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        jdbc.update("insert into referral_code(inviter_id,code,expires_at,created_at,updated_at) values (?,?,?,?,?)",
                inviter.getId(), code, Timestamp.valueOf(LocalDateTime.now().plusDays(7)), Timestamp.valueOf(LocalDateTime.now()), Timestamp.valueOf(LocalDateTime.now()));
        var ps = people("수령");
        var r = together(i -> post("/api/v1/referrals/redeem").param("code", code).with(as(ps.get(i).getId())));
        assertEquals(1, r.getOrDefault(204, 0), r.toString());
        assertEquals(0, r.getOrDefault(500, 0), r.toString());
        assertEquals(1, count("select count(*) from referral_code where code=? and used_by_id is not null", code));
    }

    @Test
    void weeklyRewardClaimedOnce() throws Exception {
        var me = member("챌린지");
        for (int d = 0; d < 7; d++) {
            Timestamp at = Timestamp.valueOf(LocalDateTime.now().minusDays(d));
            jdbc.update("insert into article(author_id,image_url,meal_date,meal_time,like_count,comment_count,created_at,updated_at,version) values (?,?,?,?,0,0,?,?,0)",
                    me.getId(), "https://cdn.example.invalid/" + UUID.randomUUID() + ".png", LocalDate.now().minusDays(d), "12:00:00", at, at);
            mealLogged(jdbc.queryForObject("select max(id) from article where author_id=?", Long.class, me.getId()), me.getId());
        }
        var r = together(i -> post("/api/v1/challenges/me/reward").param("type", "WEEK").with(as(me.getId())));
        assertEquals(Map.of(204, 1, 409, N - 1), r);
        assertEquals(1, count("select count(*) from challenge_reward_history where member_id=?", me.getId()));
        assertEquals(1, count("select count(*) from member_coupon where member_id=?", me.getId()));
    }

    @Test
    void hundredFriendsLikeOneArticle() throws Exception {
        var author = member("글쓴이");
        var ps = people("좋아요");
        for (var p : ps) befriend(author, p);
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        jdbc.update("insert into article(author_id,image_url,meal_date,meal_time,like_count,comment_count,created_at,updated_at,version) values (?,?,?,?,0,0,?,?,0)",
                author.getId(), "https://cdn.example.invalid/" + UUID.randomUUID() + ".png", LocalDate.now(), "12:00:00", now, now);
        long a = jdbc.queryForObject("select max(id) from article", Long.class);
        var r = together(i -> put("/api/v1/articles/" + a + "/like").with(as(ps.get(i).getId())));
        assertEquals(Map.of(200, N), r);
        assertEquals(N, count("select count(*) from article_like where article_id=?", a));
        assertEquals(N, count("select like_count from article where id=?", a));
        // 같은 사람이 100번 눌러도 1개
        var me = ps.get(0);
        jdbc.update("delete from article_like where article_id=? and member_id=?", a, me.getId());
        jdbc.update("update article set like_count=like_count-1 where id=?", a);
        var again = together(i -> put("/api/v1/articles/" + a + "/like").with(as(me.getId())));
        assertEquals(0, again.getOrDefault(500, 0), again.toString());
        assertEquals(N, count("select like_count from article where id=?", a));
    }
}
