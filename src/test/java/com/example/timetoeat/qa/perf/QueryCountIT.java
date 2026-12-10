package com.example.timetoeat.qa.perf;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 화면별 GET API 의 SQL 개수를 데이터 양(친구·글·댓글·공고·초대·알림·쿠폰·연속 인증 7 vs 14)으로 비교한다.
 * 데이터가 늘 때 SQL 수가 늘면 반복문 안 조회(N+1)다. 새 조회 API 를 만들면 목록에 넣는다.
 * hibernate.default_batch_fetch_size 는 켜지 않는다. 켜면(예: 100) 7·14건이 한 묶음 안에 들어가 N+1 이 SQL 수로 드러나지 않는다
 * (가맹점 승인 내역 N+1 을 고치기 전 코드로 돌려 보니 11→18 이 5→5 로 보였다). 지금 목록은 모두 묶음 조회라 켜도 줄어드는 SQL 이 없었다.
 */
@AutoConfigureMockMvc
@Import(StatementCounter.Config.class)
class QueryCountIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    record World(int n, long me, List<Long> friends, long article, long post, long friendPost, long group) {}

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long id() { return jdbc.queryForObject("select last_insert_id()", Long.class); }
    private Timestamp now() { return Timestamp.valueOf(LocalDateTime.now()); }

    private long newMember(String name) {
        return member(name).getId();
    }

    private World seed(int n) {
        long me = newMember("나" + n);
        List<Long> friends = new ArrayList<>();
        for (int i = 0; i < n; i++) { long f = newMember("친구" + n + "_" + i); friends.add(f); befriend(members.findById(me).orElseThrow(), members.findById(f).orElseThrow()); }
        long myArticle = 0;
        List<Long> authors = new ArrayList<>(friends); authors.add(me);
        for (long a : authors) {
            for (int k = 0; k < 2; k++) {
                jdbc.update("insert into article(author_id,image_url,meal_date,meal_time,like_count,comment_count,created_at,updated_at,version,restaurant_label) values (?,?,?,?,?,?,?,?,0,?)",
                        a, "https://cdn.example.invalid/" + UUID.randomUUID() + ".png", LocalDate.now(), "12:00:00", friends.size(), 2, now(), now(), "식당");
                long art = id();
                if (a == me) myArticle = art;
                for (long l : friends) jdbc.update("insert ignore into article_like(article_id,member_id) values (?,?)", art, l);
                jdbc.update("insert ignore into article_tag(article_id,tagged_member_id) values (?,?)", art, a == me ? friends.get(0) : me);
                for (long c : friends.subList(0, Math.min(3, friends.size()))) {
                    jdbc.update("insert into article_comment(article_id,author_id,content,created_at,updated_at) values (?,?,?,?,?)", art, c, "맛있겠다", now(), now());
                    long root = id();
                    jdbc.update("insert into article_comment(article_id,author_id,parent_id,content,created_at,updated_at) values (?,?,?,?,?,?)", art, a, root, "고마워", now(), now());
                }
                jdbc.update("insert into meal_log(article_id,member_id,code,label,confidence,ts_utc,created_at,updated_at) values (?,?,?,?,?,?,?,?)", art, a, "01010101", "비빔밥", 0.9, now(), now(), now());
            }
        }
        // 연속 인증: 오늘부터 n일 연속(챌린지 연속 일수가 데이터 양과 함께 늘게)
        for (int d = 1; d <= n + 3; d++) {
            Timestamp at = Timestamp.valueOf(LocalDateTime.now().minusDays(d));
            jdbc.update("insert into article(author_id,image_url,meal_date,meal_time,like_count,comment_count,created_at,updated_at,version) values (?,?,?,?,0,0,?,?,0)",
                    me, "https://cdn.example.invalid/" + UUID.randomUUID() + ".png", LocalDate.now().minusDays(d), "12:00:00", at, at);
        }
        long myPost = 0, friendPost = 0;
        for (long a : authors) {
            jdbc.update("insert into post(member_id,status,location,message,meeting_at,expired_at,created_at,target_count,version) values (?,?,?,?,?,?,?,?,0)",
                    a, "OPEN", "강남역", "점심", Timestamp.valueOf(LocalDateTime.now().plusDays(1)), Timestamp.valueOf(LocalDateTime.now().plusHours(3)), now(), 4);
            long p = id();
            if (a == me) myPost = p; else friendPost = p;
            for (long f : friends.subList(0, Math.min(2, friends.size()))) if (f != a) jdbc.update("insert into participation(post_id,member_id) values (?,?)", p, f);
            if (a != me) jdbc.update("insert into participation(post_id,member_id) values (?,?)", p, me);
        }
        for (long f : friends) {
            jdbc.update("insert into invitation(inviter_id,invitee_id,status,message,created_at) values (?,?,?,?,?)", f, me, "PENDING", "밥", now());
            jdbc.update("insert into invitation(inviter_id,invitee_id,status,message,created_at) values (?,?,?,?,?)", me, f, "APPROVED", "밥", now());
            long inv = id();
            jdbc.update("insert into confirmed_invitation_meeting(invitation_id,meeting_at,location,restaurant) values (?,?,?,?)", inv, Timestamp.valueOf(LocalDateTime.now().plusDays(1)), "강남", "{}");
            for (int k = 0; k < 2; k++)
                jdbc.update("insert into notification(receiver_id,category,type,title,body,is_read,created_at,updated_at) values (?,?,?,?,?,?,?,?)", me, "ALARM", "POST_LIKED", "좋아요", "좋아요를 눌렀어요", false, now(), now());
            jdbc.update("insert into member_coupon(member_id,type,shop_name,title,condition_text,expires_at,created_at,updated_at) values (?,?,?,?,?,?,?,?)", me, "DISCOUNT", "가게", "천원", "만원 이상", LocalDate.now().plusDays(7), now(), now());
        }
        // 그룹 밥약: 내가 보낸 그룹 n개, 친구가 보내 내가 수락한 그룹 n개(친구 2명 수락, 결과 있음). 그리고 결과 전 대기실 그룹 n개.
        // 약속 목록·요약·대기실 목록이 그룹마다 쿼리를 더 쓰는지 본다(Q-2)
        long group = 0;
        for (int i = 0; i < n; i++) {
            long other = friends.get(i), third = friends.get((i + 1) % n);
            group = groupMeeting(me, List.of(other, third), true);
            groupMeeting(other, List.of(me, third), true);
            groupMeeting(i % 2 == 0 ? me : other, i % 2 == 0 ? List.of(other) : List.of(me), false);
        }
        // 받은 친구 요청: 모르는 회원 n명이 나에게 요청. 각자 내 친구 한 명과 친구라 함께 아는 친구가 1명(요청함·검색·추천 N+1 확인)
        for (int i = 0; i < n; i++) {
            var s = onboarded(member("요청자" + n + "_" + i));
            befriend(members.findById(friends.get(i)).orElseThrow(), s);
            jdbc.update("insert into friend_request (requester_id, receiver_id, status, pending_key, created_at) values (?, ?, 'PENDING', ?, now())",
                    s.getId(), me, Math.min(s.getId(), me) + ":" + Math.max(s.getId(), me));
        }
        // 목록 GET 용(PA-5): 차단·신고·문의·추천 기록·내 글 태그·참가 신청·추천 코드 가입자를 n건씩
        for (int i = 0; i < n; i++) {
            long stranger = newMember("차단" + n + "_" + i);
            jdbc.update("insert into member_block(blocker_id, blocked_id, created_at) values (?,?,?)", me, stranger, now());
            long f = friends.get(i);
            jdbc.update("insert into report(reporter_id,target_type,target_id,target_member_id,reason,status,version,created_at,updated_at) values (?,?,?,?,?,?,0,?,?)",
                    me, "MEMBER", f, f, "SPAM", "RECEIVED", now(), now());
            jdbc.update("insert into inquiry(member_id,category,title,content,status,created_at,updated_at) values (?,?,?,?,?,?,?)",
                    me, "BUG", "문의" + i, "내용", "RECEIVED", now(), now());
            jdbc.update("insert into menu_recommendation(member_id,request_hash,recent_mode,items_json,excluded_codes_json,created_at,updated_at) values (?,?,?,?,?,?,?)",
                    me, "h" + n + "_" + i, "EXCLUDE", "[{\"code\":\"01010101\",\"label\":\"비빔밥\",\"rank\":1}]", "[]", now(), now());
            jdbc.update("insert ignore into article_tag(article_id,tagged_member_id,status) values (?,?,'PENDING')", myArticle, f);
            long applicant = newMember("신청자" + n + "_" + i);
            jdbc.update("insert into participation_request(post_id,member_id,status,created_at) values (?,?,'PENDING',?)", myPost, applicant, now());
            jdbc.update("insert into referral_code(inviter_id,code,expires_at,used_by_id,used_at,reward_status,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                    me, "R" + n + "X" + i + "Y" + me, Timestamp.valueOf(LocalDateTime.now().plusDays(30)), applicant, now(), "PENDING", now(), now());
        }
        return new World(n, me, friends, myArticle, myPost, friendPost, group);
    }

    /** 확정된 그룹 초대. withResult 면 결과(만날 시각·장소)까지 저장된 그룹 밥약, 아니면 결과 전 대기실. */
    private long groupMeeting(long inviter, List<Long> invitees, boolean withResult) {
        jdbc.update("insert into invitation_group(inviter_id, message, status, created_at, expires_at, confirmed_at) values (?,?,?,?,?,?)",
                inviter, "밥", "CONFIRMED", now(), Timestamp.valueOf(LocalDateTime.now().plusHours(3)), now());
        long g = id();
        for (long who : invitees) {
            jdbc.update("insert into invitation(inviter_id,invitee_id,status,message,created_at,expires_at) values (?,?,?,?,?,?)",
                    inviter, who, "APPROVED", "밥", now(), Timestamp.valueOf(LocalDateTime.now().plusHours(3)));
            jdbc.update("insert into invitation_group_member(invitation_id, group_id) values (?, ?)", id(), g);
        }
        if (withResult)
            jdbc.update("insert into confirmed_invitation_group_meeting(group_id, meeting_at, location, restaurant) values (?,?,?,?)",
                    g, Timestamp.valueOf(LocalDateTime.now().plusDays(2)), "강남", "{}");
        return g;
    }

    record Ep(String name, Function<World, String> url) {}

    @Test
    void sqlCountDoesNotGrowWithData() throws Exception {
        List<Ep> eps = List.of(
                new Ep("홈 피드", w -> "/api/v1/articles/home"),
                new Ep("글 상세", w -> "/api/v1/articles/" + w.article()),
                new Ep("댓글", w -> "/api/v1/articles/" + w.article() + "/comments"),
                new Ep("작성자 글", w -> "/api/v1/articles/by-author/" + w.friends().get(0)),
                new Ep("내 글", w -> "/api/v1/members/me/articles"),
                new Ep("친구 글", w -> "/api/v1/members/" + w.friends().get(0) + "/articles"),
                new Ep("내 프로필", w -> "/api/v1/members/me/profile"),
                new Ep("프로필 상세", w -> "/api/v1/members/me/profile/detail"),
                new Ep("친구 프로필", w -> "/api/v1/members/" + w.friends().get(0) + "/profile/detail"),
                new Ep("요약", w -> "/api/v1/members/me/summary"),
                new Ep("친구 식사", w -> "/api/v1/friends/me/meals"),
                new Ep("알림", w -> "/api/v1/notifications"),
                new Ep("안 읽은 알림", w -> "/api/v1/notifications/unread-count"),
                new Ep("공고 목록", w -> "/api/v1/posts"),
                new Ep("공고 상세", w -> "/api/v1/posts/" + w.friendPost()),
                new Ep("받은 초대", w -> "/api/v1/invitations"),
                new Ep("수락한 초대", w -> "/api/v1/invitations/accepted"),
                new Ep("약속 목록", w -> "/api/v1/meetings"),
                new Ep("대기실 목록", w -> "/api/v1/meetings/rooms"),
                new Ep("그룹 밥약 상세", w -> "/api/v1/meetings/invitation-groups/" + w.group()),
                new Ep("그룹 대기실 목록", w -> "/api/v1/invitations/groups/rooms"),
                new Ep("보낸 초대", w -> "/api/v1/invitations/sent"),
                new Ep("쿠폰", w -> "/api/v1/coupons/me"),
                new Ep("추천 코드", w -> "/api/v1/referrals/me"),
                new Ep("챌린지", w -> "/api/v1/challenges/me"),
                new Ep("최근 메뉴", w -> "/api/v1/articles/meals/recent"),
                new Ep("취향", w -> "/api/v1/preferences/me"),
                new Ep("식사 상태", w -> "/api/v1/members/me/meal-status"),
                new Ep("받은 친구 요청", w -> "/api/v1/friends/requests"),
                new Ep("보낸 친구 요청", w -> "/api/v1/friends/requests?box=sent"),
                new Ep("친구 요청 수", w -> "/api/v1/friends/requests/count"),
                new Ep("회원 검색", w -> "/api/v1/members/search?q=요청자" + w.n() + "_"),
                new Ep("친구 추천", w -> "/api/v1/friends/suggestions"),
                new Ep("차단 목록", w -> "/api/v1/blocks"),
                new Ep("내 신고", w -> "/api/v1/reports/me"),
                new Ep("내 문의", w -> "/api/v1/inquiries/me"),
                new Ep("추천 기록", w -> "/api/v1/recommendations/me/history"),
                new Ep("내 통계", w -> "/api/v1/members/me/statistics"),
                new Ep("글 태그", w -> "/api/v1/articles/" + w.article() + "/tags"),
                new Ep("참가 신청 목록", w -> "/api/v1/posts/" + w.post() + "/requests"),
                new Ep("추천 현황", w -> "/api/v1/referrals/me/status"));
        World small = seed(7), big = seed(14);
        StringBuilder out = new StringBuilder("endpoint\tstatus\tsql(7)\tsql(14)\n");
        List<String> grows = new ArrayList<>(), failed = new ArrayList<>();
        for (Ep e : eps) {
            int[] c = new int[2]; int st = 0;
            World[] ws = {small, big};
            for (int i = 0; i < 2; i++) {
                StatementCounter.reset();
                st = mvc.perform(get(e.url().apply(ws[i])).with(as(ws[i].me()))).andReturn().getResponse().getStatus();
                c[i] = StatementCounter.count();
                if (i == 1 && System.getenv("QA_SQL_DUMP") != null) System.out.println("SQL " + e.name() + "\n  " + String.join("\n  ", StatementCounter.sqls()));
            }
            out.append(e.name()).append('\t').append(st).append('\t').append(c[0]).append('\t').append(c[1]).append('\n');
            if (c[1] > c[0]) grows.add(e.name() + " " + c[0] + "→" + c[1]);
            if (st != 200) failed.add(e.name() + " " + st); // 오류 응답이면 쿼리 수 비교가 의미 없다
        }
        System.out.println("QUERY-COUNT\n" + out);
        org.junit.jupiter.api.Assertions.assertTrue(failed.isEmpty(), "200 이 아닌 응답: " + failed);
        org.junit.jupiter.api.Assertions.assertTrue(grows.isEmpty(), "데이터가 늘면 SQL 도 늘어남(N+1): " + grows);
    }

    /**
     * 가맹점 승인 내역(GET /merchant/redemptions). 직원 seed 가 따로 필요해 위 목록과 나눴다.
     * 오늘 승인한 쿠폰 n건, 쿠폰 주인은 모두 다른 회원. 쿠폰 주인 이름을 하나씩 읽으면 n 만큼 SQL 이 는다.
     */
    @Test
    void merchantRedemptionHistorySqlCountDoesNotGrowWithApprovals() throws Exception {
        int[] c = new int[2];
        int[] ns = {7, 14};
        for (int i = 0; i < 2; i++) {
            int n = ns[i];
            jdbc.update("insert into merchant(name, created_at, updated_at) values (?, now(6), now(6))", "가맹점" + n);
            long merchant = id();
            long staff = newMember("직원" + n);
            jdbc.update("insert into merchant_staff(merchant_id, member_id, created_at, updated_at) values (?, ?, now(6), now(6))", merchant, staff);
            for (int k = 0; k < n; k++) {
                long owner = newMember("손님" + n + "_" + k);
                jdbc.update("insert into member_coupon(member_id,type,shop_name,title,condition_text,expires_at,used_at,merchant_id,created_at,updated_at) values (?,?,?,?,?,?,?,?,?,?)",
                        owner, "DISCOUNT", "가게", "천원", "만원 이상", LocalDate.now().plusDays(7), now(), merchant, now(), now());
                long coupon = id();
                jdbc.update("insert into coupon_redemption(coupon_id,member_id,code,status,expires_at,approved_at,approved_by_id,merchant_id,created_at,updated_at) values (?,?,?,?,?,?,?,?,?,?)",
                        coupon, owner, String.format("%06d", n * 100 + k), "APPROVED", now(), now(), staff, merchant, now(), now());
            }
            StatementCounter.reset();
            var res = mvc.perform(get("/api/v1/merchant/redemptions").with(as(staff))).andReturn().getResponse();
            c[i] = StatementCounter.count();
            org.junit.jupiter.api.Assertions.assertEquals(200, res.getStatus());
            org.junit.jupiter.api.Assertions.assertTrue(res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("\"count\":" + n), "승인 " + n + "건이 보여야 함");
        }
        System.out.println("QUERY-COUNT 가맹점 승인 내역\t" + c[0] + "\t" + c[1]);
        org.junit.jupiter.api.Assertions.assertEquals(c[0], c[1], "승인 건수가 늘면 SQL 도 늘어남(N+1): " + c[0] + "→" + c[1]);
    }
}
