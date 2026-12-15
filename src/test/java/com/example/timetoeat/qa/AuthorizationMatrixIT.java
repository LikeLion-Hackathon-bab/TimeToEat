package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.invitation.application.port.in.command.SendInvitationCommand;
import com.example.timetoeat.domain.invitation.application.port.in.usecase.InvitationUseCase;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.auth.jwt.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * 권한 표(IDOR 고정). 주인 것(글·댓글·공고·초대·알림·문의·쿠폰·메뉴 추천·태그)을
 * 남·차단당한 사람·탈퇴한 사람·정지된 사람이 진짜 access 토큰으로 부르면 모두 막혀야 하고(2xx 금지, 400 도 금지:
 * 400 이면 요청 모양이 틀려 시험이 헛도는 것), 데이터도 그대로여야 한다.
 * 같은 요청을 허락된 사람이 새 데이터에 보내면 2xx 가 나는지도 본다(경로·본문이 맞다는 확인).
 * 관리자 API 는 일반 회원이 부르면 403.
 */
class AuthorizationMatrixIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired ArticleRepository articles;
    @Autowired InvitationUseCase invitations;
    @Autowired CouponCommandService coupons;
    @Autowired DataSource dataSource;

    private static volatile boolean couponSchemaReady;

    /** 사람마다 막힌 것으로 보는 응답. 남·차단은 403(권한) 또는 404(없는 것처럼), 탈퇴는 401, 정지는 403. */
    private static final Set<Integer> NOT_YOURS = Set.of(403, 404);

    @BeforeEach
    void couponSchema() {
        if (couponSchemaReady) return;
        var p = new ResourceDatabasePopulator(new FileSystemResource("db/coupon_redemption.sql"));
        p.setContinueOnError(true);
        p.execute(dataSource);
        couponSchemaReady = true;
    }

    /** 주인(owner)과 친구(friend)가 가진 것 한 벌 */
    private record Fx(MemberEntity owner, MemberEntity friend, long article, long ownerComment, long friendComment,
                      long post, long invitation, long notification, long inquiry, long coupon, long reco, long tag) {}

    private Fx fixture() {
        String s = UUID.randomUUID().toString().substring(0, 6);
        MemberEntity owner = onboarded(member("주인" + s));
        MemberEntity friend = onboarded(member("친구" + s));
        befriend(owner, friend);
        long article = articles.save(Article.builder().author(owner)
                .imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();
        long ownerComment = comment(article, owner, "내 댓글");
        long friendComment = comment(article, friend, "친구 댓글");
        long post = openPost(owner, 4).getId();
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", post, friend.getId()); // 마감은 참여자가 있어야 된다
        invitations.sendInvitation(new MemberId(owner.getId()), new SendInvitationCommand(new MemberId(friend.getId()), "밥"));
        long invitation = jdbc.queryForObject("select max(id) from invitation where inviter_id=?", Long.class, owner.getId());
        jdbc.update("insert into notification (receiver_id, category, type, title, body, is_read, dedup_key, created_at, updated_at) "
                + "values (?, 'ALARM', 'POST_LIKED', '제목', '본문', 0, ?, now(6), now(6))", owner.getId(), "mx-" + UUID.randomUUID());
        long notification = jdbc.queryForObject("select max(id) from notification where receiver_id=?", Long.class, owner.getId());
        jdbc.update("insert into inquiry (member_id, category, title, content, reply_email, status, created_at, updated_at) "
                + "values (?, 'BUG', '문의', '사진이 안 올라가요 도와주세요', 'owner@qa.test', 'RECEIVED', now(6), now(6))", owner.getId());
        long inquiry = jdbc.queryForObject("select max(id) from inquiry where member_id=?", Long.class, owner.getId());
        long coupon = coupons.issueRewardCoupon(owner.getId(), "WEEK").getCouponId();
        jdbc.update("insert into menu_recommendation (member_id, request_hash, recent_mode, items_json, excluded_codes_json, "
                + "created_at, updated_at) values (?, 'h', 'EXCLUDE', "
                + "'[{\"code\":\"A1\",\"label\":\"비빔밥\",\"score\":0.9,\"reasons\":[],\"rank\":1}]', '[]', now(6), now(6))", owner.getId());
        long reco = jdbc.queryForObject("select max(id) from menu_recommendation where member_id=?", Long.class, owner.getId());
        // 주인의 글에 친구가 태그됨(수락·거절은 친구만, 태그 지우기는 글쓴이·태그된 사람만)
        jdbc.update("insert into article_tag (tagged_member_id, article_id, status) values (?, ?, 'PENDING')", friend.getId(), article);
        long tag = jdbc.queryForObject("select id from article_tag where article_id=? and tagged_member_id=?",
                Long.class, article, friend.getId());
        return new Fx(owner, friend, article, ownerComment, friendComment, post, invitation, notification, inquiry, coupon, reco, tag);
    }

    private long comment(long article, MemberEntity author, String text) {
        jdbc.update("insert into article_comment (article_id, author_id, content, created_at, updated_at) values (?, ?, ?, now(6), now(6))",
                article, author.getId(), text);
        return jdbc.queryForObject("select max(id) from article_comment where author_id=?", Long.class, author.getId());
    }

    private enum Who { OWNER, FRIEND }

    /** 표 한 줄. allowed 는 이 요청을 해도 되는 사람(확인용). */
    private record Row(String name, HttpMethod method, String path, String body, Who allowed) {}

    private List<Row> rows(Fx f) {
        long postVersion = jdbc.queryForObject("select version from post where id=?", Long.class, f.post());
        List<Row> r = new ArrayList<>();
        // 글·댓글
        r.add(new Row("글 공개 범위", HttpMethod.PATCH, "/api/v1/articles/" + f.article() + "/visibility", "{\"visibility\":\"PRIVATE\"}", Who.OWNER));
        r.add(new Row("글 지우기", HttpMethod.DELETE, "/api/v1/articles/" + f.article(), null, Who.OWNER));
        r.add(new Row("남의 댓글 고치기", HttpMethod.PATCH, "/api/v1/articles/" + f.article() + "/comments/" + f.ownerComment(), "{\"content\":\"바꿈\"}", Who.OWNER));
        r.add(new Row("남의 댓글 지우기", HttpMethod.DELETE, "/api/v1/articles/comments/" + f.friendComment(), null, Who.FRIEND));
        r.add(new Row("친구 글 보기", HttpMethod.GET, "/api/v1/articles/" + f.article(), null, Who.FRIEND));
        r.add(new Row("친구 글 댓글 보기", HttpMethod.GET, "/api/v1/articles/" + f.article() + "/comments", null, Who.FRIEND));
        r.add(new Row("친구 글에 댓글", HttpMethod.POST, "/api/v1/articles/" + f.article() + "/comments", "{\"content\":\"안녕\"}", Who.FRIEND));
        r.add(new Row("친구 글 좋아요", HttpMethod.PUT, "/api/v1/articles/" + f.article() + "/like", null, Who.FRIEND));
        // 태그
        r.add(new Row("남의 태그 수락", HttpMethod.POST, "/api/v1/article-tags/" + f.tag() + "/accept", null, Who.FRIEND));
        r.add(new Row("남의 태그 거절", HttpMethod.POST, "/api/v1/article-tags/" + f.tag() + "/reject", null, Who.FRIEND));
        r.add(new Row("남의 태그 지우기", HttpMethod.DELETE, "/api/v1/article-tags/" + f.tag(), null, Who.OWNER));
        // 공고
        r.add(new Row("공고 고치기", HttpMethod.PATCH, "/api/v1/posts/" + f.post(), "{\"message\":\"바꿈\",\"version\":" + postVersion + "}", Who.OWNER));
        r.add(new Row("공고 마감", HttpMethod.POST, "/api/v1/posts/" + f.post() + "/close", null, Who.OWNER));
        r.add(new Row("공고 취소", HttpMethod.POST, "/api/v1/posts/" + f.post() + "/cancel", null, Who.OWNER));
        r.add(new Row("공고 지우기", HttpMethod.DELETE, "/api/v1/posts/" + f.post(), null, Who.OWNER));
        r.add(new Row("승인 신청 목록", HttpMethod.GET, "/api/v1/posts/" + f.post() + "/requests", null, Who.OWNER));
        // 초대(주인 → 친구)
        r.add(new Row("초대 보기", HttpMethod.GET, "/api/v1/invitations/" + f.invitation(), null, Who.FRIEND));
        r.add(new Row("남이 받은 초대 수락", HttpMethod.POST, "/api/v1/invitations/" + f.invitation() + "/accept", null, Who.FRIEND));
        r.add(new Row("남이 받은 초대 거절", HttpMethod.POST, "/api/v1/invitations/" + f.invitation() + "/reject", null, Who.FRIEND));
        r.add(new Row("남이 보낸 초대 취소", HttpMethod.POST, "/api/v1/invitations/" + f.invitation() + "/cancel", null, Who.OWNER));
        // 알림·문의
        r.add(new Row("남의 알림 읽음", HttpMethod.PATCH, "/api/v1/notifications/" + f.notification() + "/read", null, Who.OWNER));
        r.add(new Row("남의 알림 지우기", HttpMethod.DELETE, "/api/v1/notifications/" + f.notification(), null, Who.OWNER));
        r.add(new Row("남의 문의 보기", HttpMethod.GET, "/api/v1/inquiries/" + f.inquiry(), null, Who.OWNER));
        // 쿠폰
        r.add(new Row("남의 쿠폰 사용 코드 받기", HttpMethod.POST, "/api/v1/coupons/" + f.coupon() + "/redemptions", null, Who.OWNER));
        r.add(new Row("남의 쿠폰 사용 코드 보기", HttpMethod.GET, "/api/v1/coupons/" + f.coupon() + "/redemptions/current", null, Who.OWNER));
        // 메뉴 추천 기록
        r.add(new Row("남의 추천 보기", HttpMethod.GET, "/api/v1/recommendations/" + f.reco(), null, Who.OWNER));
        r.add(new Row("남의 추천 고르기", HttpMethod.POST, "/api/v1/recommendations/" + f.reco() + "/selection", "{\"code\":\"A1\"}", Who.OWNER));
        r.add(new Row("남의 추천 의견", HttpMethod.POST, "/api/v1/recommendations/" + f.reco() + "/feedback", "{\"type\":\"GOOD\"}", Who.OWNER));
        return r;
    }

    private MockHttpServletRequestBuilder call(Row row, String token) {
        var b = request(row.method(), row.path()).header("Authorization", "Bearer " + token);
        if (row.body() != null) b.contentType(MediaType.APPLICATION_JSON).content(row.body());
        return b;
    }

    private String token(MemberEntity m) {
        return jwtService.issueForMember(m.getId()).getAccessToken();
    }

    /** 데이터가 그대로인지 볼 값들 */
    private Map<String, Object> snapshot(Fx f) {
        return Map.ofEntries(
                Map.entry("article", jdbc.queryForList("select visibility, hidden_at from article where id=?", f.article()).toString()),
                Map.entry("comments", jdbc.queryForList("select id, content, deleted_at from article_comment where article_id=? order by id", f.article()).toString()),
                Map.entry("likes", jdbc.queryForObject("select count(*) from article_like where article_id=?", Integer.class, f.article())),
                Map.entry("tag", jdbc.queryForMap("select status from article_tag where id=?", f.tag()).toString()),
                Map.entry("post", jdbc.queryForMap("select status, message, version from post where id=?", f.post()).toString()),
                Map.entry("invitation", jdbc.queryForMap("select status from invitation where id=?", f.invitation()).toString()),
                Map.entry("notification", jdbc.queryForList("select is_read from notification where id=?", f.notification()).toString()),
                Map.entry("redemptions", jdbc.queryForObject("select count(*) from coupon_redemption where coupon_id=?", Integer.class, f.coupon())),
                Map.entry("reco", jdbc.queryForMap("select selected_code from menu_recommendation where id=?", f.reco()).toString()),
                Map.entry("feedback", jdbc.queryForObject("select count(*) from menu_recommendation_feedback where recommendation_id=?", Integer.class, f.reco())));
    }

    @Test
    void 남_차단된_사람_탈퇴한_사람_정지된_사람은_주인_것을_못_건드린다() throws Exception {
        Fx f = fixture();
        MemberEntity stranger = onboarded(member("남"));
        MemberEntity blocked = onboarded(member("차단됨"));
        befriend(f.owner(), blocked);
        jdbc.update("insert into article_tag (tagged_member_id, article_id) values (?, ?)", blocked.getId(), f.article());
        MemberEntity withdrawn = onboarded(member("탈퇴"));
        MemberEntity suspended = onboarded(member("정지"));
        befriend(f.owner(), withdrawn);
        befriend(f.owner(), suspended);
        record Actor(String name, String token, Set<Integer> denied) {}
        List<Actor> actors = List.of(
                new Actor("남", token(stranger), NOT_YOURS),
                new Actor("차단된 사람", token(blocked), NOT_YOURS),
                new Actor("탈퇴한 사람", token(withdrawn), Set.of(401)),
                new Actor("정지된 사람", token(suspended), Set.of(403)));
        // 주인이 차단하고, 두 사람은 토큰을 받은 뒤에 탈퇴·정지된다(살아 있는 토큰으로 부르는 경우)
        mvcAs(token(f.owner()), HttpMethod.PUT, "/api/v1/blocks/" + blocked.getId(), 204);
        jdbc.update("update member set status='WITHDRAWN' where id=?", withdrawn.getId());
        jdbc.update("update member set status='SUSPENDED' where id=?", suspended.getId());

        Map<String, Object> before = snapshot(f);
        List<String> leaks = new ArrayList<>();
        for (Actor actor : actors) {
            for (Row row : rows(f)) {
                int s = mvc.perform(call(row, actor.token())).andReturn().getResponse().getStatus();
                if (!actor.denied().contains(s)) leaks.add(actor.name() + " / " + row.name() + " " + row.method() + " " + row.path() + " -> " + s);
            }
        }
        assertEquals(List.of(), leaks, "막혀야 하는데 열린 요청");
        assertEquals(before, snapshot(f), "막힌 요청이 데이터를 바꿨다");
    }

    @Test
    void 허락된_사람은_같은_요청이_된다() throws Exception {
        // 줄마다 새 데이터: 앞 줄(지우기·마감)이 뒤 줄 결과를 바꾸지 않게
        List<String> wrong = new ArrayList<>();
        int n = rows(fixture()).size();
        for (int i = 0; i < n; i++) {
            Fx f = fixture();
            Row row = rows(f).get(i);
            MemberEntity who = row.allowed() == Who.OWNER ? f.owner() : f.friend();
            // 참여자가 있는 공고는 지울 수 없고(409) 마감만 된다. 지우기 확인은 참여자를 뺀 공고로 한다
            if (row.name().equals("공고 지우기")) jdbc.update("delete from participation where post_id=?", f.post());
            int s = mvc.perform(call(row, token(who))).andReturn().getResponse().getStatus();
            if (s / 100 != 2) wrong.add(row.name() + " " + row.method() + " " + row.path() + " -> " + s);
        }
        assertEquals(List.of(), wrong, "허락된 사람인데 실패한 요청(시험 경로·본문 확인)");
    }

    @Test
    void 차단된_사람은_차단한_사람의_공고_참여와_프로필도_막힌다() throws Exception {
        Fx f = fixture();
        MemberEntity blocked = onboarded(member("차단됨"));
        MemberEntity stranger = onboarded(member("남"));
        mvcAs(token(f.owner()), HttpMethod.PUT, "/api/v1/blocks/" + blocked.getId(), 204);
        String b = token(blocked);
        mvcAs(b, HttpMethod.POST, "/api/v1/participate/" + f.post(), 404);
        mvcAs(b, HttpMethod.GET, "/api/v1/posts/" + f.post(), 404);
        mvcAs(b, HttpMethod.GET, "/api/v1/members/" + f.owner().getId() + "/profile", 404);
        mvcAs(b, HttpMethod.GET, "/api/v1/members/" + f.owner().getId() + "/profile/detail", 404);
        assertEquals(1, participationRows(f.post()), "차단된 사람이 참여됐다");
        // 차단과 상관없는 남은 같은 공고에 참여할 수 있다(위 404 가 경로 오류가 아님을 확인)
        mvcAs(token(stranger), HttpMethod.POST, "/api/v1/participate/" + f.post(), 200);
    }

    @Test
    void 남에게_보이는_응답에는_이메일_카카오_번호가_없다() throws Exception {
        Fx f = fixture();
        String email = f.owner().getEmail();
        String local = email.substring(0, email.indexOf('@'));
        jdbc.update("update member set bio='안녕' where id=?", f.owner().getId());
        String viewer = token(f.friend());
        List<String> paths = List.of(
                "/api/v1/members/" + f.owner().getId() + "/profile",
                "/api/v1/members/" + f.owner().getId() + "/profile/detail",
                "/api/v1/members/" + f.owner().getId() + "/articles",
                "/api/v1/members/search?q={q}",
                "/api/v1/friends/suggestions",
                "/api/v1/friends/relation/" + f.owner().getId(),
                "/api/v1/friends/me/meals",
                "/api/v1/articles/home",
                "/api/v1/articles/" + f.article(),
                "/api/v1/articles/" + f.article() + "/comments",
                "/api/v1/articles/" + f.article() + "/tags",
                "/api/v1/posts",
                "/api/v1/posts/" + f.post(),
                "/api/v1/invitations",
                "/api/v1/invitations/" + f.invitation());
        List<String> leaks = new ArrayList<>();
        for (String path : paths) {
            var res = mvc.perform(request(HttpMethod.GET, path, f.owner().getUsername()).header("Authorization", "Bearer " + viewer))
                    .andReturn().getResponse();
            String body = res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            if (res.getStatus() / 100 != 2) leaks.add(path + " -> " + res.getStatus() + " (응답을 못 받음)");
            for (String bad : List.of(local, "\"email\"", "replyEmail", "providerId", "kakaoId", "\"sv\"", "sessionVersion"))
                if (body.contains(bad)) leaks.add(path + " 에 " + bad);
        }
        assertEquals(List.of(), leaks, "남에게 필요 이상 정보를 보임");
    }

    @Test
    void 일반_회원은_관리자_API_를_못_쓴다() throws Exception {
        Fx f = fixture();
        String t = token(f.friend());
        mvcAs(t, HttpMethod.GET, "/api/v1/admin/reports", 403);
        mvcAs(t, HttpMethod.GET, "/api/v1/admin/audit-logs", 403);
        // 사장님 웹 운영자 API(#805)
        mvcAs(t, HttpMethod.GET, "/api/v1/admin/owner-applications", 403);
        mvcAs(t, HttpMethod.POST, "/api/v1/admin/owner-applications/1/decision", 403);
        mvcAs(t, HttpMethod.GET, "/api/v1/admin/owner-applications/1/certificate", 403);
        mvcAs(t, HttpMethod.GET, "/api/v1/admin/owner-news", 403);
        mvcAs(t, HttpMethod.POST, "/api/v1/admin/owner-news/1/hide", 403);
        mvcAs(t, HttpMethod.POST, "/api/v1/admin/merchants/1/suspend", 403);
        mvcAs(t, HttpMethod.POST, "/api/v1/admin/merchants/1/activate", 403);
        // 승인된 가게가 없는 회원은 사장님 소식·가게 API 를 못 쓴다
        mvcAs(t, HttpMethod.GET, "/api/v1/owner/news", 403);
        mvcAs(t, HttpMethod.GET, "/api/v1/admin/suspension-appeals", 403);
        var d = request(HttpMethod.POST, "/api/v1/admin/suspension-appeals/1/decision")
                .header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content("{\"accept\":true}");
        assertEquals(403, mvc.perform(d).andReturn().getResponse().getStatus());
        var b = request(HttpMethod.PATCH, "/api/v1/admin/members/" + f.owner().getId() + "/status")
                .header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"SUSPENDED\",\"reason\":\"x\"}");
        assertEquals(403, mvc.perform(b).andReturn().getResponse().getStatus());
        assertEquals("ACTIVE", jdbc.queryForObject("select status from member where id=?", String.class, f.owner().getId()));
    }

    private void mvcAs(String token, HttpMethod m, String path, int expected) throws Exception {
        int s = mvc.perform(request(m, path).header("Authorization", "Bearer " + token)).andReturn().getResponse().getStatus();
        assertEquals(expected, s, m + " " + path);
    }
}
