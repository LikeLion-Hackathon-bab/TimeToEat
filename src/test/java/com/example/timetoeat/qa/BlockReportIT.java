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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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

    private long postIdOf(MemberEntity owner, boolean approval) {
        var p = openPost(owner, 4);
        if (approval) jdbc.update("update post set approval_required=1 where id=?", p.getId());
        return p.getId();
    }

    private void joined(long postId, MemberEntity m) {
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", postId, m.getId());
    }

    /** SA-1: 차단(어느 쪽이든)이면 공고 목록·상세·참여·승인 신청·빈자리 알림·프로필에서 서로 없는 사람이 된다. */
    @Test
    void blockHidesPostsAndProfilesBothWays() throws Exception {
        var a = onboarded(member("공고차단A"));
        var b = onboarded(member("공고차단B"));
        var c = onboarded(member("공고구경C"));
        long bPost = postIdOf(b, false);
        long bApproval = postIdOf(b, true);
        long aPost = postIdOf(a, false);
        mvc.perform(put("/api/v1/blocks/" + b.getId()).with(as(a))).andExpect(status().isNoContent());

        // 목록: 서로의 공고가 빠진다. 관계없는 c 에게는 둘 다 보인다
        mvc.perform(get("/api/v1/posts").with(as(a))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].postId", not(hasItem((int) bPost))))
                .andExpect(jsonPath("$.data[*].postId", not(hasItem((int) bApproval))))
                .andExpect(jsonPath("$.data[*].postId", hasItem((int) aPost)));
        mvc.perform(get("/api/v1/posts").param("includeFull", "true").with(as(b)))
                .andExpect(jsonPath("$.data[*].postId", not(hasItem((int) aPost))));
        mvc.perform(get("/api/v1/posts").with(as(c)))
                .andExpect(jsonPath("$.data[*].postId", hasItems((int) aPost, (int) bPost)));

        // 상세·참여·승인 신청·빈자리 알림: 없는 공고(404). 신청 행·참여 행은 생기지 않는다
        mvc.perform(get("/api/v1/posts/" + bPost).with(as(a))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/posts/" + aPost).with(as(b))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/participate/" + bPost).with(as(a))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/participate/" + aPost).with(as(b))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/participate/" + bApproval).with(as(a))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/subscribe/" + bPost).with(as(a))).andExpect(status().isNotFound());
        assertEquals(0, participationRows(bPost) + participationRows(aPost));
        assertEquals(0, jdbc.queryForObject("select count(*) from participation_request where post_id=?", Integer.class, bApproval));
        mvc.perform(get("/api/v1/posts/" + bPost).with(as(c))).andExpect(status().isOk());

        // 프로필 기본·상세: 없는 회원(404). c 는 그대로 본다
        for (String path : new String[]{"/profile", "/profile/detail"}) {
            mvc.perform(get("/api/v1/members/" + b.getId() + path).with(as(a))).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("MEMBER_NOT_FOUND"));
            mvc.perform(get("/api/v1/members/" + a.getId() + path).with(as(b))).andExpect(status().isNotFound());
            mvc.perform(get("/api/v1/members/" + b.getId() + path).with(as(c))).andExpect(status().isOk());
        }

        // 해제하면 다시 보인다
        mvc.perform(delete("/api/v1/blocks/" + b.getId()).with(as(a))).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/posts/" + bPost).with(as(a))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/members/" + b.getId() + "/profile").with(as(a))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/posts").with(as(a))).andExpect(jsonPath("$.data[*].postId", hasItem((int) bPost)));
    }

    /** 참여자와 차단 관계면 같은 대기실에 넣지 않는다(409). 이미 함께 참여 중인 공고는 그대로 보인다. */
    @Test
    void blockAgainstParticipantStopsJoinButKeepsExistingMembers() throws Exception {
        var owner = member("공고주인");
        var x = member("먼저참여X");
        var y = member("차단한Y");
        long p = postIdOf(owner, false);
        joined(p, x);
        mvc.perform(put("/api/v1/blocks/" + x.getId()).with(as(y))).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/participate/" + p).with(as(y))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("참여할 수 없는 공고입니다."));
        assertEquals(1, participationRows(p));

        // 이미 참여 중인 x 가 공고 주인을 차단해도 그 공고 상세는 계속 보인다(나가기로 정리)
        mvc.perform(put("/api/v1/blocks/" + owner.getId()).with(as(x))).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/posts/" + p).with(as(x))).andExpect(status().isOk());
    }

    /** 승인제: 신청 뒤 차단하면 신청 목록에서 빠지고 승인할 수 없다(404). */
    @Test
    void blockAfterJoinRequestHidesAndStopsApproval() throws Exception {
        var owner = member("승인주인");
        var r = member("신청자");
        long p = postIdOf(owner, true);
        mvc.perform(post("/api/v1/participate/" + p).with(as(r))).andExpect(status().is2xxSuccessful());
        long req = jdbc.queryForObject("select id from participation_request where post_id=? and member_id=?", Long.class, p, r.getId());
        mvc.perform(put("/api/v1/blocks/" + owner.getId()).with(as(r))).andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/posts/" + p + "/requests").with(as(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
        mvc.perform(post("/api/v1/posts/" + p + "/requests/" + req + "/approve").with(as(owner)))
                .andExpect(status().isNotFound());
        assertEquals(0, participationRows(p));
        assertEquals("PENDING", jdbc.queryForObject("select status from participation_request where id=?", String.class, req));
    }

    /** 차단 전에 켠 빈자리 알림: 차단 뒤에는 그 공고의 빈자리 알림이 가지 않는다(관계없는 구독자에게는 간다). */
    @Test
    void blockStopsSeatAlertsFromEarlierSubscription() throws Exception {
        var owner = onboarded(member("빈자리주인"));
        var leaver = member("나갈사람");
        var blocker = onboarded(member("구독후차단"));
        var other = onboarded(member("그냥구독"));
        long p = postIdOf(owner, false);
        joined(p, leaver);
        mvc.perform(post("/api/v1/subscribe/" + p).with(as(blocker))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/subscribe/" + p).with(as(other))).andExpect(status().isOk());
        mvc.perform(put("/api/v1/blocks/" + owner.getId()).with(as(blocker))).andExpect(status().isNoContent());

        mvc.perform(delete("/api/v1/participate/" + p).with(as(leaver))).andExpect(status().isNoContent());
        String count = "select count(*) from notification where receiver_id=? and type='SEAT_OPENED'";
        for (int i = 0; i < 50 && jdbc.queryForObject(count, Integer.class, other.getId()) < 1; i++) Thread.sleep(100);
        assertEquals(1, jdbc.queryForObject(count, Integer.class, other.getId()));
        Thread.sleep(300);
        assertEquals(0, jdbc.queryForObject(count, Integer.class, blocker.getId()));
    }
}
