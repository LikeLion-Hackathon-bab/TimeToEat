package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.global.auth.dto.TokenDto;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.jwt.RefreshRawTokenCleaner;
import com.example.timetoeat.global.auth.jwt.RefreshRotationGrace;
import com.example.timetoeat.global.auth.service.MemberService;
import com.example.timetoeat.global.error.exception.CustomException;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Date;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * refresh 토큰 해시 저장(#653)을 실제 MySQL 에서 본다(QA_IT=1).
 * - 2단계 서버는 원문 없이 SHA-256 해시만 쓴다. 해시는 MySQL SHA2(token, 256) 과 같다.
 * - 1단계 서버(원문·해시 함께 쓰기)와 겹쳐 떠 있어도 서로의 행을 찾는다.
 * - 원문이 지워진 행(2단계 뒤)도 해시로 찾고, 유예 중 앞 토큰에는 암호문을 풀어 지금 토큰을 다시 준다.
 * - 이전 버전 서버가 원문만 바꾼 행(해시가 옛 값)도 원문 기준으로 맞게 본다(겹치기 배포).
 */
@AutoConfigureMockMvc
class RefreshTokenHashIT extends QaIntegrationSupport {

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired JwtProvider jwtProvider;
    @Autowired RefreshTokenRepository sessions;
    @Autowired MemberService memberService;
    @Autowired PlatformTransactionManager txManager;
    @Autowired Clock clock;
    @Autowired RefreshRawTokenCleaner cleaner;

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(txManager).execute(s -> work.get());
    }

    private String login(MemberEntity m) {
        return tx(() -> jwtService.issueForMember(m.getId())).getRefreshToken();
    }

    private String refresh(String cookie, int expectedStatus) throws Exception {
        var res = mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("refreshToken", cookie)))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse();
        Cookie set = res.getCookie("refreshToken");
        return set == null ? null : set.getValue();
    }

    private Map<String, Object> row(Long memberId) {
        return jdbc.queryForMap("select token, token_hash, previous_token, previous_token_hash, token_cipher"
                + " from refresh_token where member_id = ?", memberId);
    }

    private String mysqlSha256(String value) {
        return jdbc.queryForObject("select sha2(?, 256)", String.class, value);
    }

    /** 1단계 서버: 원문도 같이 쓴다. 겹치기 배포 중 아직 떠 있는 이전 버전. */
    private JwtService stepOneServer() {
        JwtService svc = new JwtService(jwtProvider, sessions, memberService, new RefreshRotationGrace(sessions, 30_000), clock);
        ReflectionTestUtils.setField(svc, "keepRawToken", true);
        return svc;
    }

    @Test
    void stepTwoStoresOnlyHashThatMatchesMysqlSha2() throws Exception {
        var m = member("해시만저장");
        String r0 = login(m);
        assertThat(row(m.getId())).containsEntry("token", null).containsEntry("token_hash", mysqlSha256(r0));

        String r1 = refresh(r0, 200);
        Map<String, Object> rotated = row(m.getId());
        assertThat(rotated).containsEntry("token", null).containsEntry("previous_token", null)
                .containsEntry("token_hash", mysqlSha256(r1)).containsEntry("previous_token_hash", mysqlSha256(r0));
        assertThat((String) rotated.get("token_cipher")).startsWith("v1.").doesNotContain(r1);
        // 같은 옛 쿠키로 온 여러 탭은 모두 r1 을 받는다
        assertThat(refresh(r0, 200)).isEqualTo(r1);
        assertThat(refresh(r0, 200)).isEqualTo(r1);
        // 재인증 확인도 해시로 찾는다
        assertThat(sessions.findByToken(r1)).isPresent();
    }

    /** 겹치기 배포: 1단계 서버가 쓴 행(원문 있음)을 2단계 서버가, 2단계 서버가 쓴 행을 1단계 서버가 처리한다. */
    @Test
    void stepOneAndStepTwoServersShareRowsDuringOverlap() {
        var m = member("단계겹침");
        JwtService step1 = stepOneServer();
        String r0 = tx(() -> step1.issueForMember(m.getId())).getRefreshToken();
        assertThat(row(m.getId())).containsEntry("token", r0);

        String r1 = tx(() -> jwtService.reissue(r0)).getRefreshToken();
        assertThat(row(m.getId())).containsEntry("token", null).containsEntry("previous_token", null);
        assertThat(tx(() -> step1.reissue(r0)).getRefreshToken()).isEqualTo(r1);

        String r2 = tx(() -> step1.reissue(r1)).getRefreshToken();
        assertThat(row(m.getId())).containsEntry("token", r2).containsEntry("previous_token", null)
                .containsEntry("previous_token_hash", mysqlSha256(r1));
        assertThat(tx(() -> jwtService.reissue(r1)).getRefreshToken()).isEqualTo(r2);
        String r3 = tx(() -> jwtService.reissue(r2)).getRefreshToken();
        assertThat(row(m.getId())).containsEntry("token", null).containsEntry("previous_token", null)
                .containsEntry("token_hash", mysqlSha256(r3));
        assertThatThrownBy(() -> tx(() -> step1.reissue(r1))).isInstanceOf(CustomException.class);
    }

    @Test
    void rowsWithoutRawTokenAreFoundByHash() throws Exception {
        var m = member("해시만찾기");
        String r0 = login(m);
        String r1 = refresh(r0, 200);
        // 2단계 SQL 이 원문을 지운 상태
        jdbc.update("update refresh_token set token = null, previous_token = null where member_id = ?", m.getId());

        // 유예 중 앞 토큰: 암호문을 풀어 지금 토큰을 다시 준다(다시 회전하지 않음)
        assertThat(refresh(r0, 200)).isEqualTo(r1);
        assertThat(refresh(r0, 200)).isEqualTo(r1);

        // 지금 토큰은 해시로 찾아 회전한다
        String r2 = refresh(r1, 200);
        assertThat(r2).isNotEqualTo(r1);
        assertThat(row(m.getId())).containsEntry("token_hash", mysqlSha256(r2)).containsEntry("previous_token_hash", mysqlSha256(r1));
        refresh(r0, 401);
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where member_id = ?", Integer.class, m.getId()))
                .isEqualTo(1);

        mvc.perform(post("/api/v1/auth/logout").cookie(new Cookie("refreshToken", r2))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where member_id = ?", Integer.class, m.getId()))
                .isZero();
    }

    /**
     * 겹치기 배포 중 이전 버전 서버가 회전한 행: 원문은 r0 → r1 로 바뀌었는데 해시는 r0 값 그대로다.
     * 원문을 기준으로 보므로 r0 은 유예 중 앞 토큰, r1 은 지금 토큰이다.
     */
    @Test
    void rowRotatedByOldServerKeepsWorkingDespiteStaleHash() throws Exception {
        var m = member("옛서버회전");
        String r0 = tx(() -> stepOneServer().issueForMember(m.getId())).getRefreshToken();
        String r1 = jwtProvider.issueToken(memberService.getById(m.getId()), new Date(clock.millis() + 1_000)).getRefreshToken();
        jdbc.update("update refresh_token set previous_token = token, previous_valid_until = ?, token = ?, token_cipher = null"
                + " where member_id = ?", new Timestamp(clock.millis() + 30_000), r1, m.getId());
        assertThat(row(m.getId())).containsEntry("token_hash", mysqlSha256(r0));

        assertThat(refresh(r0, 200)).isEqualTo(r1);
        String r2 = refresh(r1, 200);
        assertThat(row(m.getId())).containsEntry("token_hash", mysqlSha256(r2))
                .containsEntry("previous_token_hash", mysqlSha256(r1));
    }

    private Map<String, Object> column(String name) {
        return jdbc.queryForMap("select data_type, character_maximum_length len, is_nullable from information_schema.columns"
                + " where table_schema = database() and table_name = 'refresh_token' and column_name = ?", name);
    }

    private int indexCount(String name) {
        return jdbc.queryForObject("select count(distinct index_name) from information_schema.statistics"
                + " where table_schema = database() and table_name = 'refresh_token' and index_name = ?", Integer.class, name);
    }

    private void run(String file) throws Exception {
        String sql = Files.readString(Path.of(file));
        for (String stmt : sql.replaceAll("(?m)^--.*$", "").split(";"))
            if (!stmt.isBlank()) jdbc.execute(stmt.trim());
    }

    /**
     * 2단계 SQL: 원문이 남은 행의 해시를 원문에서 다시 구하고(옛 해시도 고침) 원문을 지운다. 다시 돌려도 같다.
     * 지운 뒤에도 그 행으로 갱신·유예가 이어진다.
     */
    @Test
    void backfillFixesHashesThenClearsRawTokens() throws Exception {
        var m = member("해시채우기");
        JwtService step1 = stepOneServer();
        String r0 = tx(() -> step1.issueForMember(m.getId())).getRefreshToken();
        String r1 = tx(() -> step1.reissue(r0)).getRefreshToken();
        // 이전 버전 서버가 남긴 것처럼 해시를 비우거나 옛 값으로 만든다
        jdbc.update("update refresh_token set token_hash = null, previous_token_hash = sha2('stale', 256) where member_id = ?",
                m.getId());

        run("db/refresh_token_hash_backfill.sql");
        run("db/refresh_token_hash_backfill.sql");

        assertThat(row(m.getId())).containsEntry("token", null).containsEntry("previous_token", null)
                .containsEntry("token_hash", mysqlSha256(r1)).containsEntry("previous_token_hash", mysqlSha256(r0));
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where token is not null or previous_token is not null",
                Integer.class)).isZero();
        assertThat(tx(() -> jwtService.reissue(r0)).getRefreshToken()).isEqualTo(r1);
        assertThat(tx(() -> jwtService.reissue(r1)).getRefreshToken()).isNotEqualTo(r1);
    }

    /**
     * 겹치기 배포 중 1단계 서버가 쓴 원문은 배포 때 SQL 이 못 지운다. 2단계 앱이 주기 작업으로 지운다.
     * 1단계 서버가 아직 떠 있어도 지운 뒤 그 행을 해시로 찾아 갱신·유예가 이어진다. 다시 돌리면 0행.
     */
    @Test
    void cleanerClearsRawTokensWrittenByStepOneServerDuringOverlap() {
        var m = member("원문정리");
        JwtService step1 = stepOneServer();
        String r0 = tx(() -> step1.issueForMember(m.getId())).getRefreshToken();
        String r1 = tx(() -> step1.reissue(r0)).getRefreshToken();
        assertThat(row(m.getId())).containsEntry("token", r1).containsEntry("previous_token", r0);
        // 이전 버전 서버가 남긴 것처럼 해시가 옛 값이어도 원문 기준으로 고친다
        jdbc.update("update refresh_token set token_hash = null where member_id = ?", m.getId());

        assertThat(cleaner.clean()).isGreaterThanOrEqualTo(2);
        assertThat(row(m.getId())).containsEntry("token", null).containsEntry("previous_token", null)
                .containsEntry("token_hash", mysqlSha256(r1)).containsEntry("previous_token_hash", mysqlSha256(r0));
        assertThat(cleaner.clean()).isZero();

        // 아직 떠 있는 1단계 서버: 유예 중 앞 토큰엔 지금 토큰을, 지금 토큰은 해시로 찾아 회전한다
        assertThat(tx(() -> step1.reissue(r0)).getRefreshToken()).isEqualTo(r1);
        String r2 = tx(() -> step1.reissue(r1)).getRefreshToken();
        assertThat(row(m.getId())).containsEntry("token", r2).containsEntry("token_hash", mysqlSha256(r2))
                .containsEntry("previous_token_hash", mysqlSha256(r1));
        assertThat(cleaner.clean()).isEqualTo(1);
        assertThat(row(m.getId())).containsEntry("token", null).containsEntry("token_hash", mysqlSha256(r2));
        assertThat(tx(() -> jwtService.reissue(r1)).getRefreshToken()).isEqualTo(r2);
        assertThat(tx(() -> jwtService.reissue(r2)).getRefreshToken()).isNotEqualTo(r2);

        // 원문을 남기는 설정이면 아무것도 하지 않는다
        String k0 = tx(() -> step1.issueForMember(m.getId())).getRefreshToken();
        assertThat(new RefreshRawTokenCleaner(sessions, true).clean()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from refresh_token where token = ?", Integer.class, k0)).isEqualTo(1);
    }

    /** 정리 UPDATE 는 원문 열 색인만 탄다(표 전체를 읽고 잠그지 않음). */
    @Test
    void cleanerUpdatesUseRawColumnIndexes() {
        for (String sql : new String[] {
                "explain update refresh_token set token_hash = sha2(token, 256), token = null where token is not null",
                "explain update refresh_token set previous_token_hash = sha2(previous_token, 256), previous_token = null"
                        + " where previous_token is not null"}) {
            Map<String, Object> plan = jdbc.queryForMap(sql);
            assertThat(plan.get("type")).as(sql).isEqualTo("range");
            assertThat(plan.get("key")).as(sql).isNotNull();
        }
    }

    /** db/refresh_token_hash.sql 이 엔티티(ddl-auto=validate)와 같은 열을 만들고, 되돌리기·재실행이 안전하다. */
    @Test
    void migrationMatchesEntityAndIsRepeatable() throws Exception {
        try {
            run("db/rollback/refresh_token_hash.sql");
            run("db/rollback/refresh_token_hash.sql");
            assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = database()"
                    + " and table_name = 'refresh_token' and column_name in ('token_hash', 'previous_token_hash', 'token_cipher')",
                    Integer.class)).isZero();
            assertThat(column("token")).containsEntry("is_nullable", "NO");
        } finally {
            run("db/refresh_token_hash.sql");
            run("db/refresh_token_hash.sql");
        }
        assertThat(column("token")).containsEntry("data_type", "varchar").containsEntry("is_nullable", "YES");
        assertThat(column("token_hash")).containsEntry("data_type", "varchar").containsEntry("is_nullable", "YES");
        assertThat(((Number) column("token_hash").get("len")).intValue()).isEqualTo(64);
        assertThat(((Number) column("previous_token_hash").get("len")).intValue()).isEqualTo(64);
        assertThat(((Number) column("token_cipher").get("len")).intValue()).isEqualTo(1024);
        assertThat(indexCount("uk_refresh_token_hash")).isEqualTo(1);
        assertThat(indexCount("idx_refresh_token_previous_hash")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select non_unique from information_schema.statistics where table_schema = database()"
                + " and table_name = 'refresh_token' and index_name = 'uk_refresh_token_hash'", Integer.class)).isZero();
    }
}
