package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.dto.TokenDto;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.auth.util.CookieUtil;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Date;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 정지 회원 이의 제기(#801): 정지 회원은 이의 제기 토큰으로 이의 제기만, 관리자가 처리, 정지 한 번에 한 번. */
@AutoConfigureMockMvc
class SuspensionAppealIT extends QaIntegrationSupport {
    private static final String APPEAL = "/api/v1/suspension-appeal";
    private static final String HDR = "X-Appeal-Token";

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired JwtProvider jwtProvider;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), m.getRole()));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private MemberEntity admin(String name) {
        var m = member(name);
        jdbc.update("update member set role='ROLE_ADMIN' where id=?", m.getId());
        return members.findById(m.getId()).orElseThrow();
    }

    private void suspend(MemberEntity adm, MemberEntity target, String reason) throws Exception {
        mvc.perform(patch("/api/v1/admin/members/" + target.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"SUSPENDED\",\"reason\":\"" + reason + "\"}")).andExpect(status().isOk());
    }

    /** 정지 회원이 refresh 하면 403 MEMBER_SUSPENDED 와 이의 제기 토큰을 받는다. */
    private String appealToken(TokenDto t) throws Exception {
        var res = mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie(CookieUtil.REFRESH_TOKEN_COOKIE_NAME, t.getRefreshToken())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEMBER_SUSPENDED"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(res, "$.data.appealToken");
        assertNotNull(token);
        return token;
    }

    private String body(String reason) { return "{\"reason\":\"" + reason + "\"}"; }

    private long appealIdOf(MemberEntity m) {
        return jdbc.queryForObject("select max(id) from suspension_appeal where member_id=?", Long.class, m.getId());
    }

    private java.util.Map<String, Object> awaitNotification(MemberEntity receiver, String type) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            var rows = jdbc.queryForList("select title, body, url from notification where receiver_id=? and type=?", receiver.getId(), type);
            if (!rows.isEmpty()) return rows.get(0);
            Thread.sleep(100);
        }
        throw new AssertionError(type + " 알림이 오지 않았다");
    }

    @Test
    void 정지_회원은_이의_제기만_할_수_있고_받아들이면_정지가_풀린다() throws Exception {
        var adm = admin("운영자");
        var m = onboarded(member("이소율"));
        TokenDto tokens = jwtService.issueForMember(m.getId());
        suspend(adm, m, "사기 거래 유도");

        String appeal = appealToken(tokens);
        // 이의 제기 토큰은 다른 API 에서 쓸 수 없다(access 토큰이 아님)
        mvc.perform(get("/api/v1/notifications/unread-count").header("Authorization", "Bearer " + appeal))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/suspension-appeals").header("Authorization", "Bearer " + appeal))
                .andExpect(status().isUnauthorized());
        // 정지 회원의 access 토큰으로는 이의 제기도 못 한다(토큰 종류가 다름)
        mvc.perform(get(APPEAL).header(HDR, tokens.getAccessToken())).andExpect(status().isUnauthorized());
        mvc.perform(get(APPEAL)).andExpect(status().isUnauthorized());

        mvc.perform(get(APPEAL).header(HDR, appeal)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspended").value(true))
                .andExpect(jsonPath("$.data.canAppeal").value(true))
                .andExpect(jsonPath("$.data.suspendedAt").exists())
                .andExpect(jsonPath("$.data.appeal").doesNotExist())
                .andExpect(jsonPath("$.data.contactEmail").value("ysew61@gmail.com"));

        // 너무 짧거나 숨은 문자만: 400
        mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON).content(body("억울해요")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("APPEAL_REASON_INVALID"));
        mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\\u200B\\u200B\\u200B\\u200B\\u200B\\u200B\\u200B\\u200B\\u200B\\u200B\\u200B")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON).content(body("x".repeat(1001))))
                .andExpect(status().isBadRequest());

        mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON)
                        .content(body("  거래를 권한 적이 없어요. 대화 내용을 확인해 주세요.  ")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.canAppeal").value(false))
                .andExpect(jsonPath("$.data.appeal.status").value("PENDING"))
                .andExpect(jsonPath("$.data.appeal.reason").value("거래를 권한 적이 없어요. 대화 내용을 확인해 주세요."));
        // 같은 정지에 두 번은 안 됨
        mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON).content(body("한 번 더 보내 봅니다. 확인해 주세요")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPEAL_ALREADY_SENT"));

        // 일반 회원은 이의 제기 목록·처리를 못 한다
        var user = onboarded(member("정하준"));
        long id = appealIdOf(m);
        mvc.perform(get("/api/v1/admin/suspension-appeals").with(as(user))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/suspension-appeals/" + id + "/decision").with(as(user)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accept\":true}")).andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/admin/suspension-appeals").with(as(adm))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].appealId").value(id))
                .andExpect(jsonPath("$.data.content[0].username").value("이소율"))
                .andExpect(jsonPath("$.data.content[0].memberStatus").value("SUSPENDED"))
                .andExpect(jsonPath("$.data.content[0].suspendReason").value("사기 거래 유도"));

        mvc.perform(post("/api/v1/admin/suspension-appeals/" + id + "/decision").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accept\":true,\"note\":\"대화를 다시 보니 오해였어요\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.memberStatus").value("ACTIVE"));
        assertEquals("ACTIVE", jdbc.queryForObject("select status from member where id=?", String.class, m.getId()));
        // 두 번 처리 못 함
        mvc.perform(post("/api/v1/admin/suspension-appeals/" + id + "/decision").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accept\":false,\"note\":\"x\"}")).andExpect(status().isConflict());

        var n = awaitNotification(m, "MEMBER_REACTIVATED");
        assertEquals("계정 이용 정지가 풀렸어요", n.get("title"));
        // 감사 기록: 정지, 해제, 이의 제기 받아들임
        List<String> log = jdbc.queryForList("select action from moderation_action where target_type='MEMBER' and target_id=? order by id",
                String.class, m.getId());
        assertEquals(List.of("MEMBER_SUSPEND", "MEMBER_ACTIVATE", "APPEAL_ACCEPT"), log);

        // 정지가 풀리면 이의 제기 화면은 '정지 아님'을 알린다. 토큰이 남아 있어도 다시 보낼 수 없다
        mvc.perform(get(APPEAL).header(HDR, appeal)).andExpect(status().isOk()).andExpect(jsonPath("$.data.suspended").value(false));
        mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON).content(body("다시 보내 봅니다. 확인해 주세요")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPEAL_NOT_SUSPENDED"));
    }

    @Test
    void 받아들이지_않으면_답이_보이고_다시_정지되면_새로_보낼_수_있다() throws Exception {
        var adm = admin("운영자2");
        var m = onboarded(member("한지민"));
        TokenDto t1 = jwtService.issueForMember(m.getId());
        suspend(adm, m, "욕설");
        String appeal = appealToken(t1);
        mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON).content(body("욕을 한 적이 없어요. 확인 부탁드려요")))
                .andExpect(status().isCreated());
        long id = appealIdOf(m);

        // 받아들이지 않을 때는 답이 필요하다
        mvc.perform(post("/api/v1/admin/suspension-appeals/" + id + "/decision").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accept\":false}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/admin/suspension-appeals/" + id + "/decision").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accept\":false,\"note\":\"" + "가".repeat(301) + "\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/admin/suspension-appeals/" + id + "/decision").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accept\":false,\"note\":\"신고 내용과 대화 기록이 같아 정지를 유지해요\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.memberStatus").value("SUSPENDED"));

        mvc.perform(get(APPEAL).header(HDR, appeal)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.suspended").value(true))
                .andExpect(jsonPath("$.data.canAppeal").value(false))
                .andExpect(jsonPath("$.data.appeal.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.appeal.decisionNote").value("신고 내용과 대화 기록이 같아 정지를 유지해요"));
        mvc.perform(get("/api/v1/admin/suspension-appeals?status=REJECTED").with(as(adm))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].appealId").value(id));

        // 정지를 풀었다가 다시 정지하면 새 정지에 한 번 더 보낼 수 있다
        mvc.perform(patch("/api/v1/admin/members/" + m.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\",\"reason\":\"기간 끝\"}")).andExpect(status().isOk());
        TokenDto t2 = jwtService.issueForMember(m.getId());
        suspend(adm, m, "다시 욕설");
        String appeal2 = appealToken(t2);
        mvc.perform(get(APPEAL).header(HDR, appeal2)).andExpect(status().isOk()).andExpect(jsonPath("$.data.canAppeal").value(true));
        mvc.perform(post(APPEAL).header(HDR, appeal2).contentType(MediaType.APPLICATION_JSON).content(body("이번에도 오해예요. 다시 봐 주세요")))
                .andExpect(status().isCreated());
        assertEquals(2, jdbc.queryForObject("select count(*) from suspension_appeal where member_id=?", Integer.class, m.getId()));
    }

    @Test
    void 옛_정지의_이의_제기를_받아들여도_새_정지는_풀리지_않는다() throws Exception {
        var adm = admin("운영자5");
        var m = onboarded(member("정하은"));
        TokenDto t1 = jwtService.issueForMember(m.getId());
        suspend(adm, m, "욕설");
        String appeal = appealToken(t1);
        mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON).content(body("욕을 한 적이 없어요. 확인 부탁드려요")))
                .andExpect(status().isCreated());
        long oldId = appealIdOf(m);
        // 운영자가 직접 풀었다가 다른 일로 다시 정지한다
        mvc.perform(patch("/api/v1/admin/members/" + m.getId() + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\",\"reason\":\"기간 끝\"}")).andExpect(status().isOk());
        suspend(adm, m, "다른 신고");
        mvc.perform(post("/api/v1/admin/suspension-appeals/" + oldId + "/decision").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accept\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.memberStatus").value("SUSPENDED"));
        assertEquals("SUSPENDED", jdbc.queryForObject("select status from member where id=?", String.class, m.getId()));
    }

    @Test
    void 동시에_두_번_보내도_하나만_남는다() throws Exception {
        var adm = admin("운영자3");
        var m = onboarded(member("윤서준"));
        TokenDto t = jwtService.issueForMember(m.getId());
        suspend(adm, m, "스팸");
        String appeal = appealToken(t);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return mvc.perform(post(APPEAL).header(HDR, appeal).contentType(MediaType.APPLICATION_JSON)
                            .content(body("광고를 올린 적이 없어요. 확인해 주세요"))).andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();
            int created = 0, conflict = 0;
            for (var f : results) {
                int s = f.get(30, TimeUnit.SECONDS);
                if (s == 201) created++; else if (s == 409) conflict++;
            }
            assertEquals(1, created);
            assertEquals(3, conflict);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void 정지되지_않은_회원과_다른_종류_토큰은_막힌다() throws Exception {
        var m = onboarded(member("강태민"));
        // 정상 회원의 refresh 는 그대로 200(이의 제기 토큰 없음)
        TokenDto t = jwtService.issueForMember(m.getId());
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie(CookieUtil.REFRESH_TOKEN_COOKIE_NAME, t.getRefreshToken())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.appealToken").doesNotExist());
        // 정상 회원이 이의 제기 토큰을 얻었다 해도(직접 만든 값) 보낼 수 없다
        String forged = jwtProvider.generateAppealToken(m.getId(), new Date());
        mvc.perform(post(APPEAL).header(HDR, forged).contentType(MediaType.APPLICATION_JSON).content(body("정지가 아닌데 보내 봅니다 확인")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APPEAL_NOT_SUSPENDED"));
        // refresh 토큰을 이의 제기 토큰으로 쓰면 401
        mvc.perform(get(APPEAL).header(HDR, t.getRefreshToken())).andExpect(status().isUnauthorized());
        // 만료된 이의 제기 토큰은 401
        String old = jwtProvider.generateAppealToken(m.getId(), new Date(System.currentTimeMillis() - JwtProvider.APPEAL_TOKEN_MILLIS - 1000));
        mvc.perform(get(APPEAL).header(HDR, old)).andExpect(status().isUnauthorized());
    }
}
