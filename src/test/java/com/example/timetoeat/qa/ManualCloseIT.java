package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** #478 작성자가 인원이 다 차기 전에 모집을 마감할 때의 규칙. */
@AutoConfigureMockMvc
class ManualCloseIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;

    @MockitoSpyBean RabbitTemplate rabbit;

    @BeforeEach void stubBroker() {
        reset(socket);
        doNothing().when(rabbit).send(anyString(), anyString(), any(Message.class));
    }

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static LocalDateTime seoulNow() { return LocalDateTime.now(ZoneId.of("Asia/Seoul")).withNano(0); }

    private PostEntity recruit(MemberEntity owner, int target) {
        var now = seoulNow();
        return savePost(owner, target, Status.OPEN, now.plusHours(2), now.plusDays(1));
    }

    private ResultActions close(MemberEntity who, long id) throws Exception {
        return mvc.perform(post("/api/v1/posts/{id}/close", id).with(as(who)));
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("select status from post where id=?", String.class, id);
    }

    private String reasonOf(long id) {
        return jdbc.queryForObject("select close_reason from post where id=?", String.class, id);
    }

    /** 마감 이벤트(대기실 열기, 매칭 알림)는 커밋 뒤 브로커로 나간다. 보내는 순간만 보고 실제로는 보내지 않는다. */
    private void expectClosedEvent(long postId, org.mockito.verification.VerificationMode mode) {
        verify(rabbit, mode).send(anyString(), eq("post.event.closed"), argThat((Message m) ->
                new String(m.getBody(), java.nio.charset.StandardCharsets.UTF_8).contains("\"postId\":{\"id\":" + postId + "}")));
    }

    private int notifications(long receiver, String type) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, receiver, type);
    }

    /** 알림은 커밋 뒤 따로 만든다. 최대 5초 기다린다. */
    private int waitNotifications(long receiver, String type, int want) throws InterruptedException {
        int n = 0;
        for (int i = 0; i < 50; i++) {
            n = notifications(receiver, type);
            if (n >= want) return n;
            Thread.sleep(100);
        }
        return n;
    }

    @Test
    void cannotCloseWithoutParticipants() throws Exception {
        var owner = member("혼자");
        var p = recruit(owner, 3);
        close(owner, p.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("참여한 친구가 없어 마감할 수 없어요. 공고를 취소해 주세요."));
        assertEquals("OPEN", statusOf(p.getId()));
        Thread.sleep(500);
        expectClosedEvent(p.getId(), never()); // 대기실을 만들지 않는다
    }

    @Test
    void closesBeforeFullWithOneParticipantAndOpensTheRoom() throws Exception {
        var owner = member("작성");
        var friend = member("참여");
        var p = recruit(owner, 4);
        participations.save(new ParticipationEntity(p, friend));

        close(owner, p.getId()).andExpect(status().isOk());

        assertEquals("CLOSED", statusOf(p.getId()));
        assertEquals("MANUAL", reasonOf(p.getId()));
        expectClosedEvent(p.getId(), timeout(10_000)); // 대기실을 열고 매칭 알림을 보내는 이벤트
        // 마감되면 더 신청할 수 없다
        var late = member("늦음");
        mvc.perform(post("/api/v1/participate/{id}", p.getId()).with(as(late))).andExpect(status().isConflict());
        assertEquals(1, participationRows(p.getId()));
        // 두 번 누르면 409
        close(owner, p.getId()).andExpect(status().isConflict());
    }

    @Test
    void pendingRequestsAreClosedAndRequestersAreTold() throws Exception {
        var owner = member("승인제");
        var friend = member("참여");
        var waiting = member("대기");
        var p = recruit(owner, 4);
        jdbc.update("update post set approval_required=1 where id=?", p.getId());
        participations.save(new ParticipationEntity(p, friend));
        mvc.perform(post("/api/v1/participate/{id}", p.getId()).with(as(waiting)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));

        close(owner, p.getId()).andExpect(status().isOk());

        assertEquals("REJECTED", jdbc.queryForObject(
                "select status from participation_request where post_id=? and member_id=?", String.class, p.getId(), waiting.getId()));
        assertEquals(1, waitNotifications(waiting.getId(), "JOIN_REJECTED", 1));
        assertEquals("참가 신청이 마감됐어요", jdbc.queryForObject(
                "select title from notification where receiver_id=? and type='JOIN_REJECTED'", String.class, waiting.getId()));
        assertEquals(1, participationRows(p.getId()), "대기 신청은 참여로 바뀌지 않는다");
    }

    @Test
    void othersAndExpiredPostsCannotBeClosed() throws Exception {
        var owner = member("작성");
        var friend = member("참여");
        var p = recruit(owner, 3);
        participations.save(new ParticipationEntity(p, friend));
        close(friend, p.getId()).andExpect(status().isForbidden());

        var now = seoulNow();
        var expired = savePost(owner, 3, Status.OPEN, now.minusSeconds(5), now.plusDays(1));
        participations.save(new ParticipationEntity(expired, friend));
        close(owner, expired.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("모집 시간이 끝난 공고입니다."));
        assertEquals("OPEN", statusOf(expired.getId()), "만료는 스케줄러가 EXPIRED로 닫는다");
    }

}
