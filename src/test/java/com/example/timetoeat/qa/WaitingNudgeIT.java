package com.example.timetoeat.qa;

import com.example.timetoeat.domain.block.service.BlockCommandService;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationEntity;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 대기실 재촉 알림: 같은 대기실 명단에게만, 열린 대기실에서만, 차단한 사이는 빼고, 같은 사람에게 5분에 한 번. */
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "QA_IT", matches = "1")
@TestPropertySource(properties = "notification.reminder.scheduler.enabled=false")
class WaitingNudgeIT extends QaQueueListenerSupport {

    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired InvitationRepository invitations;
    @Autowired BlockCommandService blocks;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private ResultActions nudge(MemberEntity from, String kind, long id, Long... targets) throws Exception {
        String ids = List.of(targets).stream().map(String::valueOf).collect(Collectors.joining(","));
        return mvc.perform(post("/api/v1/meetings/waiting/" + kind + "/" + id + "/nudge").with(as(from.getId()))
                .contentType(MediaType.APPLICATION_JSON).content("{\"targets\":[" + ids + "]}"));
    }

    private List<Map<String, Object>> nudges(long receiver) {
        return jdbc.queryForList("select title, body, url, dedup_key from notification where receiver_id=? and type='WAITING_NUDGE' order by id",
                receiver);
    }

    private PostEntityRoom closedRoom(MemberEntity owner, MemberEntity... joined) {
        var p = savePost(owner, joined.length, Status.CLOSED, LocalDateTime.now().plusHours(1), LocalDateTime.now().plusDays(1));
        for (var m : joined) participations.save(new ParticipationEntity(p, m));
        return new PostEntityRoom(p.getId());
    }

    private record PostEntityRoom(long id) {}

    @Test
    void ownerNudgesLateFriendOnceInFiveMinutes() throws Exception {
        var owner = member("도하준"); var late = member("류지안"); var here = member("남궁별");
        var room = closedRoom(owner, late, here);

        nudge(owner, "announcement", room.id(), late.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sent").value(1)).andExpect(jsonPath("$.data.waiting").value(0));
        var n = nudges(late.getId());
        assertEquals(1, n.size());
        assertEquals("친구가 대기실에서 기다리고 있어요", n.get(0).get("title"));
        assertEquals("도하준님이 기다리고 있어요. 대기실에 들어와 함께 정해요.", n.get(0).get("body"));
        assertEquals("/announcement/waiting/" + room.id(), n.get(0).get("url"));

        // 다른 사람이 바로 또 눌러도 같은 사람에게는 5분 안에 다시 가지 않는다
        nudge(here, "announcement", room.id(), late.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sent").value(0)).andExpect(jsonPath("$.data.waiting").value(1));
        assertEquals(1, nudges(late.getId()).size());

        // 5분이 지나면 다시 보낼 수 있다
        jdbc.update("update notification set created_at=? where receiver_id=? and type='WAITING_NUDGE'",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(6)), late.getId());
        nudge(here, "announcement", room.id(), late.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sent").value(1));
        assertEquals(2, nudges(late.getId()).size());
        assertEquals(0, nudges(owner.getId()).size());
    }

    @Test
    void onlyRosterOfOpenRoomAndNotBlocked() throws Exception {
        var owner = member("표서우"); var friend = member("하윤슬"); var stranger = member("탁도윤");
        var room = closedRoom(owner, friend);

        // 명단 밖 사람이 보내면 대기실이 없는 것처럼 404, 명단 밖 사람에게 보내면 400
        nudge(stranger, "announcement", room.id(), friend.getId()).andExpect(status().isNotFound());
        nudge(owner, "announcement", room.id(), stranger.getId()).andExpect(status().isBadRequest());
        nudge(owner, "announcement", room.id(), owner.getId()).andExpect(status().isBadRequest());
        assertEquals(0, nudges(stranger.getId()).size());
        assertEquals(0, nudges(friend.getId()).size());

        // 서로 차단한 사이면 보내지 않는다(어느 쪽이 막았든)
        blocks.block(friend.getId(), owner.getId());
        nudge(owner, "announcement", room.id(), friend.getId()).andExpect(status().isBadRequest());
        assertEquals(0, nudges(friend.getId()).size());

        // 모집 중(대기실 전) 공고, 확정된 대기실은 404
        var open = openPost(owner, 2);
        participations.save(new ParticipationEntity(open, stranger));
        nudge(owner, "announcement", open.getId(), stranger.getId()).andExpect(status().isNotFound());
        var other = member("편하람");
        var confirmed = closedRoom(owner, other);
        jdbc.update("insert into confirmed_meeting(post_id, restaurant, status) values (?, ?, 'CONFIRMED')", confirmed.id(), "{}");
        nudge(owner, "announcement", confirmed.id(), other.getId()).andExpect(status().isNotFound());
        nudge(owner, "nope", room.id(), friend.getId()).andExpect(status().isNotFound());
        assertEquals(0, nudges(other.getId()).size());
    }

    @Test
    void invitationAndGroupRooms() throws Exception {
        var inviter = member("석주원"); var invitee = member("옥나래");
        long inv = invitations.save(new InvitationEntity(null, inviter, invitee, "밥", InvitationStatus.APPROVED, LocalDateTime.now())).getId();
        nudge(invitee, "invitation", inv, inviter.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.sent").value(1));
        assertEquals("/invitation/waiting/" + inv, nudges(inviter.getId()).get(0).get("url"));

        var pending = member("곽시온");
        long notYet = invitations.save(new InvitationEntity(null, inviter, pending, "밥", InvitationStatus.PENDING, LocalDateTime.now())).getId();
        nudge(inviter, "invitation", notYet, pending.getId()).andExpect(status().isNotFound());

        var host = member("반다온"); var a = member("어진우"); var b = member("제하은");
        LocalDateTime now = LocalDateTime.now().withNano(0);
        jdbc.update("insert into invitation_group(inviter_id, message, status, created_at, expires_at) values (?,?,?,?,?)",
                host.getId(), "밥", "CONFIRMED", Timestamp.valueOf(now), Timestamp.valueOf(now.plusHours(3)));
        long g = jdbc.queryForObject("select max(id) from invitation_group", Long.class);
        for (var who : List.of(a, b)) {
            jdbc.update("insert into invitation(inviter_id,invitee_id,status,message,created_at,expires_at) values (?,?,?,?,?,?)",
                    host.getId(), who.getId(), "APPROVED", "밥", Timestamp.valueOf(now), Timestamp.valueOf(now.plusHours(3)));
            long i = jdbc.queryForObject("select max(id) from invitation", Long.class);
            jdbc.update("insert into invitation_group_member(invitation_id, group_id) values (?, ?)", i, g);
        }
        nudge(a, "group", g, host.getId(), b.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.sent").value(2));
        assertEquals("/invitation/waiting/g" + g, nudges(b.getId()).get(0).get("url"));
        assertEquals("/invitation/waiting/g" + g, nudges(host.getId()).get(0).get("url"));
    }
}
