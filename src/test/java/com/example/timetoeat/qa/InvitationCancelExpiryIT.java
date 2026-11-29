package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.application.port.in.command.SendInvitationCommand;
import com.example.timetoeat.domain.invitation.application.port.in.usecase.InvitationUseCase;
import com.example.timetoeat.domain.invitation.application.service.InvitationExpirySweeper;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #344: 대기 중 초대 보낸 사람 취소, 응답 마감(24시간), 보낸 초대 목록, 초대 한 건 보기. */
@AutoConfigureMockMvc
class InvitationCancelExpiryIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired InvitationUseCase invitations;
    @Autowired InvitationExpirySweeper sweeper;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static int code(Runnable r) {
        try { r.run(); return 200; }
        catch (CustomException e) { return e.getBaseError().getHttpStatus().value(); }
        catch (ResponseStatusException e) { return e.getStatusCode().value(); }
    }

    private static String errorCode(Runnable r) {
        return assertThrows(CustomException.class, r::run).getBaseError().getCode();
    }

    private long send(MemberEntity from, MemberEntity to) {
        invitations.sendInvitation(new MemberId(from.getId()), new SendInvitationCommand(new MemberId(to.getId()), "점심 같이 먹자"));
        return jdbc.queryForObject("select max(id) from invitation where inviter_id=? and invitee_id=?",
                Long.class, from.getId(), to.getId());
    }

    private String stateOf(long id) {
        return jdbc.queryForObject("select status from invitation where id=?", String.class, id);
    }

    private void expire(long id) {
        jdbc.update("update invitation set expires_at = ? where id = ?", LocalDateTime.now().minusSeconds(1), id);
    }

    private Runnable accept(MemberEntity who, long id) {
        return () -> invitations.acceptInvitation(new MemberId(who.getId()), new InvitationId(id));
    }

    private Runnable reject(MemberEntity who, long id) {
        return () -> invitations.rejectInvitation(new MemberId(who.getId()), new InvitationId(id));
    }

    private Runnable cancel(MemberEntity who, long id) {
        return () -> invitations.cancelInvitation(new MemberId(who.getId()), new InvitationId(id));
    }

    @Test
    void newInvitationGetsA24HourDeadline() {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long id = send(a, b);
        var created = jdbc.queryForObject("select created_at from invitation where id=?", LocalDateTime.class, id);
        var expires = jdbc.queryForObject("select expires_at from invitation where id=?", LocalDateTime.class, id);
        assertEquals(java.time.Duration.ofHours(24), java.time.Duration.between(created, expires));
    }

    @Test
    void senderCancelsPendingAndRecipientCanNoLongerAnswer() throws Exception {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long id = send(a, b);
        mvc.perform(post("/api/v1/invitations/" + id + "/cancel").with(as(a.getId()))).andExpect(status().isNoContent());
        assertEquals("CANCELLED", stateOf(id));
        // 다시 눌러도 204, 상태 그대로
        mvc.perform(post("/api/v1/invitations/" + id + "/cancel").with(as(a.getId()))).andExpect(status().isNoContent());
        assertEquals("CANCELLED", stateOf(id));
        assertEquals(409, code(accept(b, id)));
        assertEquals(409, code(reject(b, id)));
        mvc.perform(get("/api/v1/invitations").with(as(b.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        // 취소 뒤 같은 친구에게 새 초대는 된다
        long again = send(a, b);
        assertEquals("PENDING", stateOf(again));
    }

    @Test
    void onlyTheSenderCancelsAPendingInvitation() throws Exception {
        var a = member("가"); var b = member("나"); var c = member("다");
        befriend(a, b);
        long id = send(a, b);
        assertEquals("INVITATION_NOT_INVITER", errorCode(cancel(b, id)));
        mvc.perform(post("/api/v1/invitations/" + id + "/cancel").with(as(b.getId())))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVITATION_NOT_INVITER"));
        mvc.perform(post("/api/v1/invitations/" + id + "/cancel").with(as(c.getId()))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/invitations/" + id + "/cancel")).andExpect(status().isUnauthorized());
        assertEquals("PENDING", stateOf(id));
    }

    @Test
    void cancellingAnAcceptedInvitationStillLeavesTheRoom() {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long id = send(a, b);
        accept(b, id).run();
        assertEquals(200, code(cancel(b, id))); // 받은 사람도 수락 뒤 대기실에서는 나갈 수 있다(F46)
        assertEquals("CANCELLED", stateOf(id));
    }

    /** 보낸 사람 취소와 받은 사람 수락이 동시에 와도 둘 중 하나만 반영된다. */
    @RepeatedTest(5)
    void cancelAndAcceptRace() throws Exception {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long id = send(a, b);
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        Future<Integer> fc = pool.submit(() -> { gate.await(); return code(cancel(a, id)); });
        Future<Integer> fa = pool.submit(() -> { gate.await(); return code(accept(b, id)); });
        gate.countDown();
        int c = fc.get(30, TimeUnit.SECONDS), ac = fa.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        String s = stateOf(id);
        if (ac == 200 && c == 200) assertEquals("CANCELLED", s);      // 수락이 먼저 끝나고 취소가 대기실 나가기로 처리됨
        else if (ac == 200) { assertEquals(409, c); assertEquals("APPROVED", s); }
        else { assertEquals(200, c); assertEquals(409, ac); assertEquals("CANCELLED", s); }
    }

    /**
     * 대기실 나가기와 약속 확정이 동시에 와도 '확정된 약속 + 취소된 초대'는 없다(리뷰 B1).
     * 취소가 초대 행을 잠그기 전에 일반 조회를 하면 스냅숏이 먼저 잡혀 확정 결과를 못 봤다.
     */
    @RepeatedTest(8)
    void leaveAndConfirmRace() throws Exception {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long id = send(a, b);
        accept(b, id).run();
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        Future<Integer> fl = pool.submit(() -> { gate.await(); return code(cancel(a, id)); });
        String when = java.time.OffsetDateTime.now().plusDays(1).withNano(0).toString();
        Future<Integer> fr = pool.submit(() -> { gate.await();
            int s = mvc.perform(post("/api/v1/meetings/invitations/" + id + "/result")
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).header("X-Room-Key", ROOM_KEY)
                    .content("{\"meetingAt\":\"" + when + "\",\"location\":\"강남역\",\"restaurant\":\"초밥집\"}"))
                    .andReturn().getResponse().getStatus();
            return s == 204 ? 200 : s; });
        gate.countDown();
        int leave = fl.get(30, TimeUnit.SECONDS), record = fr.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        boolean confirmed = jdbc.queryForObject("select count(*) from confirmed_invitation_meeting where invitation_id=?",
                Integer.class, id) == 1;
        if (confirmed) { assertEquals(200, record); assertEquals(409, leave); assertEquals("APPROVED", stateOf(id)); }
        else { assertEquals(200, leave); assertEquals(409, record); assertEquals("CANCELLED", stateOf(id)); }
    }

    @Test
    void doubleCancelOfPendingIsStill204() throws Exception {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long id = send(a, b);
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        Future<Integer> f1 = pool.submit(() -> { gate.await(); return code(cancel(a, id)); });
        Future<Integer> f2 = pool.submit(() -> { gate.await(); return code(cancel(a, id)); });
        gate.countDown();
        assertEquals(200, f1.get(30, TimeUnit.SECONDS));
        assertEquals(200, f2.get(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals("CANCELLED", stateOf(id));
    }

    @Test
    void expiredInvitationCannotBeAnsweredOrCancelled() throws Exception {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long id = send(a, b);
        expire(id);
        assertEquals("INVITATION_EXPIRED", errorCode(accept(b, id)));
        assertEquals("INVITATION_EXPIRED", errorCode(reject(b, id)));
        assertEquals("INVITATION_EXPIRED", errorCode(cancel(a, id)));
        mvc.perform(post("/api/v1/invitations/" + id + "/accept").with(as(b.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVITATION_EXPIRED"));
        assertEquals("PENDING", stateOf(id)); // 아직 정리 전이어도 수락되지 않는다
        // 받은 목록에서 빠지고, 보낸 목록·한 건 보기에서는 만료로 보인다
        mvc.perform(get("/api/v1/invitations").with(as(b.getId())))
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/v1/invitations/sent").with(as(a.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].invitationId").value(id))
                .andExpect(jsonPath("$.data[0].status").value("EXPIRED"));
        mvc.perform(get("/api/v1/invitations/" + id).with(as(b.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("EXPIRED"))
                .andExpect(jsonPath("$.data.role").value("RECEIVED"));
        assertTrue(sweeper.sweep() >= 1);
        assertEquals("EXPIRED", stateOf(id));
    }

    @Test
    void reinviteAfterDeadlineWithoutWaitingForTheSweeper() {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long first = send(a, b);
        expire(first);
        long second = send(a, b); // 유일 인덱스·중복 검사에 걸리지 않는다
        assertNotEquals(first, second);
        assertEquals("EXPIRED", stateOf(first));
        assertEquals("PENDING", stateOf(second));
        accept(b, second).run();
        assertEquals("APPROVED", stateOf(second));
    }

    @Test
    void sweeperOnlyTouchesPendingPastDeadline() {
        var a = member("가"); var b = member("나"); var c = member("다");
        befriend(a, b); befriend(a, c);
        long due = send(a, b);
        long live = send(a, c);
        expire(due);
        sweeper.sweep();
        assertEquals("EXPIRED", stateOf(due));
        assertEquals("PENDING", stateOf(live));
        // 결정된 초대는 마감이 지나도 그대로
        accept(c, live).run();
        expire(live);
        sweeper.sweep();
        assertEquals("APPROVED", stateOf(live));
    }

    @Test
    void sentListShowsEveryStateNewestFirstWithinThirtyDays() throws Exception {
        var a = member("가"); var b = member("나"); var c = member("다"); var d = member("라");
        befriend(a, b); befriend(a, c); befriend(a, d);
        long rejected = send(a, b);
        reject(b, rejected).run();
        long cancelled = send(a, c);
        cancel(a, cancelled).run();
        long pending = send(a, d);
        long old = send(a, b);
        jdbc.update("update invitation set created_at = ?, status = 'REJECTED' where id = ?", LocalDateTime.now().minusDays(31), old);
        mvc.perform(get("/api/v1/invitations/sent").with(as(a.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].invitationId").value(pending))
                .andExpect(jsonPath("$.data[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data[0].inviteeName").value("라"))
                .andExpect(jsonPath("$.data[0].expiresAt").exists())
                .andExpect(jsonPath("$.data[0].hasMeeting").value(false))
                .andExpect(jsonPath("$.data[1].status").value("CANCELLED"))
                .andExpect(jsonPath("$.data[2].status").value("REJECTED"));
        // 받은 사람에게는 보낸 목록이 비어 있다
        mvc.perform(get("/api/v1/invitations/sent").with(as(d.getId())))
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/v1/invitations/sent")).andExpect(status().isUnauthorized());
    }

    @Test
    void receivedListCarriesTheDeadline() throws Exception {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        long id = send(a, b);
        mvc.perform(get("/api/v1/invitations").with(as(b.getId())))
                .andExpect(jsonPath("$.data[0].invitationId").value(id))
                .andExpect(jsonPath("$.data[0].expiresAt").exists())
                .andExpect(jsonPath("$.data[0].createdAt").exists());
    }

    @Test
    void singleInvitationIsVisibleOnlyToItsTwoMembers() throws Exception {
        var a = member("가"); var b = member("나"); var c = member("다");
        befriend(a, b);
        long id = send(a, b);
        mvc.perform(get("/api/v1/invitations/" + id).with(as(a.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("SENT"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.inviterName").value("가"))
                .andExpect(jsonPath("$.data.inviteeName").value("나"))
                .andExpect(jsonPath("$.data.message").value("점심 같이 먹자"));
        mvc.perform(get("/api/v1/invitations/" + id).with(as(b.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.role").value("RECEIVED"));
        mvc.perform(get("/api/v1/invitations/" + id).with(as(c.getId()))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/invitations/999999999").with(as(a.getId()))).andExpect(status().isNotFound());
        // 숫자 아닌 경로와 기존 경로는 그대로
        mvc.perform(get("/api/v1/invitations/accepted").with(as(a.getId()))).andExpect(status().isOk());
    }

    @Test
    void cancelAndResendIsCappedAtFivePerDay() {
        var a = member("가"); var b = member("나");
        befriend(a, b);
        for (int n = 0; n < 5; n++) {
            long id = send(a, b);
            cancel(a, id).run();
        }
        assertEquals("INVITATION_TOO_MANY", errorCode(() -> send(a, b)));
        // 하루가 지난 초대는 세지 않는다
        jdbc.update("update invitation set created_at = created_at - interval 25 hour where inviter_id=? and invitee_id=?",
                a.getId(), b.getId());
        assertEquals("PENDING", stateOf(send(a, b)));
    }
}
