package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.application.port.in.usecase.InvitationUseCase;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.invitation.group.GroupInvitationService;
import com.example.timetoeat.domain.invitation.group.GroupInvitationSweeper;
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
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #399: 그룹 초대. 보내기, 부분 수락, 지금 확정, 마감, 늦은 수락, 나가기, 결과 저장, 재전송. */
@AutoConfigureMockMvc
class GroupInvitationIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired InvitationUseCase invitations;
    @Autowired GroupInvitationService groups;
    @Autowired GroupInvitationSweeper sweeper;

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

    private long send(MemberEntity from, MemberEntity... to) {
        return groups.send(new MemberId(from.getId()), java.util.Arrays.stream(to).map(MemberEntity::getId).toList(), "다 같이 점심", null);
    }

    private long invitationOf(long groupId, MemberEntity who) {
        return jdbc.queryForObject("select i.id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id=? and i.invitee_id=?", Long.class, groupId, who.getId());
    }

    private String groupState(long groupId) {
        return jdbc.queryForObject("select status from invitation_group where id=?", String.class, groupId);
    }

    private String stateOf(long invitationId) {
        return jdbc.queryForObject("select status from invitation where id=?", String.class, invitationId);
    }

    private Runnable accept(MemberEntity who, long invitationId) {
        return () -> invitations.acceptInvitation(new MemberId(who.getId()), new InvitationId(invitationId));
    }

    private Runnable reject(MemberEntity who, long invitationId) {
        return () -> invitations.rejectInvitation(new MemberId(who.getId()), new InvitationId(invitationId));
    }

    /** 한 시험 안에서는 같은 약속 시각을 쓴다. 부를 때마다 now() 를 쓰면 초가 넘어가는 순간 '다른 값'(409)이 된다. */
    private final String resultAt = java.time.OffsetDateTime.now().plusDays(1).withNano(0).toString();

    private int postResult(long groupId, String restaurant) throws Exception {
        String when = resultAt;
        int s = mvc.perform(post("/api/v1/meetings/invitation-groups/" + groupId + "/result")
                        .contentType(MediaType.APPLICATION_JSON).header("X-Room-Key", ROOM_KEY)
                        .content("{\"meetingAt\":\"" + when + "\",\"location\":\"강남역\",\"restaurant\":\"" + restaurant + "\"}"))
                .andReturn().getResponse().getStatus();
        return s == 204 ? 200 : s;
    }

    private void expireGroup(long groupId) {
        var past = LocalDateTime.now().minusSeconds(1);
        jdbc.update("update invitation_group set expires_at=? where id=?", past, groupId);
        jdbc.update("update invitation i join invitation_group_member gm on gm.invitation_id=i.id set i.expires_at=? where gm.group_id=?",
                past, groupId);
    }

    @Test
    void sendCreatesOneInvitationPerFriendWithTheSameDeadline() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        var res = mvc.perform(post("/api/v1/invitations/groups/send").with(as(a.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inviteeIds\":[" + b.getId() + "," + j.getId() + "],\"message\":\"다 같이\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long groupId = com.jayway.jsonpath.JsonPath.<Number>read(res, "$.data.groupId").longValue();
        assertEquals("OPEN", groupState(groupId));
        assertEquals(1, jdbc.queryForObject("select count(distinct i.expires_at) from invitation i join invitation_group_member gm "
                + "on gm.invitation_id=i.id where gm.group_id=?", Integer.class, groupId));
        assertEquals("PENDING", stateOf(invitationOf(groupId, b)));
        // 받은 목록·초대 한 건에 groupId 가 붙는다
        mvc.perform(get("/api/v1/invitations").with(as(b.getId())))
                .andExpect(jsonPath("$.data[0].groupId").value(groupId));
        mvc.perform(get("/api/v1/invitations/groups/" + groupId).with(as(j.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("RECEIVED"))
                .andExpect(jsonPath("$.data.myInvitationId").value(invitationOf(groupId, j)))
                .andExpect(jsonPath("$.data.members.length()").value(2));
        // 수락 전에는 1:1 방이 없다
        verify(socket, never()).ensureInvitation(any(), any(), any());
    }

    @Test
    void sizeFriendshipAndDuplicateRules() {
        var a = member("가"); var b = member("나"); var j = member("다"); var c = member("라");
        befriend(a, b); befriend(a, j);
        assertEquals("INVITATION_GROUP_SIZE", errorCode(() -> send(a, b)));
        assertEquals(400, code(() -> groups.send(new MemberId(a.getId()), List.of(b.getId(), b.getId()), "", null)));
        assertEquals(400, code(() -> groups.send(new MemberId(a.getId()), List.of(b.getId(), a.getId()), "", null)));
        assertEquals("INVITATION_NOT_FRIEND", errorCode(() -> send(a, b, c)));
        send(a, b, j);
        // 이미 대기 중인 친구가 있으면 아무것도 보내지 않는다
        var k = member("마"); befriend(a, k);
        assertEquals("INVITATION_ALREADY_PENDING", errorCode(() -> send(a, b, k)));
        assertEquals(0, jdbc.queryForObject("select count(*) from invitation where invitee_id=?", Integer.class, k.getId()));
    }

    @Test
    void sameIdempotencyKeyReturnsTheSameGroup() {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long first = groups.send(new MemberId(a.getId()), List.of(b.getId(), j.getId()), "점심", "key-1");
        long again = groups.send(new MemberId(a.getId()), List.of(b.getId(), j.getId()), "점심", "key-1");
        assertEquals(first, again);
        assertEquals(2, jdbc.queryForObject("select count(*) from invitation where inviter_id=?", Integer.class, a.getId()));
    }

    @Test
    void earlyConfirmKeepsOnlyAcceptersAndEndsTheRest() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다"); var k = member("라");
        befriend(a, b); befriend(a, j); befriend(a, k);
        long g = send(a, b, j, k);
        accept(b, invitationOf(g, b)).run();
        reject(j, invitationOf(g, j)).run();
        assertEquals("OPEN", groupState(g)); // k 가 아직 답하지 않았다
        // 받은 사람은 확정할 수 없다
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/confirm").with(as(b.getId()))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/confirm").with(as(a.getId()))).andExpect(status().isNoContent());
        assertEquals("CONFIRMED", groupState(g));
        assertEquals("EXPIRED", stateOf(invitationOf(g, k)));
        // 늦은 수락은 받지 않는다
        assertEquals("INVITATION_GROUP_CLOSED", errorCode(accept(k, invitationOf(g, k))));
        // 수락한 b 와 보낸 a 만 방에 들어간다. j(거절), k(미응답)는 404
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/enter").with(as(b.getId()))).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/enter").with(as(j.getId()))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/enter").with(as(k.getId()))).andExpect(status().isNotFound());
        verify(socket, atLeastOnce()).ensureInvitationRoom(eq("g" + g), argThat(p -> p.size() == 2), any());
        // 1:1 방 입장 주소로는 못 들어간다
        mvc.perform(post("/api/v1/invitations/" + invitationOf(g, b) + "/enter").with(as(b.getId()))).andExpect(status().isNotFound());
    }

    @Test
    void confirmNeedsAtLeastOneAcceptance() {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        assertEquals("INVITATION_GROUP_NO_ACCEPT", errorCode(() -> groups.confirm(a.getId(), g)));
        assertEquals("OPEN", groupState(g));
    }

    @Test
    void allAnsweredConfirmsAtOnceAndAllRejectedCloses() {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        accept(j, invitationOf(g, j)).run();
        assertEquals("CONFIRMED", groupState(g));

        var c = member("라"); var d = member("마");
        befriend(a, c); befriend(a, d);
        long g2 = send(a, c, d);
        reject(c, invitationOf(g2, c)).run();
        reject(d, invitationOf(g2, d)).run();
        assertEquals("CLOSED", groupState(g2));
        assertEquals("NO_ACCEPT", jdbc.queryForObject("select close_reason from invitation_group where id=?", String.class, g2));
    }

    @Test
    void deadlineConfirmsWithAcceptersOrClosesWithNone() {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        long g2;
        var c = member("라"); var d = member("마");
        befriend(a, c); befriend(a, d);
        g2 = send(a, c, d);
        expireGroup(g); expireGroup(g2);
        assertTrue(sweeper.sweep() >= 2);
        assertEquals("CONFIRMED", groupState(g));
        assertEquals("EXPIRED", stateOf(invitationOf(g, j)));
        assertEquals("CLOSED", groupState(g2));
        // 마감 정확히 지난 뒤의 수락은 409
        assertEquals(409, code(accept(j, invitationOf(g, j))));
    }

    /** 늦은 수락과 지금 확정이 동시에 와도 결과가 한쪽으로 맞는다(E03). */
    @RepeatedTest(8)
    void lateAcceptAndConfirmRace() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        long jid = invitationOf(g, j);
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        Future<Integer> fa = pool.submit(() -> { gate.await(); return code(accept(j, jid)); });
        Future<Integer> fc = pool.submit(() -> { gate.await(); return code(() -> groups.confirm(a.getId(), g)); });
        gate.countDown();
        int acc = fa.get(30, TimeUnit.SECONDS), conf = fc.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals("CONFIRMED", groupState(g));
        assertEquals(200, conf);
        if (acc == 200) assertEquals("APPROVED", stateOf(jid));
        else { assertEquals(409, acc); assertEquals("EXPIRED", stateOf(jid)); }
        // 방 명단은 그룹 상태와 같다
        int roster = jdbc.queryForObject("select count(*) from invitation i join invitation_group_member gm on gm.invitation_id=i.id "
                + "where gm.group_id=? and i.status='APPROVED'", Integer.class, g);
        assertEquals(acc == 200 ? 2 : 1, roster);
    }

    @Test
    void memberLeavesThenLastLeaverDissolves() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        accept(j, invitationOf(g, j)).run();
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/leave").with(as(b.getId()))).andExpect(status().isNoContent());
        assertEquals("CANCELLED", stateOf(invitationOf(g, b)));
        assertEquals("CONFIRMED", groupState(g));
        verify(socket).leaveInvitationGroup(g, b.getId(), false);
        // 1:1 취소 주소로 와도 그룹 나가기로 처리된다. 마지막 수락자라 해산
        mvc.perform(post("/api/v1/invitations/" + invitationOf(g, j) + "/cancel").with(as(j.getId()))).andExpect(status().isNoContent());
        assertEquals("CLOSED", groupState(g));
        verify(socket).leaveInvitationGroup(g, j.getId(), true);
        assertEquals(409, postResult(g, "초밥집"));
    }

    @Test
    void resultIsStoredOnceAndShowsForTheRosterOnly() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        groups.confirm(a.getId(), g);
        assertEquals(200, postResult(g, "초밥집"));
        assertEquals(200, postResult(g, "초밥집")); // 같은 값 재전송
        assertEquals(409, postResult(g, "국밥집")); // 다른 값
        mvc.perform(get("/api/v1/meetings").with(as(b.getId())))
                .andExpect(jsonPath("$.data[0].type").value("INVITATION_GROUP"))
                .andExpect(jsonPath("$.data[0].participants.length()").value(2));
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(a.getId()))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(j.getId()))).andExpect(status().isNotFound());
        // 결과가 저장된 뒤에는 나갈 수 없다
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/leave").with(as(b.getId()))).andExpect(status().isConflict());
        // 보낸 목록에는 그룹과 약속 여부가 보인다
        mvc.perform(get("/api/v1/invitations/sent").with(as(a.getId())))
                .andExpect(jsonPath("$.data[?(@.inviteeId == " + b.getId() + ")].hasMeeting").value(true))
                .andExpect(jsonPath("$.data[0].groupId").value(g));
        // 열쇠 없이는 결과를 못 쓴다
        mvc.perform(post("/api/v1/meetings/invitation-groups/" + g + "/result").contentType(MediaType.APPLICATION_JSON)
                .header("X-Room-Key", "wrong").content("{\"meetingAt\":\"2030-01-01T12:00:00+09:00\",\"location\":\"a\",\"restaurant\":\"b\"}"))
                .andExpect(status().isForbidden());
    }

    /** 그룹 밥약도 확정한 식당 위치를 상세에 싣는다(#470). */
    @Test
    void groupResultPlaceIsShownInDetail() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        groups.confirm(a.getId(), g);
        mvc.perform(post("/api/v1/meetings/invitation-groups/" + g + "/result")
                        .contentType(MediaType.APPLICATION_JSON).header("X-Room-Key", ROOM_KEY)
                        .content("{\"meetingAt\":\"" + resultAt + "\",\"location\":\"강남역\",\"restaurant\":\"초밥집\","
                                + "\"restaurantPlace\":{\"placeId\":\"77\",\"lat\":37.498,\"lng\":127.028}}"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(b.getId())))
                .andExpect(jsonPath("$.data.restaurantPlace.placeId").value("77"))
                .andExpect(jsonPath("$.data.restaurantPlace.lat").value(37.498));
        assertEquals(1, jdbc.queryForObject("select count(*) from meeting_place where kind='INVITATION_GROUP' and ref_id=?",
                Integer.class, g));
    }

    @Test
    void senderCancelsWholeGroupBeforeConfirm() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/cancel").with(as(j.getId()))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/cancel").with(as(a.getId()))).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/invitations/groups/" + g + "/cancel").with(as(a.getId()))).andExpect(status().isNoContent());
        assertEquals("CLOSED", groupState(g));
        assertEquals("CANCELLED", stateOf(invitationOf(g, b)));
        assertEquals("CANCELLED", stateOf(invitationOf(g, j)));
        // 다른 사람은 그룹을 볼 수도 없다
        var x = member("바");
        mvc.perform(get("/api/v1/invitations/groups/" + g).with(as(x.getId()))).andExpect(status().isNotFound());
    }

    @Test
    void groupMembersSeeEachOthersAllergiesWhileActive() {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        var k = member("라"); befriend(a, k);
        long g = send(a, b, j, k);
        var policy = ctx.getBean(com.example.timetoeat.domain.member.service.AllergyVisibility.class);
        // 받기만 해서는 친구 아닌 다른 받은 사람의 알레르기를 볼 수 없다(리뷰 S3)
        assertFalse(policy.canSee(b.getId(), j.getId()));
        accept(b, invitationOf(g, b)).run();
        assertFalse(policy.canSee(b.getId(), j.getId()));
        accept(j, invitationOf(g, j)).run();
        assertTrue(policy.canSee(b.getId(), j.getId()));
        assertFalse(policy.canSee(b.getId(), k.getId()));
    }

    @Test
    void senderRemovesOneAcceptedFriendBeforeConfirmButNotAfter() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다"); var k = member("라");
        befriend(a, b); befriend(a, j); befriend(a, k);
        long g = send(a, b, j, k);
        accept(b, invitationOf(g, b)).run();
        accept(j, invitationOf(g, j)).run();
        // 1:1 취소 주소로 한 명만 뺀다. 그룹은 그대로 답을 받는다(리뷰 S2)
        mvc.perform(post("/api/v1/invitations/" + invitationOf(g, b) + "/cancel").with(as(a.getId()))).andExpect(status().isNoContent());
        assertEquals("CANCELLED", stateOf(invitationOf(g, b)));
        assertEquals("OPEN", groupState(g));
        assertEquals("PENDING", stateOf(invitationOf(g, k)));
        groups.confirm(a.getId(), g);
        mvc.perform(post("/api/v1/invitations/" + invitationOf(g, j) + "/cancel").with(as(a.getId()))).andExpect(status().isConflict());
        assertEquals("APPROVED", stateOf(invitationOf(g, j)));
    }

    @Test
    void sameKeyWithOtherFriendsIsRejected() {
        var a = member("가"); var b = member("나"); var j = member("다"); var k = member("라");
        befriend(a, b); befriend(a, j); befriend(a, k);
        groups.send(new MemberId(a.getId()), List.of(b.getId(), j.getId()), "점심", "key-2");
        assertEquals(409, code(() -> groups.send(new MemberId(a.getId()), List.of(b.getId(), k.getId()), "점심", "key-2")));
    }

    @Test
    void oneToOneResultAddressRefusesGroupInvitations() throws Exception {
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        int s = mvc.perform(post("/api/v1/meetings/invitations/" + invitationOf(g, b) + "/result")
                        .contentType(MediaType.APPLICATION_JSON).header("X-Room-Key", ROOM_KEY)
                        .content("{\"meetingAt\":\"2030-01-01T12:00:00+09:00\",\"location\":\"a\",\"restaurant\":\"b\"}"))
                .andReturn().getResponse().getStatus();
        assertEquals(409, s);
    }

    @Test
    void withdrawalCleansUpGroups() {
        var cleanup = ctx.getBean(com.example.timetoeat.domain.member.service.WithdrawalActivityCleanup.class);
        // 보낸 사람이 탈퇴: 확정된 그룹(결과 전)은 해산
        var a = member("가"); var b = member("나"); var j = member("다");
        befriend(a, b); befriend(a, j);
        long g = send(a, b, j);
        accept(b, invitationOf(g, b)).run();
        groups.confirm(a.getId(), g);
        assertTrue(cleanup.run(a.getId()));
        assertEquals("CLOSED", groupState(g));
        assertEquals("CANCELLED", stateOf(invitationOf(g, b)));
        verify(socket).leaveInvitationGroup(g, a.getId(), true);

        // 받은 사람이 탈퇴: 남은 친구가 이미 답했으면 바로 확정
        var c = member("라"); var d = member("마"); var e = member("바");
        befriend(c, d); befriend(c, e);
        long g2 = send(c, d, e);
        accept(e, invitationOf(g2, e)).run();
        assertTrue(cleanup.run(d.getId()));
        assertEquals("CANCELLED", stateOf(invitationOf(g2, d)));
        assertEquals("CONFIRMED", groupState(g2));

        // 결과가 저장된 그룹의 수락자가 탈퇴해도 끝난 밥약은 그대로
        var f = member("사"); var h = member("아"); var i = member("자");
        befriend(f, h); befriend(f, i);
        long g3 = send(f, h, i);
        accept(h, invitationOf(g3, h)).run();
        groups.confirm(f.getId(), g3);
        jdbc.update("insert into confirmed_invitation_group_meeting(group_id, meeting_at, location, restaurant) values (?, ?, 'a', 'b')",
                g3, LocalDateTime.now().plusDays(1));
        assertTrue(cleanup.run(h.getId()));
        assertEquals("APPROVED", stateOf(invitationOf(g3, h)));
    }

    @Autowired org.springframework.context.ApplicationContext ctx;
}
