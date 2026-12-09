package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.push.entity.PushToken;
import com.example.timetoeat.domain.push.repository.PushTokenRepository;
import com.example.timetoeat.global.auth.dto.TokenDto;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.auth.service.LogoutAllService;
import com.example.timetoeat.global.auth.util.CookieUtil;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 모든 기기 로그아웃(#351): 두 기기 모두 바로 401, refresh·푸시 토큰 행 0, 다시 로그인하면 정상. */
@AutoConfigureMockMvc
class LogoutAllIT extends QaIntegrationSupport {
    private static final String PROTECTED = "/api/v1/notifications/unread-count";

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired LogoutAllService logoutAllService;
    @Autowired PushTokenRepository pushTokens;

    private static String bearer(TokenDto t) { return "Bearer " + t.getAccessToken(); }
    private static Cookie cookie(TokenDto t) { return new Cookie(CookieUtil.REFRESH_TOKEN_COOKIE_NAME, t.getRefreshToken()); }

    private int rows(String table, long memberId) {
        return jdbc.queryForObject("select count(*) from " + table + " where member_id=?", Integer.class, memberId);
    }

    @Test
    void 한_기기에서_누르면_두_기기_모두_바로_막힌다() throws Exception {
        MemberEntity me = member("김민준");
        MemberEntity other = member("최서연");
        TokenDto phone = jwtService.issueForMember(me.getId());
        TokenDto laptop = jwtService.issueForMember(me.getId());
        TokenDto otherDevice = jwtService.issueForMember(other.getId());
        pushTokens.save(new PushToken(me.getId(), "phone-fcm", "web"));
        pushTokens.save(new PushToken(me.getId(), "laptop-fcm", "web"));
        pushTokens.save(new PushToken(other.getId(), "other-fcm", "web"));

        mvc.perform(get(PROTECTED).header("Authorization", bearer(phone))).andExpect(status().isOk());
        mvc.perform(get(PROTECTED).header("Authorization", bearer(laptop))).andExpect(status().isOk());

        var res = mvc.perform(post("/api/v1/auth/logout-all").header("Authorization", bearer(phone)).cookie(cookie(phone)))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertTrue(res.getHeaders("Set-Cookie").stream()
                .anyMatch(c -> c.startsWith("refreshToken=;") && c.contains("Max-Age=0")), res.getHeaders("Set-Cookie").toString());

        // access 토큰이 아직 만료 전이어도 두 기기 모두 401
        for (TokenDto t : List.of(phone, laptop)) {
            mvc.perform(get(PROTECTED).header("Authorization", bearer(t)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("REQUEST_015"));
            mvc.perform(post("/api/v1/auth/refresh").cookie(cookie(t))).andExpect(status().isUnauthorized());
        }
        assertEquals(0, rows("refresh_token", me.getId()));
        assertEquals(0, rows("push_token", me.getId()));

        // 다른 회원은 그대로
        mvc.perform(get(PROTECTED).header("Authorization", bearer(otherDevice))).andExpect(status().isOk());
        assertEquals(1, rows("refresh_token", other.getId()));
        assertEquals(1, rows("push_token", other.getId()));

        // 다시 로그인하면 정상
        TokenDto again = jwtService.issueForMember(me.getId());
        mvc.perform(get(PROTECTED).header("Authorization", bearer(again))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/refresh").cookie(cookie(again))).andExpect(status().isOk());
    }

    @Test
    void 이_기능_전에_나간_sv_없는_토큰도_전체_로그아웃_뒤에는_막힌다() throws Exception {
        MemberEntity me = member("박지윤");
        // sv 클레임이 없는 옛 토큰(배포 전 발급)을 흉내 낸다
        String legacy = io.jsonwebtoken.Jwts.builder().subject(String.valueOf(me.getId()))
                .issuedAt(new java.util.Date()).expiration(new java.util.Date(System.currentTimeMillis() + 600_000))
                .claim("username", me.getUsername()).claim("email", me.getEmail()).claim("role", Role.ROLE_MEMBER.getKey())
                .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(jwtSecret().getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .compact();
        mvc.perform(get(PROTECTED).header("Authorization", "Bearer " + legacy)).andExpect(status().isOk());
        logoutAllService.logoutAll(me.getId());
        mvc.perform(get(PROTECTED).header("Authorization", "Bearer " + legacy)).andExpect(status().isUnauthorized());
    }

    @Autowired org.springframework.core.env.Environment env;
    private String jwtSecret() { return env.getProperty("jwt.secret"); }

    @Test
    void 로그인하지_않으면_401() throws Exception {
        mvc.perform(post("/api/v1/auth/logout-all")).andExpect(status().isUnauthorized());
    }

    @Test
    void 시연_계정은_막고_아무것도_지우지_않는다() throws Exception {
        // 시연 계정 이메일은 하나뿐이라, 같은 컨텍스트(같은 표)를 쓰는 다른 시험이 먼저 만들었으면 그 행을 쓴다
        String email = "qa_demo1@users.noreply.babmuckdang";
        MemberEntity demo = members.findByEmail(email).orElseGet(() -> members.save(
                MemberEntity.builder().username("시연").role(Role.ROLE_MEMBER).email(email).build()));
        TokenDto t = jwtService.issueForMember(demo.getId());
        int tokens = rows("refresh_token", demo.getId());
        mvc.perform(post("/api/v1/auth/logout-all").header("Authorization", bearer(t)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_016"));
        assertEquals(tokens, rows("refresh_token", demo.getId()), "시연 계정 refresh token 을 지우지 않는다");
        mvc.perform(get(PROTECTED).header("Authorization", bearer(t))).andExpect(status().isOk());
    }

    @Test
    void 미리_읽어_둔_회원을_저장해도_올린_세션_번호가_되돌아가지_않는다() throws Exception {
        MemberEntity me = member("김민준");
        TokenDto before = jwtService.issueForMember(me.getId());
        // 프로필 저장 요청이 모든 기기 로그아웃보다 먼저 회원을 읽어 둔 상황(sv=0)
        MemberEntity stale = members.findById(me.getId()).orElseThrow();
        logoutAllService.logoutAll(me.getId());
        stale.updateProfile("김민준2", null, "소개");
        members.saveAndFlush(stale);

        assertEquals(1, jdbc.queryForObject("select session_version from member where id=?", Integer.class, me.getId()));
        assertEquals("김민준2", jdbc.queryForObject("select username from member where id=?", String.class, me.getId()));
        mvc.perform(get(PROTECTED).header("Authorization", bearer(before)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REQUEST_015"));
    }

    @Test
    void 동시에_들어온_로그인_갱신이_전체_로그아웃_뒤에_살아남지_않는다() throws Exception {
        for (int round = 0; round < 5; round++) {
            MemberEntity me = member("강태민" + round);
            TokenDto old = jwtService.issueForMember(me.getId());
            ExecutorService pool = Executors.newFixedThreadPool(6);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<TokenDto>> issued = new ArrayList<>();
            // 옛 기기의 갱신 3번과 새 로그인 2번
            for (int i = 0; i < 3; i++) issued.add(pool.submit(() -> {
                start.await();
                try { return jwtService.reissue(old.getRefreshToken()); } catch (RuntimeException e) { return null; }
            }));
            List<Future<TokenDto>> logins = new ArrayList<>();
            for (int i = 0; i < 2; i++) logins.add(pool.submit(() -> { start.await(); return jwtService.issueForMember(me.getId()); }));
            Future<?> all = pool.submit(() -> { start.await(); logoutAllService.logoutAll(me.getId()); return null; });
            start.countDown();
            all.get(20, TimeUnit.SECONDS);
            for (Future<TokenDto> f : issued) {
                TokenDto t = f.get(20, TimeUnit.SECONDS);
                if (t == null) continue;
                // 전체 로그아웃과 겹쳐 받은 토큰도 쓸 수 없다
                mvc.perform(get(PROTECTED).header("Authorization", bearer(t))).andExpect(status().isUnauthorized());
                mvc.perform(post("/api/v1/auth/refresh").cookie(cookie(t))).andExpect(status().isUnauthorized());
            }
            // 겹친 로그인은 전체 로그아웃 전이면 지워지고(401), 뒤면 새 번호로 정상이다. 옛 번호로 살아남으면 안 된다
            int current = jdbc.queryForObject("select session_version from member where id=?", Integer.class, me.getId());
            int alive = 0;
            for (Future<TokenDto> f : logins) {
                TokenDto t = f.get(20, TimeUnit.SECONDS);
                String payload = new String(java.util.Base64.getUrlDecoder().decode(t.getAccessToken().split("\\.")[1]),
                        java.nio.charset.StandardCharsets.UTF_8);
                int sv = new tools.jackson.databind.ObjectMapper().readTree(payload).path("sv").asInt(-1);
                int status = mvc.perform(get(PROTECTED).header("Authorization", bearer(t))).andReturn().getResponse().getStatus();
                int refresh = mvc.perform(post("/api/v1/auth/refresh").cookie(cookie(t))).andReturn().getResponse().getStatus();
                if (sv == current) { assertEquals(200, status, "새 번호 로그인은 정상"); alive++; }
                else { assertEquals(401, status, "옛 번호 로그인 access"); assertEquals(401, refresh, "옛 번호 로그인 refresh"); }
            }
            pool.shutdown();
            assertEquals(alive, rows("refresh_token", me.getId()), "round " + round + ": 남은 행은 전체 로그아웃 뒤 로그인뿐");
        }
    }
}
