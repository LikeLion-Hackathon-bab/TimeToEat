package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.domain.member.service.WithdrawalSweeper;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 회원 탈퇴(E2E-26): 재인증, 개인정보 삭제, 토큰 차단, 다른 회원과 얽힌 활동 정리, 재전송.
 * 실제 MySQL 에서 돈다(QA_IT=1).
 */
@AutoConfigureMockMvc
class MemberWithdrawalIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwt;
    @Autowired RefreshTokenRepository sessions;
    @Autowired WithdrawalSweeper sweeper;

    record Login(String access, String refresh) {}

    /** 실제 로그인처럼 access·refresh 토큰과 기기 행을 만든다. minutesAgo 는 그 기기의 로그인 시각. */
    private Login login(MemberEntity m, int minutesAgo) {
        var tokens = jwt.issueToken(m, new Date());
        sessions.save(RefreshToken.create(m.getId(), tokens.getRefreshToken(), new Date(System.currentTimeMillis() + 3_600_000)));
        jdbc.update("update refresh_token set created_at = ? where token_hash = sha2(?, 256)",
                LocalDateTime.now().minusMinutes(minutesAgo), tokens.getRefreshToken());
        return new Login(tokens.getAccessToken(), tokens.getRefreshToken());
    }

    private org.springframework.test.web.servlet.ResultActions withdraw(Login l, String body) throws Exception {
        var req = delete("/api/v1/members/me").header("Authorization", "Bearer " + l.access())
                .cookie(new Cookie("refreshToken", l.refresh()));
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(req);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void oldSessionMustReauthenticateAndNothingChanges() throws Exception {
        var a = member("오래된기기");
        var l = login(a, 30);
        mvc.perform(get("/api/v1/members/me/withdrawal").header("Authorization", "Bearer " + l.access())
                        .cookie(new Cookie("refreshToken", l.refresh())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reauthRequired").value(true));
        withdraw(l, "{\"confirmed\":true}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REAUTH_REQUIRED"));
        assertThat(jdbc.queryForObject("select status from member where id=?", String.class, a.getId())).isEqualTo("ACTIVE");
        assertThat(count("select count(*) from refresh_token where member_id=?", a.getId())).isEqualTo(1);
    }

    @Test
    void withoutCookieOrConfirmIsRejected() throws Exception {
        var a = member("확인없음");
        var l = login(a, 1);
        mvc.perform(delete("/api/v1/members/me").header("Authorization", "Bearer " + l.access())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTH_REQUIRED"));
        withdraw(l, "{\"confirmed\":false}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("WITHDRAW_NOT_CONFIRMED"));
        assertThat(jdbc.queryForObject("select status from member where id=?", String.class, a.getId())).isEqualTo("ACTIVE");
    }

    @Test
    void withdrawErasesPersonalDataBlocksTokensAndCleansActivity() throws Exception {
        var a = member("탈퇴할사람");
        var b = member("친구");
        var c = member("참여자");
        befriend(a, b);
        var phone = login(a, 2);
        var pc = login(a, 300); // 다른 기기(오래된 로그인)도 같이 끊겨야 한다
        jdbc.update("insert into push_token (member_id, token, created_at, updated_at) values (?, 'push-a', now(), now())", a.getId());
        jdbc.update("insert into member_custom_allergy (member_id, label, sort_order) values (?, '땅콩', 0)", a.getId());
        jdbc.update("insert into member_custom_food (member_id, type, label, sort_order) values (?, 'LIKE', '마라탕', 0)", a.getId());

        // 내가 연 모집 중 공고(c 참여), 내가 참여한 b의 모집 중 공고, b가 보낸 대기 초대
        var myPost = openPost(a, 3);
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", myPost.getId(), c.getId());
        var bPost = openPost(b, 3);
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", bPost.getId(), a.getId());
        jdbc.update("insert into invitation (inviter_id, invitee_id, message, status, created_at) values (?, ?, '밥', 'PENDING', now())",
                b.getId(), a.getId());
        // 확정된 약속은 그대로 둔다
        var confirmed = savePost(b, 2, Status.CLOSED, LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(2));
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", confirmed.getId(), a.getId());
        jdbc.update("insert into confirmed_meeting (post_id, restaurant) values (?, '김밥집')", confirmed.getId());
        // 지난 약속 참석 기록(#428): '참석'은 상대의 완료 기록이라 남고, '못 갔어요'는 지운다
        jdbc.update("insert into meeting_attendance (kind, meeting_id, member_id, attended, responded_at) values "
                + "('ANNOUNCEMENT', 900001, ?, 1, now()), ('INVITATION', 900002, ?, 0, now())", a.getId(), a.getId());

        mvc.perform(get("/api/v1/members/me/withdrawal").header("Authorization", "Bearer " + phone.access())
                        .cookie(new Cookie("refreshToken", phone.refresh())))
                .andExpect(jsonPath("$.data.reauthRequired").value(false))
                .andExpect(jsonPath("$.data.openPosts").value(1))
                .andExpect(jsonPath("$.data.joinedRooms").value(2))
                .andExpect(jsonPath("$.data.upcomingMeetings").value(1))
                .andExpect(jsonPath("$.data.friends").value(1));

        withdraw(phone, "{\"confirmed\":true,\"reason\":\"NOT_USED\"}")
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge("refreshToken", 0));

        // 개인정보
        var row = jdbc.queryForMap("select status, username, email, profile_image_url, bio from member where id=?", a.getId());
        assertThat(row.get("status")).isEqualTo("WITHDRAWN");
        assertThat(row.get("username")).isEqualTo("탈퇴한 회원");
        assertThat((String) row.get("email")).isEqualTo("withdrawn-" + a.getId() + "@deleted.invalid");
        assertThat(row.get("profile_image_url")).isNull();
        assertThat(count("select count(*) from refresh_token where member_id=?", a.getId())).isZero();
        assertThat(count("select count(*) from push_token where member_id=?", a.getId())).isZero();
        assertThat(count("select count(*) from member_custom_allergy where member_id=?", a.getId())).isZero();
        assertThat(count("select count(*) from member_custom_food where member_id=?", a.getId())).isZero();
        assertThat(jdbc.queryForObject("select reason from member_withdrawal where member_id=?", String.class, a.getId())).isEqualTo("NOT_USED");
        assertThat(count("select count(*) from meeting_attendance where member_id=? and attended=1", a.getId())).isOne();
        assertThat(count("select count(*) from meeting_attendance where member_id=? and attended=0", a.getId())).isZero();

        // 이전 토큰: access 는 401 탈퇴, refresh 는 갱신 불가(두 기기 모두)
        mvc.perform(get("/api/v1/members/me/profile").header("Authorization", "Bearer " + phone.access()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("MEMBER_WITHDRAWN"));
        mvc.perform(get("/api/v1/members/me/profile").header("Authorization", "Bearer " + pc.access()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("refreshToken", pc.refresh())))
                .andExpect(status().isUnauthorized());
        // 재전송도 같은 결과(상태 그대로)
        withdraw(phone, "{\"confirmed\":true}").andExpect(status().isUnauthorized());

        // 활동 정리(커밋 뒤 바로)
        assertThat(jdbc.queryForObject("select status from post where id=?", String.class, myPost.getId())).isEqualTo("CLOSED");
        assertThat(participationRows(myPost.getId())).isZero();
        assertThat(count("select count(*) from participation where post_id=? and member_id=?", bPost.getId(), a.getId())).isZero();
        assertThat(count("select count(*) from invitation where invitee_id=? and status='PENDING'", a.getId())).isZero();
        assertThat(count("select count(*) from participation where post_id=? and member_id=?", confirmed.getId(), a.getId())).isEqualTo(1);
        // 정리 완료는 늦게 저장된 쓰기를 다시 지우는 재실행(SETTLE 뒤)에서 적는다
        assertThat(jdbc.queryForObject("select cleanup_done_at is null from member_withdrawal where member_id=?", Boolean.class, a.getId())).isTrue();

        // b 의 친구 목록에서 빠진다
        var bl = login(b, 1);
        mvc.perform(get("/api/v1/members/me/withdrawal").header("Authorization", "Bearer " + bl.access())
                        .cookie(new Cookie("refreshToken", bl.refresh())))
                .andExpect(jsonPath("$.data.friends").value(0));

        // 다시 돌려도 같은 결과
        sweeper.process(a.getId());
        assertThat(jdbc.queryForObject("select status from post where id=?", String.class, myPost.getId())).isEqualTo("CLOSED");
    }

    @Test
    void lateWriteAfterWithdrawIsErasedOnSettledRun() throws Exception {
        var a = member("늦은쓰기");
        withdraw(login(a, 1), "{\"confirmed\":true}").andExpect(status().isNoContent());
        // 탈퇴 직전에 토큰 검사를 통과한 요청이 커밋 뒤에 저장한 것처럼 만든다
        jdbc.update("insert into member_custom_allergy (member_id, label, sort_order) values (?, '새우', 0)", a.getId());
        jdbc.update("update member set username = '늦은쓰기', bio = '되살아난 소개' where id = ?", a.getId());
        jdbc.update("update member_withdrawal set withdrawn_at = ? where member_id = ?", LocalDateTime.now().minusMinutes(5), a.getId());
        sweeper.sweep();
        assertThat(count("select count(*) from member_custom_allergy where member_id=?", a.getId())).isZero();
        var row = jdbc.queryForMap("select status, username, bio from member where id=?", a.getId());
        assertThat(row.get("status")).isEqualTo("WITHDRAWN");
        assertThat(row.get("username")).isEqualTo("탈퇴한 회원");
        assertThat(row.get("bio")).isNull();
        assertThat(jdbc.queryForObject("select cleanup_done_at is not null from member_withdrawal where member_id=?", Boolean.class, a.getId())).isTrue();
    }

    @Test
    void authorWithdrawDissolvesUnconfirmedRoomAndItNeverReopens() throws Exception {
        var a = member("방주인");
        var b = member("참여자B");
        var c = member("참여자C");
        // 마감됐지만 확정 전인 내 공고(대기실)
        var room = savePost(a, 3, Status.CLOSED, LocalDateTime.now().minusMinutes(30), LocalDateTime.now().plusDays(1));
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", room.getId(), b.getId());
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", room.getId(), c.getId());
        var l = login(a, 1);
        mvc.perform(get("/api/v1/members/me/withdrawal").header("Authorization", "Bearer " + l.access())
                        .cookie(new Cookie("refreshToken", l.refresh())))
                .andExpect(jsonPath("$.data.joinedRooms").value(1));
        withdraw(l, "{\"confirmed\":true}").andExpect(status().isNoContent());
        assertThat(participationRows(room.getId())).isZero();
        assertThat(jdbc.queryForObject("select status from post where id=?", String.class, room.getId())).isEqualTo("CLOSED");

        // 정리가 늦어 참여 행이 남았더라도, 남은 사람이 나갈 때 탈퇴한 사람의 공고를 다시 모집하지 않는다
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", room.getId(), b.getId());
        var bl = login(b, 1);
        mvc.perform(delete("/api/v1/participate/" + room.getId()).header("Authorization", "Bearer " + bl.access()))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select status from post where id=?", String.class, room.getId())).isEqualTo("CLOSED");
    }

    @Test
    void kakaoUnlinkSkipsWhenSameKakaoAccountAlreadyRejoined() throws Exception {
        var a = member("재가입전");
        jdbc.update("insert into social_account (member_id, registration_id, provider_id, role) values (?, 'kakao', 'K-e2e26', 0)", a.getId());
        withdraw(login(a, 1), "{\"confirmed\":true}").andExpect(status().isNoContent());
        // 어드민 키가 없는 시험 환경: 번호를 들고 기다린다
        assertThat(jdbc.queryForObject("select kakao_user_id from member_withdrawal where member_id=?", String.class, a.getId())).isEqualTo("K-e2e26");
        var again = member("재가입후");
        jdbc.update("insert into social_account (member_id, registration_id, provider_id, role) values (?, 'kakao', 'K-e2e26', 0)", again.getId());
        sweeper.unlinkKakao(a.getId());
        assertThat(jdbc.queryForObject("select kakao_user_id from member_withdrawal where member_id=?", String.class, a.getId())).isNull();
        assertThat(jdbc.queryForObject("select kakao_unlinked_at from member_withdrawal where member_id=?", java.time.LocalDateTime.class, a.getId())).isNull();
    }

    @Test
    void reauthAcceptsRotationGraceTokenButNotRevokedRow() throws Exception {
        var a = member("회전유예");
        var l = login(a, 1);
        // 같은 기기에서 토큰이 회전됐고, 탈퇴 요청에는 아직 이전 토큰이 실렸다
        var r = mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("refreshToken", l.refresh())))
                .andExpect(status().isOk()).andReturn();
        String access = com.jayway.jsonpath.JsonPath.read(r.getResponse().getContentAsString(), "$.data.accessToken");
        mvc.perform(get("/api/v1/members/me/withdrawal").header("Authorization", "Bearer " + access)
                        .cookie(new Cookie("refreshToken", l.refresh())))
                .andExpect(jsonPath("$.data.reauthRequired").value(false));
        // 폐기된 기기 행은 재인증으로 보지 않는다
        jdbc.update("update refresh_token set revoked = true where member_id = ?", a.getId());
        mvc.perform(get("/api/v1/members/me/withdrawal").header("Authorization", "Bearer " + access)
                        .cookie(new Cookie("refreshToken", l.refresh())))
                .andExpect(jsonPath("$.data.reauthRequired").value(true));
    }

    @Test
    void reauthRejectsOtherMembersTokenAndExpiredRow() throws Exception {
        // 판정은 내 정보 내려받기와 같은 RecentLoginVerifier 가 한다(#638). 탈퇴 쪽에서도 두 경우를 막는지 본다
        var a = member("남의토큰");
        var b = member("토큰주인");
        var la = login(a, 1);
        var lb = login(b, 1);
        mvc.perform(get("/api/v1/members/me/withdrawal").header("Authorization", "Bearer " + la.access())
                        .cookie(new Cookie("refreshToken", lb.refresh())))
                .andExpect(jsonPath("$.data.reauthRequired").value(true));
        withdraw(new Login(la.access(), lb.refresh()), "{\"confirmed\":true}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTH_REQUIRED"));

        jdbc.update("update refresh_token set expired_at = ? where token = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)), la.refresh());
        mvc.perform(get("/api/v1/members/me/withdrawal").header("Authorization", "Bearer " + la.access())
                        .cookie(new Cookie("refreshToken", la.refresh())))
                .andExpect(jsonPath("$.data.reauthRequired").value(true));
        assertThat(jdbc.queryForObject("select status from member where id=?", String.class, a.getId())).isEqualTo("ACTIVE");
    }

    @Test
    void sweeperRetriesUnfinishedCleanup() throws Exception {
        var a = member("정리재시도");
        var b = member("공고주인");
        var bPost = openPost(b, 3);
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", bPost.getId(), a.getId());
        withdraw(login(a, 1), "{\"confirmed\":true}").andExpect(status().isNoContent());
        // 정리가 중간에 끊긴 것처럼 되돌린다
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", bPost.getId(), a.getId());
        jdbc.update("update member_withdrawal set cleanup_done_at = null, withdrawn_at = ? where member_id = ?",
                LocalDateTime.now().minusMinutes(5), a.getId());
        sweeper.sweep();
        assertThat(count("select count(*) from participation where post_id=? and member_id=?", bPost.getId(), a.getId())).isZero();
        assertThat(jdbc.queryForObject("select cleanup_done_at is not null from member_withdrawal where member_id=?", Boolean.class, a.getId())).isTrue();
    }

    @Test
    void demoAccountCannotWithdraw() throws Exception {
        // 시연 계정 이메일은 하나뿐이라, 같은 컨텍스트(같은 표)를 쓰는 다른 시험이 먼저 만들었으면 그 행을 쓴다
        String email = com.example.timetoeat.global.auth.demo.DemoAccounts.email(1);
        var existing = members.findByEmail(email);
        var demo = existing.orElseGet(() -> members.save(MemberEntity.builder().username("시연").email(email)
                .role(com.example.timetoeat.global.auth.model.Role.ROLE_MEMBER).build()));
        try {
            withdraw(login(demo, 1), "{\"confirmed\":true}")
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DEMO_ACCOUNT_CANNOT_WITHDRAW"));
        } finally {
            if (existing.isEmpty()) {
                jdbc.update("delete from refresh_token where member_id=?", demo.getId());
                jdbc.update("delete from member where id=?", demo.getId());
            }
        }
    }
}
