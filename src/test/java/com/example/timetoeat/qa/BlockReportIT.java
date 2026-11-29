package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.invitation.application.port.in.command.SendInvitationCommand;
import com.example.timetoeat.domain.invitation.application.port.in.usecase.InvitationUseCase;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.*;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 신고·차단(TimeToEat#325). E2E-04 차단, E2E-25 신고 접수. */
@AutoConfigureMockMvc
class BlockReportIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;
    @Autowired FriendDirectory friends;
    @Autowired InvitationUseCase invitations;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();
    }

    private long comment(MemberEntity author, long articleId, Long parentId) throws Exception {
        String body = parentId == null ? "{\"content\":\"맛있겠다\"}" : "{\"content\":\"답글\",\"parentCommentId\":" + parentId + "}";
        mvc.perform(post("/api/v1/articles/" + articleId + "/comments").with(as(author))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().is2xxSuccessful());
        return jdbc.queryForObject("select max(id) from article_comment where author_id=?", Long.class, author.getId());
    }

    @Test
    void blockHidesEachOtherBothWaysAndCancelsPendingInvites() throws Exception {
        var a = member("김민준");
        var b = member("최서연");
        var c = member("박지윤");
        befriend(a, b);
        befriend(c, a); // 받은 쪽은 한 번만 쓸 수 있어 방향을 나눈다
        befriend(b, c); // 댓글은 글쓴이의 친구만 단다
        invitations.sendInvitation(new MemberId(b.getId()), new SendInvitationCommand(new MemberId(a.getId()), "밥"));
        long art = article(b);
        long cArt = article(c);
        long bComment = comment(b, cArt, null);
        comment(a, cArt, bComment); // a가 b 댓글에 단 답글: 차단 뒤 b에게서도 안 보여야 함
        comment(c, cArt, null);

        // 두 번 눌러도 204, 1건
        mvc.perform(put("/api/v1/blocks/" + b.getId()).with(as(a))).andExpect(status().isNoContent());
        mvc.perform(put("/api/v1/blocks/" + b.getId()).with(as(a))).andExpect(status().isNoContent());
        assertEquals(1, jdbc.queryForObject("select count(*) from member_block where blocker_id=?", Integer.class, a.getId()));

        // 양쪽 모두 친구 목록에서 빠짐(c와의 관계는 그대로)
        assertFalse(friends.friendIdsOf(a.getId()).contains(b.getId()));
        assertFalse(friends.friendIdsOf(b.getId()).contains(a.getId()));
        assertTrue(friends.friendIdsOf(a.getId()).contains(c.getId()));

        // 대기 초대 취소
        assertEquals("CANCELLED", jdbc.queryForObject("select status from invitation where inviter_id=? and invitee_id=?",
                String.class, b.getId(), a.getId()));

        // 차단당한 b도 a를 다시 초대할 수 없음(친구 아님)
        assertThrows(Exception.class, () -> invitations.sendInvitation(new MemberId(b.getId()),
                new SendInvitationCommand(new MemberId(a.getId()), "또")));

        // 글 상세·댓글·좋아요·프로필 글 목록: 양쪽 다 막힘
        mvc.perform(get("/api/v1/articles/" + art).with(as(a))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/" + art + "/comments").with(as(a))).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/articles/" + art + "/like").with(as(a))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/articles/" + art + "/comments").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"hi\"}")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/by-author/" + b.getId()).with(as(a)))
                .andExpect(status().isForbidden()); // 차단 관계는 친구가 아니라서 친구 아닌 회원과 같은 403
        // b 글에 태그됐어도 내 식사 목록(태그된 글)에서 빠진다
        jdbc.update("insert into article_tag (tagged_member_id, article_id) values (?, ?)", a.getId(), art);
        mvc.perform(get("/api/v1/members/me/articles").param("type", "tagged").with(as(a)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.content", hasSize(0)));
        mvc.perform(get("/api/v1/articles/" + art).with(as(a))).andExpect(status().isNotFound()); // 태그돼도 차단이면 못 본다
        jdbc.update("delete from article_tag where article_id=?", art); // 아래 확인은 태그 없이
        long aArt = article(a);
        mvc.perform(get("/api/v1/articles/" + aArt).with(as(b))).andExpect(status().isNotFound());

        // 남의 글(c)에서: a에게는 b 댓글과 그 답글이 안 보이고, b에게는 a 답글이 안 보인다. c 댓글은 둘 다 보인다.
        mvc.perform(get("/api/v1/articles/" + cArt + "/comments").with(as(a)))
                .andExpect(jsonPath("$[*].authorId", not(hasItem(b.getId().intValue()))))
                .andExpect(jsonPath("$[*].authorId", hasItem(c.getId().intValue())))
                .andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/v1/articles/" + cArt + "/comments").with(as(b)))
                .andExpect(jsonPath("$[*].authorId", not(hasItem(a.getId().intValue()))))
                .andExpect(jsonPath("$", hasSize(2)));
        // b 댓글에 답글 달기도 막힘
        mvc.perform(post("/api/v1/articles/" + cArt + "/comments").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"re\",\"parentCommentId\":" + bComment + "}")).andExpect(status().isNotFound());

        // 내 차단 목록
        mvc.perform(get("/api/v1/blocks").with(as(a))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].memberId").value(b.getId()))
                .andExpect(jsonPath("$.data[0].username").value("최서연"));
        mvc.perform(get("/api/v1/blocks").with(as(b))).andExpect(jsonPath("$.data", hasSize(0)));

        // 해제(두 번 해도 204). 차단 표에서 지워진다.
        mvc.perform(delete("/api/v1/blocks/" + b.getId()).with(as(a))).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/blocks/" + b.getId()).with(as(a))).andExpect(status().isNoContent());
        assertEquals(0, jdbc.queryForObject("select count(*) from member_block where blocker_id=?", Integer.class, a.getId()));
        // 해제해도 친구는 저절로 돌아오지 않는다(TC-D015). 친구가 아니므로 b의 글도 볼 수 없다.
        mvc.perform(get("/api/v1/articles/" + art).with(as(a))).andExpect(status().isNotFound());
        // c와의 친구 관계는 그대로
        assertFalse(friends.friendIdsOf(a.getId()).contains(b.getId()));
        assertFalse(friends.friendIdsOf(b.getId()).contains(a.getId()));
        assertFalse(friends.areFriends(a.getId(), b.getId()));
        assertTrue(friends.friendIdsOf(a.getId()).contains(c.getId()));
    }

    @Test
    void blockRejectsSelfUnknownAndAnonymous() throws Exception {
        var a = member("강태민");
        mvc.perform(put("/api/v1/blocks/" + a.getId()).with(as(a))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BLOCK_SELF"));
        mvc.perform(put("/api/v1/blocks/999999999").with(as(a))).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/blocks/0").with(as(a))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/blocks")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/reports").contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetType\":\"MEMBER\",\"targetId\":1,\"reason\":\"SPAM\"}")).andExpect(status().isUnauthorized());
    }

    private String report(String type, long id, String reason, String detail) {
        return "{\"targetType\":\"" + type + "\",\"targetId\":" + id + ",\"reason\":\"" + reason + "\""
                + (detail == null ? "" : ",\"detail\":\"" + detail + "\"") + "}";
    }

    @Test
    void reportIsReceivedOnceAndDoesNotSuspend() throws Exception {
        var a = member("이소율");
        var b = member("정하준");
        befriend(a, b);
        long art = article(b);
        long cmt = comment(b, art, null);

        mvc.perform(post("/api/v1/reports").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                        .content(report("ARTICLE", art, "SPAM", "광고 사진이에요")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.reportId").isNumber());
        assertEquals(b.getId(), jdbc.queryForObject("select target_member_id from report where reporter_id=?", Long.class, a.getId()));

        // 같은 대상 두 번째: 409, 첫 신고는 그대로
        mvc.perform(post("/api/v1/reports").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                        .content(report("ARTICLE", art, "ABUSE", null)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REPORT_DUPLICATE"));
        assertEquals("SPAM", jdbc.queryForObject("select reason from report where reporter_id=?", String.class, a.getId()));

        // 댓글·회원·공고도 신고 가능
        mvc.perform(post("/api/v1/reports").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content(report("COMMENT", cmt, "ABUSE", null))).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/reports").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content(report("MEMBER", b.getId(), "FRAUD", null))).andExpect(status().isCreated());
        var post = openPost(b, 3);
        mvc.perform(post("/api/v1/reports").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content(report("POST", post.getId(), "SPAM", null))).andExpect(status().isCreated());

        // 잘못된 신고
        mvc.perform(post("/api/v1/reports").with(as(b)).contentType(MediaType.APPLICATION_JSON)
                .content(report("ARTICLE", art, "SPAM", null))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_SELF"));
        mvc.perform(post("/api/v1/reports").with(as(b)).contentType(MediaType.APPLICATION_JSON)
                .content(report("MEMBER", a.getId(), "ETC", "  "))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_DETAIL_REQUIRED"));
        mvc.perform(post("/api/v1/reports").with(as(b)).contentType(MediaType.APPLICATION_JSON)
                .content(report("ARTICLE", 999999999, "SPAM", null))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/reports").with(as(b)).contentType(MediaType.APPLICATION_JSON)
                .content(report("CHAT", 1, "SPAM", null))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/reports").with(as(b)).contentType(MediaType.APPLICATION_JSON)
                .content(report("MEMBER", a.getId(), "SPAM", "가".repeat(501)))).andExpect(status().isBadRequest());

        // 내 신고 목록: 4건, 최신부터, 관리자 메모·처리자는 없음
        mvc.perform(get("/api/v1/reports/me").with(as(a))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(4)))
                .andExpect(jsonPath("$.data[0].targetType").value("POST"))
                .andExpect(jsonPath("$.data[0].resolutionNote").doesNotExist())
                .andExpect(jsonPath("$.data[0].resolvedById").doesNotExist());
        mvc.perform(get("/api/v1/reports/me").with(as(b))).andExpect(jsonPath("$.data", hasSize(0)));

        // 신고만으로는 아무 조치 없음: 글은 그대로 보인다
        mvc.perform(get("/api/v1/articles/" + art).with(as(a))).andExpect(status().isOk());
    }

    @Test
    void dailyLimitAndConcurrentDuplicate() throws Exception {
        var a = member("윤서준");
        var targets = new ArrayList<MemberEntity>();
        for (int i = 0; i < 21; i++) targets.add(member("대상" + i));
        for (int i = 0; i < 20; i++) {
            mvc.perform(post("/api/v1/reports").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                    .content(report("MEMBER", targets.get(i).getId(), "SPAM", null))).andExpect(status().isCreated());
        }
        mvc.perform(post("/api/v1/reports").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                        .content(report("MEMBER", targets.get(20).getId(), "SPAM", null)))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("REPORT_TOO_MANY"));

        // 동시에 같은 신고 8번: 1건만 생기고 나머지는 409
        var r = member("한지민");
        var t = member("오세훈");
        var pool = Executors.newFixedThreadPool(8);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<Integer>>();
        for (int i = 0; i < 8; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/v1/reports").with(as(r)).contentType(MediaType.APPLICATION_JSON)
                        .content(report("MEMBER", t.getId(), "ABUSE", null))).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        int created = 0, conflict = 0;
        for (var f : futures) {
            int s = f.get(30, TimeUnit.SECONDS);
            if (s == 201) created++; else if (s == 409) conflict++;
        }
        pool.shutdown();
        assertEquals(1, created);
        assertEquals(7, conflict);
        assertEquals(1, jdbc.queryForObject("select count(*) from report where reporter_id=?", Integer.class, r.getId()));
    }

    @Test
    void blockedPairCannotBecomeFriendsWithACode() throws Exception {
        var a = member("차단코드A");
        var b = member("차단코드B");
        var res = mvc.perform(post("/api/v1/referrals").with(as(b))).andExpect(status().isOk()).andReturn();
        String code = com.jayway.jsonpath.JsonPath.read(res.getResponse().getContentAsString(), "$.data.code");
        mvc.perform(put("/api/v1/blocks/" + a.getId()).with(as(b))).andExpect(status().isNoContent());

        // 차단당한 a가 b의 코드를 등록해도 거절. 코드와 a의 등록 기회는 쓰이지 않는다
        mvc.perform(post("/api/v1/referrals/redeem").param("code", code).with(as(a)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFERRAL_UNLINKED_PAIR"));
        assertEquals(0, jdbc.queryForObject("select count(*) from referral_code where used_by_id=?", Integer.class, a.getId()));
    }
}
