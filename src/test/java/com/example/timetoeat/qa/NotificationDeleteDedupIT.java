package com.example.timetoeat.qa;

import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.infra.push.PushSender;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #402: 지운 알림이 다시 생기면 안 된다. 삭제가 행을 지우면 dedup_key 도 같이 사라져,
 * 1분마다 도는 약속 리마인더가 같은 알림과 푸시를 다시 만들었다(좋아요를 껐다 켜도 다시 생겼다).
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "notification.reminder.scheduler.enabled=false")
class NotificationDeleteDedupIT extends QaIntegrationSupport {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired NotificationTriggerRecorder recorder;
    @MockitoBean PushSender push;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private int count(long receiver, String type) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, receiver, type);
    }

    private long latest(long receiver, String type) {
        return jdbc.queryForObject("select max(id) from notification where receiver_id=? and type=?", Long.class, receiver, type);
    }

    @Test
    void deletedReminderIsNotCreatedAgainByNextRun() throws Exception {
        var now = LocalDateTime.now(SEOUL).withNano(0);
        var owner = member("리마인더주인"); var friend = member("리마인더친구");
        var soon = savePost(owner, 1, Status.CLOSED, now.minusHours(1), now.plusMinutes(20));
        participations.save(new ParticipationEntity(soon, friend));
        jdbc.update("insert into confirmed_meeting(post_id, restaurant) values (?, '덮밥집')", soon.getId());

        recorder.remindUpcoming();
        assertEquals(1, count(owner.getId(), "MEETING_REMINDER"));
        mvc.perform(delete("/api/v1/notifications/" + latest(owner.getId(), "MEETING_REMINDER")).with(as(owner.getId())))
                .andExpect(status().isNoContent());
        assertEquals(0, count(owner.getId(), "MEETING_REMINDER"));

        recorder.remindUpcoming(); // 1분 뒤 스케줄러
        recorder.remindUpcoming();

        assertEquals(0, count(owner.getId(), "MEETING_REMINDER"), "지운 리마인더가 다시 생겼다");
        assertEquals(1, count(friend.getId(), "MEETING_REMINDER"));
        verify(push, times(1)).send(eq(owner.getId()), any());
    }

    @Test
    void deletedLikeNotificationIsNotCreatedAgainByRelike() throws Exception {
        var author = member("좋아요작성자"); var fan = member("좋아요친구");
        befriend(author, fan); // 친구 글에만 좋아요할 수 있다
        mvc.perform(post("/api/v1/articles").with(as(author.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrl\":\"https://cdn.example.invalid/qa.jpg\",\"mealTime\":\"12:30:00\",\"method\":\"CAMERA\",\"taggedMemberIds\":[]}"))
                .andExpect(status().is2xxSuccessful());
        long article = jdbc.queryForObject("select max(id) from article where author_id=?", Long.class, author.getId());

        mvc.perform(post("/api/v1/articles/" + article + "/like").with(as(fan.getId()))).andExpect(status().isOk());
        waitFor(author.getId(), "POST_LIKED", 1);
        mvc.perform(delete("/api/v1/notifications/" + latest(author.getId(), "POST_LIKED")).with(as(author.getId())))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/articles/" + article + "/like").with(as(fan.getId()))).andExpect(status().isOk()); // 취소
        mvc.perform(post("/api/v1/articles/" + article + "/like").with(as(fan.getId()))).andExpect(status().isOk()); // 다시
        Thread.sleep(1_500); // 알림은 커밋 뒤 다른 스레드에서 만든다

        assertEquals(0, count(author.getId(), "POST_LIKED"), "지운 좋아요 알림이 다시 생겼다");
    }

    private void waitFor(long receiver, String type, int n) throws InterruptedException {
        for (int i = 0; i < 50 && count(receiver, type) < n; i++) Thread.sleep(100);
        assertEquals(n, count(receiver, type));
    }
}
