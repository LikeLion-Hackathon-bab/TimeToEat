package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.*;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 관리자 신고 처리(TimeToEat#334). E2E-25 2~4단계, E2E-36 신고 처리, TC-D108·D109·D111. */
@AutoConfigureMockMvc
class AdminModerationIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;
    @Autowired JwtProvider jwtProvider;

    private RequestPostProcessor as(MemberEntity m, Role role) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), role));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private RequestPostProcessor as(MemberEntity m) { return as(m, m.getRole()); }

    private MemberEntity admin(String name) {
        var m = member(name);
        jdbc.update("update member set role='ROLE_ADMIN' where id=?", m.getId());
        return members.findById(m.getId()).orElseThrow();
    }

    private long article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();
    }

    private long report(MemberEntity reporter, String type, long id, String reason) throws Exception {
        mvc.perform(post("/api/v1/reports").with(as(reporter)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetType\":\"" + type + "\",\"targetId\":" + id + ",\"reason\":\"" + reason + "\"}"))
                .andExpect(status().isCreated());
        return jdbc.queryForObject("select max(id) from report where reporter_id=?", Long.class, reporter.getId());
    }

    /** 알림은 커밋 뒤 알림 스레드에서 만들어진다. 잠깐 기다린다. */
    private java.util.Map<String, Object> awaitNotification(MemberEntity receiver, String type) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            var rows = jdbc.queryForList("select title, body, url from notification where receiver_id=? and type=?",
                    receiver.getId(), type);
            if (!rows.isEmpty()) return rows.get(0);
            Thread.sleep(100);
        }
        throw new AssertionError(type + " 알림이 오지 않았다");
    }

    private String resolveBody(String action, String note, Long version) {
        return "{\"action\":\"" + action + "\"" + (note == null ? "" : ",\"note\":\"" + note + "\"")
                + (version == null ? "" : ",\"version\":" + version) + "}";
    }

    @Test
    void onlyAdminsReachAdminApi() throws Exception {
        var user = member("김민준");
        mvc.perform(get("/api/v1/admin/reports").with(as(user))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/audit-logs").with(as(user))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/reports/1/resolve").with(as(user)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("DISMISS", null, null))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/reports")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/me").with(as(user))).andExpect(status().isForbidden());
        // 토큰에는 관리자 역할이 남아 있지만 DB에서 역할을 내렸다: 403
        mvc.perform(get("/api/v1/admin/reports").with(as(user, Role.ROLE_ADMIN)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ADMIN_ONLY"));
        // 실제 토큰(필터 경유)으로도 일반 회원은 403
        String token = jwtProvider.generateAccessToken(user, new Date());
        mvc.perform(get("/api/v1/admin/reports").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        var adm = admin("관리자");
        mvc.perform(get("/api/v1/admin/me").with(as(adm))).andExpect(status().isOk()).andExpect(jsonPath("$.data").value(adm.getId()));
        mvc.perform(get("/api/v1/admin/reports").header("Authorization", "Bearer " + jwtProvider.generateAccessToken(adm, new Date())))
                .andExpect(status().isOk());
    }

    @Test
    void hideArticleClosesAllReportsOnTargetAndIsAudited() throws Exception {
        var adm = admin("운영자");
        var a = member("최서연");
        var c = member("박지윤");
        var b = member("강태민");
        befriend(b, a);
        long art = article(b);
        long r1 = report(a, "ARTICLE", art, "SEXUAL");
        long r2 = report(c, "ARTICLE", art, "SPAM");

        // 신고만으로는 아무 조치 없음
        mvc.perform(get("/api/v1/articles/" + art).with(as(a))).andExpect(status().isOk());
        assertEquals("ACTIVE", jdbc.queryForObject("select status from member where id=?", String.class, b.getId()));

        mvc.perform(get("/api/v1/admin/reports").with(as(adm))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[?(@.reportId==" + r1 + ")].sameTargetCount").value(hasItem(2)))
                .andExpect(jsonPath("$.data.content[?(@.reportId==" + r1 + ")].targetMemberName").value(hasItem("강태민")));
        mvc.perform(get("/api/v1/admin/reports/" + r1).with(as(adm))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.target.exists").value(true))
                .andExpect(jsonPath("$.data.target.hidden").value(false))
                .andExpect(jsonPath("$.data.targetMember.username").value("강태민"))
                .andExpect(jsonPath("$.data.version").value(0));

        // 사유 없이 조치하면 400
        mvc.perform(post("/api/v1/admin/reports/" + r1 + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("HIDE_CONTENT", " ", 0L))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MODERATION_REASON_REQUIRED"));
        mvc.perform(post("/api/v1/admin/reports/" + r1 + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                        .content(resolveBody("HIDE_CONTENT", "선정적인 사진", 0L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIONED"))
                .andExpect(jsonPath("$.data.target.hidden").value(true))
                .andExpect(jsonPath("$.data.history[0].action").value("CONTENT_HIDE"))
                .andExpect(jsonPath("$.data.history[0].beforeState").value("VISIBLE"))
                .andExpect(jsonPath("$.data.history[0].afterState").value("HIDDEN"))
                .andExpect(jsonPath("$.data.history[0].adminId").value(adm.getId()));

        // 같은 대상 두 번째 신고도 같이 닫힘. 신고자는 결과를 본다
        assertEquals("ACTIONED", jdbc.queryForObject("select status from report where id=?", String.class, r2));
        // 함께 닫힌 신고도 감사 기록이 남는다
        assertEquals("REPORT_BULK_CLOSE", jdbc.queryForObject(
                "select action from moderation_action where report_id=?", String.class, r2));
        mvc.perform(get("/api/v1/reports/me").with(as(c))).andExpect(jsonPath("$.data[0].status").value("ACTIONED"));

        // 숨긴 글: 상세·피드·프로필에서 빠지고 댓글도 못 단다(작성자 본인 포함)
        mvc.perform(get("/api/v1/articles/" + art).with(as(a))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/" + art).with(as(b))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/" + art + "/comments").with(as(a))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/by-author/" + b.getId()).with(as(a))).andExpect(jsonPath("$.content", hasSize(0)));
        mvc.perform(get("/api/v1/articles/home").with(as(a))).andExpect(jsonPath("$.content[*].articleId", not(hasItem((int) art))));
        mvc.perform(get("/api/v1/members/me/articles").with(as(b))).andExpect(jsonPath("$.data.content", hasSize(0))); // 작성자의 내 식사 목록에서도 빠짐
        mvc.perform(post("/api/v1/articles/" + art + "/comments").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"hi\"}")).andExpect(status().isNotFound());

        // 쓴 사람에게만 숨김 알림(신고 종류 + 이의 제기 경로). 신고한 사람과 관리자 메모는 알림에 없다(E-05)
        var hiddenNoti = awaitNotification(b, "CONTENT_HIDDEN");
        assertEquals("/settings/inquiries/new?appeal=article-" + art, hiddenNoti.get("url"));
        assertTrue(((String) hiddenNoti.get("body")).startsWith("사유: 음란·선정적인 내용."));
        assertFalse(((String) hiddenNoti.get("body")).contains("선정적인 사진"));
        assertEquals(0, jdbc.queryForObject("select count(*) from notification where type='CONTENT_HIDDEN' and receiver_id in (?,?)",
                Integer.class, a.getId(), c.getId()));

        // 이미 처리됨: 409
        mvc.perform(post("/api/v1/admin/reports/" + r1 + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("DISMISS", "다시", null))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_ALREADY_RESOLVED"));

        // 복구(이의 제기 뒤 재검토)
        mvc.perform(patch("/api/v1/admin/articles/" + art + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"hidden\":false,\"reason\":\"재검토 결과 문제 없음\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hidden").value(false));
        mvc.perform(get("/api/v1/articles/" + art).with(as(a))).andExpect(status().isOk());
        assertEquals("/post/" + art, awaitNotification(b, "CONTENT_RESTORED").get("url"));

        mvc.perform(get("/api/v1/admin/audit-logs").with(as(adm))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].action").value("CONTENT_RESTORE"))
                .andExpect(jsonPath("$.data.content[0].reason").value("재검토 결과 문제 없음"))
                .andExpect(jsonPath("$.data.content[1].action").value("CONTENT_HIDE"));
    }

    @Test
    void suspendBlocksMemberAndCanBeLifted() throws Exception {
        var adm = admin("관리자2");
        var a = member("이소율");
        var b = member("정하준");
        long r = report(a, "MEMBER", b.getId(), "FRAUD");

        // 관리자는 정지할 수 없음
        mvc.perform(patch("/api/v1/admin/members/" + adm.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"SUSPENDED\",\"reason\":\"x\"}")).andExpect(status().isForbidden());
        // 글 숨김은 회원 신고에 쓸 수 없음
        mvc.perform(post("/api/v1/admin/reports/" + r + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("HIDE_CONTENT", "x", null))).andExpect(status().isBadRequest());
        assertEquals("RECEIVED", jdbc.queryForObject("select status from report where id=?", String.class, r)); // 되돌려짐

        mvc.perform(post("/api/v1/admin/reports/" + r + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("SUSPEND_MEMBER", "사기 거래 유도", null))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.targetMember.status").value("SUSPENDED"));
        assertEquals("SUSPENDED", jdbc.queryForObject("select status from member where id=?", String.class, b.getId()));

        // 정지된 회원의 실제 토큰 요청: 403 MEMBER_SUSPENDED
        String token = "Bearer " + jwtProvider.generateAccessToken(b, new Date());
        mvc.perform(get("/api/v1/blocks").header("Authorization", token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MEMBER_SUSPENDED"));

        // WITHDRAWN 으로는 못 바꿈, 사유 필수
        mvc.perform(patch("/api/v1/admin/members/" + b.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"WITHDRAWN\",\"reason\":\"x\"}")).andExpect(status().isBadRequest());
        mvc.perform(patch("/api/v1/admin/members/" + b.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\"}")).andExpect(status().isBadRequest());
        mvc.perform(patch("/api/v1/admin/members/" + b.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\",\"reason\":\"이의 제기 받아들임\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACTIVE"));
        mvc.perform(get("/api/v1/blocks").header("Authorization", token)).andExpect(status().isOk());

        assertEquals(2, jdbc.queryForObject("select count(*) from moderation_action where target_type='MEMBER' and target_id=?",
                Integer.class, b.getId()));
    }

    @Test
    void hiddenCommentDropsWithRepliesAndDismissChangesNothing() throws Exception {
        var adm = admin("관리자3");
        var a = member("윤서준");
        var b = member("한지민");
        befriend(a, b); // 댓글은 글쓴이의 친구만 단다
        long art = article(a);
        mvc.perform(post("/api/v1/articles/" + art + "/comments").with(as(b)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"욕설\"}")).andExpect(status().is2xxSuccessful());
        long cmt = jdbc.queryForObject("select max(id) from article_comment where author_id=?", Long.class, b.getId());
        mvc.perform(post("/api/v1/articles/" + art + "/comments").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"답글\",\"parentCommentId\":" + cmt + "}")).andExpect(status().is2xxSuccessful());

        long r = report(a, "COMMENT", cmt, "ABUSE");
        long other = report(b, "ARTICLE", art, "SPAM");
        // 문제 없음도 사유가 있어야 한다
        mvc.perform(post("/api/v1/admin/reports/" + other + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("DISMISS", null, null))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MODERATION_REASON_REQUIRED"));
        mvc.perform(post("/api/v1/admin/reports/" + other + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("DISMISS", "문제 없음", null))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISMISSED"));
        mvc.perform(get("/api/v1/articles/" + art).with(as(a))).andExpect(status().isOk());

        mvc.perform(post("/api/v1/admin/reports/" + r + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("HIDE_CONTENT", "욕설", null))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/articles/" + art + "/comments").with(as(a))).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(post("/api/v1/articles/" + art + "/comments").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"또\",\"parentCommentId\":" + cmt + "}")).andExpect(status().isNotFound());
        // 숨긴 댓글은 쓴 사람도 고칠 수 없다
        mvc.perform(patch("/api/v1/articles/" + art + "/comments/" + cmt).with(as(b)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"고침\"}")).andExpect(status().isNotFound());
        mvc.perform(patch("/api/v1/admin/comments/" + cmt + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"hidden\":false,\"reason\":\"복구\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/articles/" + art + "/comments").with(as(a))).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void twoAdminsAtOnceOnlyOneWins() throws Exception {
        var adm1 = admin("관리자4");
        var adm2 = admin("관리자5");
        var a = member("오세훈");
        var b = member("서민지");
        long r = report(a, "MEMBER", b.getId(), "ABUSE");

        // 낡은 버전으로 처리하면 409
        mvc.perform(post("/api/v1/admin/reports/" + r + "/resolve").with(as(adm1)).contentType(MediaType.APPLICATION_JSON)
                .content(resolveBody("DISMISS", "낡은 버전", 7L))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_CONFLICT"));

        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<Integer>>();
        for (var adm : new MemberEntity[]{adm1, adm2}) {
            String action = adm == adm1 ? "SUSPEND_MEMBER" : "DISMISS";
            futures.add(pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/v1/admin/reports/" + r + "/resolve").with(as(adm))
                        .contentType(MediaType.APPLICATION_JSON).content(resolveBody(action, "동시", 0L)))
                        .andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        var codes = new ArrayList<Integer>();
        for (var f : futures) codes.add(f.get(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertTrue(codes.contains(200), codes.toString());
        assertTrue(codes.contains(409), codes.toString());
        // 조치 기록은 하나. 진 쪽의 조치는 되돌려졌다
        assertEquals(1, jdbc.queryForObject("select count(*) from moderation_action where report_id=?", Integer.class, r));
        String result = jdbc.queryForObject("select status from report where id=?", String.class, r);
        String member = jdbc.queryForObject("select status from member where id=?", String.class, b.getId());
        assertEquals(result.equals("ACTIONED") ? "SUSPENDED" : "ACTIVE", member);
    }

    /** 리뷰 지적: 같은 대상의 서로 다른 신고를 두 관리자가 동시에 처리해도 교착·500 없이 한쪽만 이긴다. */
    @Test
    void twoAdminsOnDifferentReportsOfSameTarget() throws Exception {
        for (int round = 0; round < 5; round++) {
            var adm1 = admin("관리자6" + round);
            var adm2 = admin("관리자7" + round);
            var a = member("신고자A" + round);
            var c = member("신고자C" + round);
            var b = member("대상" + round);
            long r1 = report(a, "MEMBER", b.getId(), "ABUSE");
            long r2 = report(c, "MEMBER", b.getId(), "SPAM");

            var pool = Executors.newFixedThreadPool(2);
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<Integer>>();
            futures.add(pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/v1/admin/reports/" + r1 + "/resolve").with(as(adm1))
                        .contentType(MediaType.APPLICATION_JSON).content(resolveBody("SUSPEND_MEMBER", "욕설", 0L)))
                        .andReturn().getResponse().getStatus();
            }));
            futures.add(pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/v1/admin/reports/" + r2 + "/resolve").with(as(adm2))
                        .contentType(MediaType.APPLICATION_JSON).content(resolveBody("DISMISS", "문제 없음", 0L)))
                        .andReturn().getResponse().getStatus();
            }));
            start.countDown();
            var codes = new ArrayList<Integer>();
            for (var f : futures) codes.add(f.get(60, TimeUnit.SECONDS));
            pool.shutdown();
            assertEquals(1, codes.stream().filter(x -> x == 200).count(), codes.toString());
            assertEquals(1, codes.stream().filter(x -> x == 409).count(), codes.toString());
            // 두 신고는 같은 결과로 닫혔고, 조치 기록은 신고마다 하나씩
            String s1 = jdbc.queryForObject("select status from report where id=?", String.class, r1);
            String s2 = jdbc.queryForObject("select status from report where id=?", String.class, r2);
            assertEquals(s1, s2);
            assertEquals(1, jdbc.queryForObject("select count(*) from moderation_action where report_id=?", Integer.class, r1));
            assertEquals(1, jdbc.queryForObject("select count(*) from moderation_action where report_id=?", Integer.class, r2));
            String member = jdbc.queryForObject("select status from member where id=?", String.class, b.getId());
            assertEquals(s1.equals("ACTIONED") ? "SUSPENDED" : "ACTIVE", member);
        }
    }

    /** 리뷰 지적: 숨김이 그 사이 늘어난 좋아요·댓글 수를 옛 값으로 덮지 않는다. */
    @Test
    void hidingKeepsCountersChangedMeanwhile() throws Exception {
        var adm = admin("관리자8");
        var a = member("작성자8");
        long art = article(a);
        // 다른 요청이 숫자를 바꾼 상황(엔티티를 거치지 않는 UPDATE)
        jdbc.update("update article set like_count = 5, comment_count = 3 where id=?", art);
        Long version = jdbc.queryForObject("select version from article where id=?", Long.class, art);
        mvc.perform(patch("/api/v1/admin/articles/" + art + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"hidden\":true,\"reason\":\"광고\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hidden").value(true));
        assertEquals(5, jdbc.queryForObject("select like_count from article where id=?", Integer.class, art));
        assertEquals(3, jdbc.queryForObject("select comment_count from article where id=?", Integer.class, art));
        // 엔티티 전체 저장이 아니라 숨김 칸만 바꿨다(전체 저장이면 버전이 오른다)
        assertEquals(version, jdbc.queryForObject("select version from article where id=?", Long.class, art));
    }

    /** SF-6: 정지·탈퇴한 회원의 공고는 목록(모집 중·다시 열릴 마감)에서 빠지고 참여·신청을 받지 않는다(410). 정지를 풀면 되살아난다. */
    @Test
    void suspendedOrWithdrawnAuthorsPostsLeaveListAndRefuseJoin() throws Exception {
        var adm = admin("관리자정지공고");
        var author = member("정지될작성자");
        var c = member("참여하려는회원");
        var d = member("승인신청회원");
        long open = openPost(author, 4).getId();
        var fullRow = savePost(author, 1, com.example.timetoeat.domain.post.domain.Status.CLOSED,
                java.time.LocalDateTime.now().plusHours(2), java.time.LocalDateTime.now().plusDays(1));
        jdbc.update("update post set close_reason='FULL' where id=?", fullRow.getId());
        long full = fullRow.getId();
        long approval = openPost(author, 4).getId();
        jdbc.update("update post set approval_required=1 where id=?", approval);

        mvc.perform(get("/api/v1/posts").param("includeFull", "true").with(as(c)))
                .andExpect(jsonPath("$.data[*].postId", hasItems((int) open, (int) full, (int) approval)));

        mvc.perform(patch("/api/v1/admin/members/" + author.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"SUSPENDED\",\"reason\":\"노쇼 반복\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/posts").param("includeFull", "true").with(as(c)))
                .andExpect(jsonPath("$.data[*].postId", not(hasItem((int) open))))
                .andExpect(jsonPath("$.data[*].postId", not(hasItem((int) full))))
                .andExpect(jsonPath("$.data[*].postId", not(hasItem((int) approval))));
        mvc.perform(post("/api/v1/participate/" + open).with(as(c))).andExpect(status().isGone());
        mvc.perform(post("/api/v1/participate/" + approval).with(as(d))).andExpect(status().isGone());
        assertEquals(0, participationRows(open));
        assertEquals(0, jdbc.queryForObject("select count(*) from participation_request where post_id=?", Integer.class, approval));
        // 공고 자체는 그대로 남는다(정지는 상태만 바꾼다)
        assertEquals("OPEN", jdbc.queryForObject("select status from post where id=?", String.class, open));

        // 정지를 풀면 다시 목록에 나오고 참여된다
        mvc.perform(patch("/api/v1/admin/members/" + author.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\",\"reason\":\"이의 제기 받아들임\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/posts").param("includeFull", "true").with(as(c)))
                .andExpect(jsonPath("$.data[*].postId", hasItems((int) open, (int) full, (int) approval)));
        mvc.perform(post("/api/v1/participate/" + open).with(as(c))).andExpect(status().is2xxSuccessful());
        assertEquals(1, participationRows(open));

        // 탈퇴(상태만 바꾼 경우도) 목록에서 빠진다
        jdbc.update("update member set status='WITHDRAWN' where id=?", author.getId());
        mvc.perform(get("/api/v1/posts").with(as(d)))
                .andExpect(jsonPath("$.data[*].postId", not(hasItem((int) open))));
        mvc.perform(post("/api/v1/participate/" + approval).with(as(d))).andExpect(status().isGone());
    }
}
