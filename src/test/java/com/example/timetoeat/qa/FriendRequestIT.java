package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 회원 검색·친구 요청(#352). 명세 E2E-04 와 TC-D012·D013 의 서버 쪽.
 * 요청 → 수락하면 양쪽 친구 목록에 하나의 관계로 들어가고, 같은 두 사람 사이 대기 요청은 하나뿐이다.
 */
@AutoConfigureMockMvc
class FriendRequestIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired DataSource dataSource;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private ResultActions send(MemberEntity from, MemberEntity to) throws Exception {
        return mvc.perform(post("/api/v1/friends/requests").with(as(from.getId()))
                .contentType(MediaType.APPLICATION_JSON).content("{\"receiverId\":" + to.getId() + "}"));
    }

    private long sendOk(MemberEntity from, MemberEntity to) throws Exception {
        var res = send(from, to).andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(res.getResponse().getContentAsString(), "$.data.requestId")).longValue();
    }

    private ResultActions friendsOf(MemberEntity m) throws Exception {
        return mvc.perform(get("/api/v1/friends/me/meals").with(as(m.getId())));
    }

    private int pendingRows(MemberEntity a, MemberEntity b) {
        return jdbc.queryForObject("select count(*) from friend_request where status='PENDING' and "
                + "((requester_id=? and receiver_id=?) or (requester_id=? and receiver_id=?))", Integer.class,
                a.getId(), b.getId(), b.getId(), a.getId());
    }

    private int notifications(MemberEntity to, String type) {
        // 알림은 커밋 뒤 다른 스레드에서 만들어진다
        long until = System.currentTimeMillis() + 5000;
        int n = 0;
        while (System.currentTimeMillis() < until) {
            n = jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, to.getId(), type);
            if (n > 0) break;
            try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        return n;
    }

    /** 요청 수락으로 맺은 친구 행(추천 코드는 회원당 한 번이라 여러 쌍을 맺을 때 쓴다). */
    private void link(MemberEntity a, MemberEntity b) {
        jdbc.update("insert into friendship (member_low_id, member_high_id, created_at) values (?, ?, now())",
                Math.min(a.getId(), b.getId()), Math.max(a.getId(), b.getId()));
    }

    /** 이 시험의 회원은 가입을 마친 회원이다(검색·추천에 나오려면 필요, #500). */
    @Override
    protected MemberEntity member(String name) {
        return onboarded(super.member(name));
    }

    /** 카카오 로그인만 하고 약관·온보딩에서 나간 회원 */
    private MemberEntity signupUnfinished(String name) {
        return super.member(name);
    }

    private String uniq(String base) { return base + UUID.randomUUID().toString().substring(0, 6); }

    @Test
    void searchRequestAcceptMakesOneFriendshipBothWays() throws Exception {
        String name = uniq("최하늘");
        var a = member(uniq("김가람"));
        var c = member(name);

        // 1. 검색에 관계 NONE 으로 나온다
        mvc.perform(get("/api/v1/members/search").param("q", name).with(as(a.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].memberId").value(c.getId().intValue()))
                .andExpect(jsonPath("$.data[0].relation").value("NONE"));

        long id = sendOk(a, c);
        // 연속 클릭: 같은 요청을 돌려주고(200, created=false) 행은 하나
        send(a, c).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestId").value((int) id))
                .andExpect(jsonPath("$.data.created").value(false));
        assertEquals(1, pendingRows(a, c));

        // 발신 SENT / 수신 RECEIVED, 요청함·뱃지
        mvc.perform(get("/api/v1/friends/relation/" + c.getId()).with(as(a.getId())))
                .andExpect(jsonPath("$.data.relation").value("SENT")).andExpect(jsonPath("$.data.requestId").value((int) id));
        mvc.perform(get("/api/v1/members/search").param("q", name).with(as(a.getId())))
                .andExpect(jsonPath("$.data[0].relation").value("SENT"));
        mvc.perform(get("/api/v1/friends/relation/" + a.getId()).with(as(c.getId())))
                .andExpect(jsonPath("$.data.relation").value("RECEIVED"));
        mvc.perform(get("/api/v1/friends/requests").with(as(c.getId())))
                .andExpect(jsonPath("$.data[*].requestId", contains((int) id)))
                .andExpect(jsonPath("$.data[0].memberId").value(a.getId().intValue()));
        mvc.perform(get("/api/v1/friends/requests").param("box", "sent").with(as(a.getId())))
                .andExpect(jsonPath("$.data[*].memberId", contains(c.getId().intValue())));
        mvc.perform(get("/api/v1/friends/requests/count").with(as(c.getId())))
                .andExpect(jsonPath("$.data.received").value(1));
        assertEquals(1, notifications(c, "FRIEND_REQUEST_RECEIVED"));

        // 보낸 사람은 수락할 수 없다(내 요청함에 없는 요청 = 404)
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(a.getId()))).andExpect(status().isNotFound());

        // 2. 수락 → 양쪽 친구 목록, 다시 수락해도 같은 결과
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(c.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.relation").value("FRIEND"));
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(c.getId()))).andExpect(status().isOk());
        friendsOf(a).andExpect(jsonPath("$.data[*].memberId", hasItem(c.getId().intValue())));
        friendsOf(c).andExpect(jsonPath("$.data[*].memberId", hasItem(a.getId().intValue())));
        assertEquals(1, jdbc.queryForObject("select count(*) from friendship where member_low_id=? and member_high_id=?", Integer.class,
                Math.min(a.getId(), c.getId()), Math.max(a.getId(), c.getId())));
        assertEquals(0, pendingRows(a, c));
        assertEquals(1, notifications(a, "FRIEND_REQUEST_ACCEPTED"));

        // 친구에게 다시 요청하면 409, 늦게 온 거절·취소도 409
        send(a, c).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_ALREADY_FRIEND"));
        mvc.perform(post("/api/v1/friends/requests/" + id + "/decline").with(as(c.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_CLOSED"));
        mvc.perform(delete("/api/v1/friends/requests/" + id).with(as(a.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_CLOSED"));
    }

    @Test
    void unlinkThenRequestAgainRelinks_andOldRequestCannotRelink() throws Exception {
        var a = member(uniq("박도윤"));
        var c = member(uniq("윤서아"));
        befriend(a, c); // 추천 코드 친구
        mvc.perform(delete("/api/v1/friends/" + c.getId()).with(as(a.getId()))).andExpect(status().isNoContent());
        friendsOf(c).andExpect(jsonPath("$.data[*].memberId", not(hasItem(a.getId().intValue()))));

        // 끊긴 쪽(c)이 요청, 끊은 쪽(a)이 수락하면 다시 친구
        long id = sendOk(c, a);
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(a.getId()))).andExpect(status().isOk());
        friendsOf(a).andExpect(jsonPath("$.data[*].memberId", hasItem(c.getId().intValue())));
        friendsOf(c).andExpect(jsonPath("$.data[*].memberId", hasItem(a.getId().intValue())));
        assertEquals(0, jdbc.queryForObject("select count(*) from friend_unlink where member_low_id=? and member_high_id=?", Integer.class,
                Math.min(a.getId(), c.getId()), Math.max(a.getId(), c.getId())));

        // 친구 끊기 전에 보낸 요청으로는 다시 맺지 않는다
        var b = member(uniq("정우진"));
        var d = member(uniq("한예린"));
        long old = sendOk(b, d);
        befriend(b, d);          // 그사이 추천 코드로 친구가 됨
        mvc.perform(delete("/api/v1/friends/" + d.getId()).with(as(b.getId()))).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/friends/requests/" + old + "/accept").with(as(d.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_CLOSED"));
        friendsOf(d).andExpect(jsonPath("$.data[*].memberId", not(hasItem(b.getId().intValue()))));
    }

    @Test
    void reversePendingDeclineCooldownCancelAndBadTargets() throws Exception {
        var a = member(uniq("서지안"));
        var c = member(uniq("오하린"));
        long id = sendOk(a, c);
        // 반대 방향 요청은 409(수락 안내), 행은 하나
        send(c, a).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_REVERSE_PENDING"));
        assertEquals(1, pendingRows(a, c));

        // 거절: 다시 보내도 204, 보낸 사람은 24시간 다시 못 보냄. 받은 사람은 보낼 수 있다
        mvc.perform(post("/api/v1/friends/requests/" + id + "/decline").with(as(c.getId()))).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/friends/requests/" + id + "/decline").with(as(c.getId()))).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(c.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_CLOSED"));
        send(a, c).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_COOLDOWN"));
        // 24시간이 지나면 다시 보낼 수 있다
        jdbc.update("update friend_request set responded_at=? where id=?", LocalDateTime.now().minusHours(25), id);
        long again = sendOk(a, c);

        // 취소: 다시 보내도 204, 받은 사람은 취소할 수 없다(404)
        mvc.perform(delete("/api/v1/friends/requests/" + again).with(as(c.getId()))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/friends/requests/" + again).with(as(a.getId()))).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/friends/requests/" + again).with(as(a.getId()))).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/friends/requests/" + again + "/accept").with(as(c.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_CLOSED"));
        assertEquals(0, pendingRows(a, c));
        // 취소한 뒤에는 바로 다시 보낼 수 있다
        sendOk(a, c);

        // 나 자신·0·없는 회원·비로그인·빈 본문
        send(a, a).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_INVALID_TARGET"));
        mvc.perform(post("/api/v1/friends/requests").with(as(a.getId())).contentType(MediaType.APPLICATION_JSON).content("{\"receiverId\":0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/friends/requests").with(as(a.getId())).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/friends/requests").with(as(a.getId())).contentType(MediaType.APPLICATION_JSON).content("{\"receiverId\":987654321}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FRIEND_MEMBER_NOT_FOUND"));
        mvc.perform(post("/api/v1/friends/requests").contentType(MediaType.APPLICATION_JSON).content("{\"receiverId\":" + c.getId() + "}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/friends/requests/987654321/accept").with(as(c.getId()))).andExpect(status().isNotFound());
    }

    @Test
    void blockClosesPendingHidesFromSearchAndUnblockDoesNotRestore() throws Exception {
        String name = uniq("강민서");
        var a = member(uniq("임도현"));
        var c = member(name);
        long id = sendOk(a, c);
        mvc.perform(put("/api/v1/blocks/" + a.getId()).with(as(c.getId()))).andExpect(status().isNoContent());

        assertEquals("CLOSED", jdbc.queryForObject("select status from friend_request where id=?", String.class, id));
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(c.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_CLOSED"));
        // 차단당한 쪽에게는 없는 회원처럼 보인다
        mvc.perform(get("/api/v1/members/search").param("q", name).with(as(a.getId()))).andExpect(jsonPath("$.data", hasSize(0)));
        send(a, c).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FRIEND_MEMBER_NOT_FOUND"));
        mvc.perform(get("/api/v1/friends/relation/" + c.getId()).with(as(a.getId()))).andExpect(status().isNotFound());

        // 차단을 풀어도 요청·친구는 되살아나지 않는다. 새로 요청할 수 있다
        mvc.perform(delete("/api/v1/blocks/" + a.getId()).with(as(c.getId()))).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/friends/relation/" + c.getId()).with(as(a.getId()))).andExpect(jsonPath("$.data.relation").value("NONE"));
        sendOk(a, c);
    }

    @Test
    void crossRequestsAtTheSameTimeLeaveOnePending() throws Exception {
        for (int round = 0; round < 5; round++) {
            var a = member(uniq("동시가"));
            var c = member(uniq("동시나"));
            var pool = Executors.newFixedThreadPool(2);
            var start = new CountDownLatch(1);
            List<Future<Integer>> codes = new ArrayList<>();
            for (var pair : List.of(new MemberEntity[]{a, c}, new MemberEntity[]{c, a}, new MemberEntity[]{a, c}, new MemberEntity[]{c, a})) {
                codes.add(pool.submit(() -> { start.await(); return send(pair[0], pair[1]).andReturn().getResponse().getStatus(); }));
            }
            start.countDown();
            List<Integer> st = new ArrayList<>();
            for (var f : codes) st.add(f.get(20, TimeUnit.SECONDS));
            pool.shutdown();
            assertEquals(1, pendingRows(a, c), "라운드 " + round + " 응답 " + st);
            assertEquals(1, st.stream().filter(s -> s == 201).count(), "새 요청은 하나 " + st);
            assertTrue(st.stream().allMatch(s -> s == 201 || s == 200 || s == 409), st.toString());
        }
    }

    @Test
    void searchRulesAndSuggestions() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 5);
        var me = member("검색" + tag + "나");
        var twin1 = member("동명" + tag);
        var twin2 = member("동명" + tag);
        var prefix = member("동명" + tag + "이");
        var contains = member("김동명" + tag);
        var pct = member("백%" + tag);

        // 정확히 같은 이름 둘(id 순) → 앞이 같은 이름 → 들어 있는 이름
        mvc.perform(get("/api/v1/members/search").param("q", "동명" + tag).with(as(me.getId())))
                .andExpect(jsonPath("$.data[*].memberId", contains(twin1.getId().intValue(), twin2.getId().intValue(),
                        prefix.getId().intValue(), contains.getId().intValue())));
        // %·_ 는 글자 그대로
        mvc.perform(get("/api/v1/members/search").param("q", "%" + tag).with(as(me.getId())))
                .andExpect(jsonPath("$.data[*].memberId", contains(pct.getId().intValue())));
        mvc.perform(get("/api/v1/members/search").param("q", "_" + tag.substring(1)).with(as(me.getId())))
                .andExpect(jsonPath("$.data", hasSize(0)));
        // 탈퇴·정지 회원은 빠짐
        var gone = member("떠남" + tag);
        var paused = member("떠남" + tag + "정지");
        jdbc.update("update member set status='WITHDRAWN' where id=?", gone.getId());
        jdbc.update("update member set status='SUSPENDED' where id=?", paused.getId());
        mvc.perform(get("/api/v1/members/search").param("q", "떠남" + tag).with(as(me.getId()))).andExpect(jsonPath("$.data", hasSize(0)));
        // 가입(약관·온보딩)을 마치지 않은 회원은 빠짐(#500)
        signupUnfinished("미가입" + tag);
        mvc.perform(get("/api/v1/members/search").param("q", "미가입" + tag).with(as(me.getId()))).andExpect(jsonPath("$.data", hasSize(0)));
        // 나 자신은 빠짐, 결과 없음은 빈 목록
        mvc.perform(get("/api/v1/members/search").param("q", "검색" + tag).with(as(me.getId()))).andExpect(jsonPath("$.data", hasSize(0)));
        // 1자·21자·빈 값은 400
        for (String q : List.of("가", " 가 ", "가".repeat(21), "")) {
            mvc.perform(get("/api/v1/members/search").param("q", q).with(as(me.getId())))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MEMBER_SEARCH_QUERY_INVALID"));
        }

        // 추천: 친구의 친구, 함께 아는 친구 수 많은 순
        var f1 = member("친구1" + tag);
        var f2 = member("친구2" + tag);
        var both = member("둘다" + tag);
        var one = member("하나" + tag);
        befriend(me, f1);  // 추천 코드 친구와
        link(me, f2);      // 요청 수락 친구를 같이 센다
        link(f1, both);
        link(f2, both);
        link(f1, one);
        // 친구의 친구여도 가입을 마치지 않았으면 추천하지 않는다(#500)
        var unfinished = signupUnfinished("미가입친구" + tag);
        link(f1, unfinished);
        link(f2, unfinished);
        mvc.perform(get("/api/v1/friends/suggestions").with(as(me.getId())))
                .andExpect(jsonPath("$.data[*].memberId", contains(both.getId().intValue(), one.getId().intValue())))
                .andExpect(jsonPath("$.data[0].mutualFriendCount").value(2))
                .andExpect(jsonPath("$.data[1].relation").value("NONE"));
        sendOk(me, one);
        mvc.perform(get("/api/v1/friends/suggestions").with(as(me.getId())))
                .andExpect(jsonPath("$.data[1].relation").value("SENT"));
        mvc.perform(put("/api/v1/blocks/" + both.getId()).with(as(me.getId()))).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/friends/suggestions").with(as(me.getId())))
                .andExpect(jsonPath("$.data[*].memberId", contains(one.getId().intValue())));
    }

    /** 리뷰 B2: 수락이 회원 잠금을 기다리는 사이 보낸 사람이 취소하면, 수락은 409 로 끝나고 친구가 되지 않는다. */
    @Test
    void cancelCommittedWhileAcceptWaitsIsNotOverwritten() throws Exception {
        var a = member(uniq("경합가"));
        var b = member(uniq("경합나"));
        long id = sendOk(a, b);
        var pool = Executors.newFixedThreadPool(2);
        var hold = dataSource.getConnection();
        try {
            hold.setAutoCommit(false);
            try (var st = hold.prepareStatement("select id from member where id=? for update")) {
                st.setLong(1, a.getId()); st.executeQuery();
            }
            Future<Integer> accept = pool.submit(() -> mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(b.getId())))
                    .andReturn().getResponse().getStatus());
            Thread.sleep(800); // 수락이 회원 잠금에서 기다리는 중
            mvc.perform(delete("/api/v1/friends/requests/" + id).with(as(a.getId()))).andExpect(status().isNoContent());
            hold.commit();
            assertEquals(409, accept.get(20, TimeUnit.SECONDS));
        } finally {
            hold.close();
            pool.shutdown();
        }
        assertEquals("CANCELED", jdbc.queryForObject("select status from friend_request where id=?", String.class, id));
        assertEquals(0, jdbc.queryForObject("select count(*) from friendship where member_low_id=? and member_high_id=?", Integer.class,
                Math.min(a.getId(), b.getId()), Math.max(a.getId(), b.getId())));
    }

    /** 리뷰 B1: 운영처럼 db/*.sql 로 만든 ENUM 알림 표에서도 친구 요청 알림이 저장된다. */
    @Test
    void friendNotificationsAreStoredInSqlFileEnumTable() throws Exception {
        try {
            enumTableScenario();
        } finally {
            // 중간에 실패해도 뒤 시험이 VARCHAR 표를 쓰게 되돌린다
            jdbc.execute("alter table notification modify column type varchar(32) not null");
        }
    }

    private void enumTableScenario() throws Exception {
        jdbc.execute("drop table notification");
        new ResourceDatabasePopulator(new FileSystemResource("db/notification.sql")).execute(dataSource);
        new ResourceDatabasePopulator(new FileSystemResource("db/notification_types.sql")).execute(dataSource);
        var fix = new ResourceDatabasePopulator(new FileSystemResource("db/notification_friend_types.sql"));
        fix.execute(dataSource);
        fix.execute(dataSource); // 두 번째는 아무 일도 없다
        // 그 뒤에 옛 목록 파일을 다시 돌려도 친구 알림 값을 지우지 않는다
        new ResourceDatabasePopulator(new FileSystemResource("db/notification_types.sql")).execute(dataSource);
        String type = jdbc.queryForObject("select column_type from information_schema.columns where table_schema=database() "
                + "and table_name='notification' and column_name='type'", String.class);
        assertTrue(type.contains("'FRIEND_REQUEST_RECEIVED'") && type.contains("'FRIEND_REQUEST_ACCEPTED'") && type.contains("'SCHOOL_NEWS'"), type);
        var a = member(uniq("알림가"));
        var c = member(uniq("알림나"));
        long id = sendOk(a, c);
        assertEquals(1, notifications(c, "FRIEND_REQUEST_RECEIVED"));
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(c.getId()))).andExpect(status().isOk());
        assertEquals(1, notifications(a, "FRIEND_REQUEST_ACCEPTED"));
        // VARCHAR 로 바뀐 표에는 두 파일 모두 아무것도 하지 않는다
        jdbc.execute("alter table notification modify column type varchar(32) not null");
        fix.execute(dataSource);
        new ResourceDatabasePopulator(new FileSystemResource("db/notification_types.sql")).execute(dataSource);
        assertEquals("varchar(32)", jdbc.queryForObject("select column_type from information_schema.columns where table_schema=database() "
                + "and table_name='notification' and column_name='type'", String.class));
    }

    /** 재리뷰 R1: 탈퇴·정지 회원에게는 요청을 못 보내고, 그사이 정지된 사람의 요청은 수락해도 친구가 되지 않는다. */
    @Test
    void withdrawnOrSuspendedMembersCannotBecomeFriends() throws Exception {
        var a = member(uniq("상태가"));
        var gone = member(uniq("상태탈퇴"));
        jdbc.update("update member set status='WITHDRAWN' where id=?", gone.getId());
        send(a, gone).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FRIEND_MEMBER_NOT_FOUND"));
        mvc.perform(get("/api/v1/friends/relation/" + gone.getId()).with(as(a.getId()))).andExpect(status().isNotFound());

        var s = member(uniq("상태정지"));
        long id = sendOk(s, a);
        mvc.perform(get("/api/v1/friends/requests/count").with(as(a.getId()))).andExpect(jsonPath("$.data.received").value(1));
        jdbc.update("update member set status='SUSPENDED' where id=?", s.getId());
        // 요청함·뱃지에서 빠지고, 수락은 409
        mvc.perform(get("/api/v1/friends/requests").with(as(a.getId()))).andExpect(jsonPath("$.data", hasSize(0)));
        mvc.perform(get("/api/v1/friends/requests/count").with(as(a.getId()))).andExpect(jsonPath("$.data.received").value(0));
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(a.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_CLOSED"));
        assertEquals(0, jdbc.queryForObject("select count(*) from friendship where member_low_id=? and member_high_id=?", Integer.class,
                Math.min(a.getId(), s.getId()), Math.max(a.getId(), s.getId())));

        // 추천 코드로 친구였어도 정지되면 친구가 아니다(areFriends)
        var b = member(uniq("상태친구"));
        befriend(a, b);
        jdbc.update("update member set status='SUSPENDED' where id=?", b.getId());
        mvc.perform(get("/api/v1/friends/relation/" + a.getId()).with(as(b.getId()))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/friends/relation/" + b.getId()).with(as(a.getId()))).andExpect(status().isNotFound());
    }

    @Test
    void twoLetterSearchMatchesOnlyTheStart() throws Exception {
        // 공유 시험 DB 에 같은 앞 두 글자 회원이 쌓이지 않게 한글 음절 두 개를 무작위로 고른다
        var rnd = java.util.concurrent.ThreadLocalRandom.current();
        String two = new String(new char[]{(char) (0xAC00 + rnd.nextInt(11172)), (char) (0xAC00 + rnd.nextInt(11172))});
        var me = member(uniq("두글자나"));
        var starts = member(two + "시작" + UUID.randomUUID().toString().substring(0, 4));
        var middle = member("가" + two + "가운데" + UUID.randomUUID().toString().substring(0, 4));
        mvc.perform(get("/api/v1/members/search").param("q", two).with(as(me.getId())))
                .andExpect(jsonPath("$.data[*].memberId", hasItem(starts.getId().intValue())))
                .andExpect(jsonPath("$.data[*].memberId", not(hasItem(middle.getId().intValue()))));
        mvc.perform(get("/api/v1/members/search").param("q", "가" + two).with(as(me.getId())))
                .andExpect(jsonPath("$.data[*].memberId", hasItem(middle.getId().intValue())));
    }

    @Test
    void dailySendLimit() throws Exception {
        var a = member(uniq("하루가"));
        var c = member(uniq("하루나"));
        jdbc.update("insert into friend_request (requester_id, receiver_id, status, created_at) "
                + "select ?, ?, 'CANCELED', ? from information_schema.columns limit 50", a.getId(), c.getId(), java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul")));
        send(a, c).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FRIEND_REQUEST_TOO_MANY"));
        jdbc.update("update friend_request set created_at = ? where requester_id=?", java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul")).minusHours(25), a.getId());
        sendOk(a, c);
    }

    @Test
    void sqlFileMatchesHibernateTablesAndIsRepeatable() throws Exception {
        jdbc.execute("drop table friend_request");
        jdbc.execute("drop table friendship");
        var sql = new ResourceDatabasePopulator(new FileSystemResource("db/friend_request.sql"));
        sql.execute(dataSource);
        sql.execute(dataSource);
        var a = member(uniq("표가"));
        var c = member(uniq("표나"));
        long id = sendOk(a, c);
        mvc.perform(post("/api/v1/friends/requests/" + id + "/accept").with(as(c.getId()))).andExpect(status().isOk());
        friendsOf(a).andExpect(jsonPath("$.data[*].memberId", hasItem(c.getId().intValue())));
        // 대기 요청 유일 키가 SQL 파일에도 있다
        jdbc.update("insert into friend_request (requester_id, receiver_id, status, pending_key, created_at) values (1, 2, 'PENDING', '1:2', now())");
        assertThrows(Exception.class, () ->
                jdbc.update("insert into friend_request (requester_id, receiver_id, status, pending_key, created_at) values (2, 1, 'PENDING', '1:2', now())"));
    }
}
