package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.jwt.RefreshRotationGrace;
import com.example.timetoeat.global.auth.service.MemberService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * refresh 회전 유예가 서버 재시작·다른 서버에서도 이어진다(#591). 유예 기록은 refresh_token 행에 있다.
 * 시계를 주입해 유예(30초)가 끝난 뒤에는 401 인지 본다. 실제 MySQL 에서 돈다(QA_IT=1).
 */
@AutoConfigureMockMvc
@Import(RefreshGraceRestartIT.TestClock.class)
class RefreshGraceRestartIT extends QaIntegrationSupport {

    static final class MutableClock extends Clock {
        private volatile Instant now = Instant.now();

        void advance(Duration d) { now = now.plus(d); }

        @Override public ZoneId getZone() { return ZoneId.of("Asia/Seoul"); }

        @Override public Clock withZone(ZoneId zone) { return this; }

        @Override public Instant instant() { return now; }
    }

    @TestConfiguration
    static class TestClock {
        @Bean @Primary
        MutableClock mutableClock() { return new MutableClock(); }
    }

    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JwtService jwtService;
    @Autowired JwtProvider jwtProvider;
    @Autowired RefreshTokenRepository sessions;
    @Autowired MemberService memberService;
    @Autowired PlatformTransactionManager txManager;

    private String refresh(String cookie, int expectedStatus) throws Exception {
        var res = mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("refreshToken", cookie)))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse();
        Cookie set = res.getCookie("refreshToken");
        return set == null ? null : set.getValue();
    }

    /** 새로 뜬 서버: 메모리 상태 없이 같은 DB 만 보는 새 인스턴스. */
    private JwtService restartedServer() {
        return new JwtService(jwtProvider, sessions, memberService, new RefreshRotationGrace(sessions, 30_000), clock);
    }

    @Test
    void previousTokenWorksAfterRestartUntilGraceEnds() throws Exception {
        var m = member("유예재시작");
        String r0 = new TransactionTemplate(txManager).execute(s -> jwtService.issueForMember(m.getId())).getRefreshToken();

        String r1 = refresh(r0, 200); // 이 응답이 배포로 끊겨 브라우저에 닿지 못했다
        assertThat(r1).isNotEqualTo(r0);
        assertThat(jdbc.queryForObject("select previous_token_hash from refresh_token where token_hash = sha2(?, 256)",
                String.class, r1)).isEqualTo(jdbc.queryForObject("select sha2(?, 256)", String.class, r0));

        // 다른 서버(재시작)로 간 재시도: 회전하지 않고 지금 토큰을 다시 준다
        var retried = new TransactionTemplate(txManager).execute(s -> restartedServer().reissue(r0));
        assertThat(retried.getRefreshToken()).isEqualTo(r1);
        assertThat(retried.getAccessToken()).isNotBlank();
        assertThat(refresh(r0, 200)).isEqualTo(r1);
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where member_id = ?", Integer.class, m.getId()))
                .isEqualTo(1);

        // 지금 토큰으로 회전하면 r0 은 두 번 전 토큰이 되어 거절된다
        String r2 = refresh(r1, 200);
        assertThat(r2).isNotEqualTo(r1);
        refresh(r0, 401);
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where member_id = ?", Integer.class, m.getId()))
                .isEqualTo(1);

        clock.advance(Duration.ofSeconds(31));
        refresh(r2, 200); // 지금 토큰은 그대로 쓴다
    }

    @Test
    void replayedTokenAfterGraceEndsThatDeviceSession() throws Exception {
        var m = member("재사용감지");
        String r0 = new TransactionTemplate(txManager).execute(s -> jwtService.issueForMember(m.getId())).getRefreshToken();
        String r1 = refresh(r0, 200);
        clock.advance(Duration.ofSeconds(31));
        refresh(r0, 401); // 회전된 토큰이 유예 뒤에 다시 왔다: 복사됐을 수 있다
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where member_id = ?", Integer.class, m.getId()))
                .isZero();
        refresh(r1, 401); // 먼저 회전한 쪽도 다시 로그인해야 한다
    }

    @Test
    void logoutWithPreviousTokenWithinGraceEndsThatDevice() throws Exception {
        var m = member("유예로그아웃");
        String r0 = new TransactionTemplate(txManager).execute(s -> jwtService.issueForMember(m.getId())).getRefreshToken();
        String r1 = refresh(r0, 200);
        mvc.perform(post("/api/v1/auth/logout").cookie(new Cookie("refreshToken", r0))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where member_id = ?", Integer.class, m.getId()))
                .isZero();
        refresh(r1, 401);
    }

    private Map<String, Object> column(String name) {
        return jdbc.queryForMap("select data_type, character_maximum_length len, is_nullable from information_schema.columns"
                + " where table_schema = database() and table_name = 'refresh_token' and column_name = ?", name);
    }

    private int previousIndexCount() {
        return jdbc.queryForObject("select count(*) from information_schema.statistics where table_schema = database()"
                + " and table_name = 'refresh_token' and index_name = 'idx_refresh_token_previous'", Integer.class);
    }

    private void run(String file) throws Exception {
        String sql = Files.readString(Path.of(file));
        for (String stmt : sql.replaceAll("(?m)^--.*$", "").split(";"))
            if (!stmt.isBlank()) jdbc.execute(stmt.trim());
    }

    /** db/refresh_token_previous.sql 이 만든 열이 엔티티(ddl-auto=validate)와 같고, 되돌리기·재실행이 안전하다. */
    @Test
    void migrationMatchesEntityAndIsRepeatable() throws Exception {
        try {
            run("db/rollback/refresh_token_previous.sql");
            run("db/rollback/refresh_token_previous.sql");
            assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = database()"
                    + " and table_name = 'refresh_token' and column_name in ('previous_token', 'previous_valid_until')", Integer.class))
                    .isZero();
            assertThat(previousIndexCount()).isZero();
        } finally {
            run("db/refresh_token_previous.sql");
            run("db/refresh_token_previous.sql");
        }
        assertThat(column("previous_token")).containsEntry("data_type", "varchar").containsEntry("is_nullable", "YES");
        assertThat(((Number) column("previous_token").get("len")).intValue()).isEqualTo(512);
        assertThat(column("previous_valid_until")).containsEntry("data_type", "datetime").containsEntry("is_nullable", "YES");
        assertThat(previousIndexCount()).isEqualTo(1);
    }
}
