package com.example.timetoeat.qa;

import com.example.timetoeat.domain.block.service.BlockCommandService;
import com.example.timetoeat.domain.invitation.group.GroupInvitationService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 그룹 초대의 받는 사람끼리 차단. 보낼 때는 막지 않고(보낸 사람에게 남의 차단이 드러나지 않게),
 * 이미 수락한 사람과 차단 관계면 수락을 409 INVITATION_GROUP_UNAVAILABLE 로 거절한다. 차단한 쪽·당한 쪽 답이 같다.
 */
@AutoConfigureMockMvc
class GroupInvitationBlockIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired GroupInvitationService groups;
    @Autowired BlockCommandService blocks;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long invitationOf(long groupId, MemberEntity who) {
        return jdbc.queryForObject("select i.id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id=? and i.invitee_id=?", Long.class, groupId, who.getId());
    }

    private String stateOf(long invitationId) {
        return jdbc.queryForObject("select status from invitation where id=?", String.class, invitationId);
    }

    private String groupState(long groupId) {
        return jdbc.queryForObject("select status from invitation_group where id=?", String.class, groupId);
    }

    /** 수락 응답 본문(상태 코드 포함). */
    private String accept(MemberEntity who, long invitationId, int expected) throws Exception {
        return mvc.perform(post("/api/v1/invitations/" + invitationId + "/accept").with(as(who.getId())))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }

    /** 보낸 사람 a, 받는 사람 b·c·d(모두 a 의 친구). */
    private MemberEntity[] people() {
        var a = member("보냄"); var b = member("나"); var c = member("다"); var d = member("라");
        befriend(a, b); befriend(a, c); befriend(a, d);
        return new MemberEntity[]{a, b, c, d};
    }

    private long send(MemberEntity from, MemberEntity... to) {
        return groups.send(new MemberId(from.getId()), java.util.Arrays.stream(to).map(MemberEntity::getId).toList(), "점심", null);
    }

    @Test
    void sendingToBlockedPairStillWorksAndInviterSeesNothing() throws Exception {
        var p = people();
        blocks.block(p[1].getId(), p[2].getId());
        long groupId = send(p[0], p[1], p[2]); // 보낼 때 막으면 보낸 사람이 남의 차단을 안다
        assertEquals("OPEN", groupState(groupId));
        mvc.perform(get("/api/v1/invitations/groups/" + groupId).with(as(p[0].getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members.length()").value(2))
                .andExpect(jsonPath("$.data.members[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.members[1].status").value("PENDING"));
    }

    @Test
    void secondAccepterIsRefusedWithTheSameAnswerWhicheverSideBlocked() throws Exception {
        // 1) 먼저 수락한 b 가 c 를 차단 → c(차단당한 쪽) 수락 거절
        var p = people();
        blocks.block(p[1].getId(), p[2].getId());
        long g1 = send(p[0], p[1], p[2], p[3]);
        accept(p[1], invitationOf(g1, p[1]), 200);
        String blockedSide = accept(p[2], invitationOf(g1, p[2]), 409);
        assertEquals("PENDING", stateOf(invitationOf(g1, p[2])), "거절된 수락은 아무것도 바꾸지 않는다");
        accept(p[3], invitationOf(g1, p[3]), 200); // 차단과 무관한 사람은 그대로

        // 2) 나중에 수락하는 c 가 b 를 차단 → c(차단한 쪽) 수락 거절
        var q = people();
        blocks.block(q[2].getId(), q[1].getId());
        long g2 = send(q[0], q[1], q[2]);
        accept(q[1], invitationOf(g2, q[1]), 200);
        String blockerSide = accept(q[2], invitationOf(g2, q[2]), 409);

        assertTrue(blockedSide.contains("INVITATION_GROUP_UNAVAILABLE"), blockedSide);
        assertEquals(blockedSide, blockerSide, "차단한 쪽·당한 쪽 답이 같아야 한다");
        assertFalse(blockedSide.contains("차단"), blockedSide);
    }

    @Test
    void refusedPersonCanStillDeclineAndGroupConfirmsWithoutThem() throws Exception {
        var p = people();
        blocks.block(p[1].getId(), p[2].getId());
        long groupId = send(p[0], p[1], p[2]);
        accept(p[1], invitationOf(groupId, p[1]), 200);
        accept(p[2], invitationOf(groupId, p[2]), 409);
        mvc.perform(post("/api/v1/invitations/" + invitationOf(groupId, p[2]) + "/reject").with(as(p[2].getId())))
                .andExpect(status().is2xxSuccessful());
        assertEquals("CONFIRMED", groupState(groupId), "모두 답했으니 수락한 b 와 확정");
        assertEquals(List.of("APPROVED", "REJECTED"),
                List.of(stateOf(invitationOf(groupId, p[1])), stateOf(invitationOf(groupId, p[2]))));
    }

    @Test
    void blockWithSomeoneWhoOnlyPendsDoesNotStopAccepting() throws Exception {
        // 차단 상대가 아직 답하지 않았으면 먼저 수락하는 사람은 된다. 상대가 나중에 수락하려 하면 그때 거절된다.
        var p = people();
        blocks.block(p[1].getId(), p[2].getId());
        long groupId = send(p[0], p[1], p[2]);
        accept(p[2], invitationOf(groupId, p[2]), 200);
        accept(p[1], invitationOf(groupId, p[1]), 409);
    }
}
