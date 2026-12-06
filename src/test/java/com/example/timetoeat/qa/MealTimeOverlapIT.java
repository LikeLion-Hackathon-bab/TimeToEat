package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** N-B1: 같은 시간대(앞뒤 2시간) 밥약은 한 사람당 하나. */
@AutoConfigureMockMvc
class MealTimeOverlapIT extends QaIntegrationSupport {

    @Autowired MockMvc mvc;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static LocalDateTime tomorrowNoon() {
        return LocalDateTime.now(ZoneId.of("Asia/Seoul")).toLocalDate().plusDays(1).atTime(12, 0);
    }

    private PostEntity recruit(MemberEntity owner, LocalDateTime meetingAt) {
        return savePost(owner, 4, Status.OPEN, LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusHours(2), meetingAt);
    }

    private org.springframework.test.web.servlet.ResultActions join(MemberEntity who, PostEntity p) throws Exception {
        return mvc.perform(post("/api/v1/participate/{id}", p.getId()).with(as(who)));
    }

    @Test
    void secondJoinInSameMealTimeIs409() throws Exception {
        var me = member("김도윤");
        var first = recruit(member("한지우"), tomorrowNoon());
        var close = recruit(member("최수아"), tomorrowNoon().plusMinutes(90));
        var apart = recruit(member("박하린"), tomorrowNoon().plusHours(2));
        join(me, first).andExpect(status().isOk());
        join(me, close).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("같은 시간대에 다른 밥약이 있습니다."));
        join(me, apart).andExpect(status().isOk()); // 정확히 2시간 떨어지면 된다
    }

    @Test
    void myOpenPostBlocksJoiningSameTimeButEmptyExpiredOneDoesNot() throws Exception {
        var me = member("이준서");
        recruit(me, tomorrowNoon());
        var other = recruit(member("윤서준"), tomorrowNoon().plusMinutes(30));
        join(me, other).andExpect(status().isConflict());

        var me2 = member("강예린");
        // 참여자 없이 만료된 내 공고는 밥약이 아니다
        savePost(me2, 4, Status.CLOSED, LocalDateTime.now(ZoneId.of("Asia/Seoul")).minusMinutes(1), tomorrowNoon());
        join(me2, other).andExpect(status().isOk());
    }

    @Test
    void canceledPostDoesNotCount() throws Exception {
        var me = member("조민혁");
        var canceled = recruit(member("김나연"), tomorrowNoon());
        join(me, canceled).andExpect(status().isOk());
        jdbc.update("update post set status='CANCELED' where id=?", canceled.getId());
        join(me, recruit(member("정우진"), tomorrowNoon())).andExpect(status().isOk());
    }

    @Test
    void approvingApplicantWhoJoinedAnotherMealIs409() throws Exception {
        var host = member("한지우"); var me = member("서예린");
        var approval = recruit(host, tomorrowNoon());
        jdbc.update("update post set approval_required = true where id=?", approval.getId());
        join(me, approval).andExpect(status().isOk()); // 신청만 된다
        join(me, recruit(member("최도현"), tomorrowNoon().plusMinutes(30))).andExpect(status().isOk());
        Long requestId = jdbc.queryForObject("select id from participation_request where post_id=? and member_id=?",
                Long.class, approval.getId(), me.getId());
        mvc.perform(post("/api/v1/posts/{p}/requests/{r}/approve", approval.getId(), requestId).with(as(host)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("같은 시간대에 다른 밥약이 있는 신청입니다."));
    }

    @Test
    void sameMemberJoiningTwoOverlappingPostsAtOnceGetsOnlyOne() throws Exception {
        var me = member("문가은");
        var a = recruit(member("오세훈"), tomorrowNoon());
        var b = recruit(member("배수지"), tomorrowNoon().plusMinutes(10));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        var codes = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
        for (var p : java.util.List.of(a, b)) pool.submit(() -> {
            start.await();
            codes.add(join(me, p).andReturn().getResponse().getStatus());
            return null;
        });
        start.countDown();
        pool.shutdown();
        pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS);
        org.junit.jupiter.api.Assertions.assertEquals(1, codes.stream().filter(c -> c == 200).count(), "codes=" + codes);
        org.junit.jupiter.api.Assertions.assertEquals(1, jdbc.queryForObject(
                "select count(*) from participation where member_id=?", Integer.class, me.getId()));
    }
}
