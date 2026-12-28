package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #826 관리자 문의 답변: 관리자만, 목록 순서, 답변 적기·고치기, 처음 한 번만 알림, 입력 검사. */
@AutoConfigureMockMvc
class AdminInquiryIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private RequestPostProcessor as(MemberEntity m, Role role) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), role));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private MemberEntity admin(String name) {
        var m = member(name);
        jdbc.update("update member set role='ROLE_ADMIN' where id=?", m.getId());
        return members.findById(m.getId()).orElseThrow();
    }

    private long inquiry(MemberEntity who, String title) throws Exception {
        String body = json.writeValueAsString(java.util.Map.of("category", "BUG", "title", title,
                "content", "사진을 올리면 앱이 멈춰요. 확인 부탁드려요."));
        String r = mvc.perform(post("/api/v1/inquiries").with(as(who, Role.ROLE_MEMBER))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(r).path("data").path("id").asLong();
    }

    private org.springframework.test.web.servlet.ResultActions answer(MemberEntity who, Role role, long id, String text) throws Exception {
        return mvc.perform(put("/api/v1/admin/inquiries/{id}/answer", id).with(as(who, role))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("answer", text))));
    }

    private int notifications(MemberEntity receiver) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type='INQUIRY_ANSWERED'",
                Integer.class, receiver.getId());
    }

    private int awaitNotifications(MemberEntity receiver, int want) throws InterruptedException {
        int n = 0;
        for (int i = 0; i < 50 && (n = notifications(receiver)) < want; i++) Thread.sleep(100);
        return n;
    }

    /** 다른 시험이 남긴 문의가 많아도 보이게 모든 쪽을 넘겨 가며 모은다. */
    private List<Long> listedIds(MemberEntity adm, String status) throws Exception {
        var ids = new ArrayList<Long>();
        for (int page = 0; page < 100; page++) {
            var req = get("/api/v1/admin/inquiries").param("size", "100").param("page", String.valueOf(page))
                    .with(as(adm, Role.ROLE_ADMIN));
            if (status != null) req = req.param("status", status);
            String r = mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var content = json.readTree(r).path("data").path("content");
            if (content.isEmpty()) break;
            content.forEach(n -> ids.add(n.path("id").asLong()));
        }
        return ids;
    }

    @Test
    void onlyAdminsReachInquiryAdminApi() throws Exception {
        var user = member("문의만하는사람");
        long id = inquiry(user, "로그인이 안 돼요");
        mvc.perform(get("/api/v1/admin/inquiries").with(as(user, Role.ROLE_MEMBER))).andExpect(status().isForbidden());
        answer(user, Role.ROLE_MEMBER, id, "제가 답할게요").andExpect(status().isForbidden());
        // 토큰엔 관리자 역할이 있어도 DB 역할이 회원이면 막는다
        answer(user, Role.ROLE_ADMIN, id, "제가 답할게요").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ADMIN_ONLY"));
        mvc.perform(get("/api/v1/admin/inquiries")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/inquiries/" + id).with(as(user, Role.ROLE_MEMBER)))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"));
    }

    @Test
    void answerShowsToMemberAndNotifiesOnceEditKeepsTime() throws Exception {
        var adm = admin("문의담당");
        var user = member("답기다림");
        long older = inquiry(user, "사진이 안 올라가요");
        long newer = inquiry(user, "알림이 안 와요");

        // 답변 전은 먼저 온 것부터
        var waiting = listedIds(adm, "RECEIVED");
        assertTrue(waiting.indexOf(older) >= 0 && waiting.indexOf(older) < waiting.indexOf(newer), waiting.toString());
        mvc.perform(get("/api/v1/admin/inquiries/{id}", older).with(as(adm, Role.ROLE_ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value(user.getId()))
                .andExpect(jsonPath("$.data.content").value("사진을 올리면 앱이 멈춰요. 확인 부탁드려요."))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"));

        answer(adm, Role.ROLE_ADMIN, older, "  확인해 보니 사진 크기 문제였어요.\n다음 업데이트에서 고쳐요.  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ANSWERED"))
                .andExpect(jsonPath("$.data.answer").value("확인해 보니 사진 크기 문제였어요.\n다음 업데이트에서 고쳐요."))
                .andExpect(jsonPath("$.data.answeredAt").isNotEmpty());

        // 회원은 내 문의 상세에서 답을 본다
        mvc.perform(get("/api/v1/inquiries/" + older).with(as(user, Role.ROLE_MEMBER)))
                .andExpect(jsonPath("$.data.status").value("ANSWERED"))
                .andExpect(jsonPath("$.data.answer").value("확인해 보니 사진 크기 문제였어요.\n다음 업데이트에서 고쳐요."));
        assertEquals(1, awaitNotifications(user, 1));
        var row = jdbc.queryForMap("select title, body, url from notification where receiver_id=? and type='INQUIRY_ANSWERED'", user.getId());
        assertEquals("문의에 답변이 왔어요", row.get("title"));
        assertEquals("'사진이 안 올라가요' 문의에 운영자가 답변했어요.", row.get("body"));
        assertEquals("/settings/inquiries/" + older, row.get("url"));

        // 고쳐 쓰면 글만 바뀌고 답변 시각·알림은 그대로
        var firstAt = jdbc.queryForObject("select answered_at from inquiry where id=?", java.sql.Timestamp.class, older);
        answer(adm, Role.ROLE_ADMIN, older, "고친 답변이에요.").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.answer").value("고친 답변이에요."));
        assertEquals(firstAt, jdbc.queryForObject("select answered_at from inquiry where id=?", java.sql.Timestamp.class, older));
        Thread.sleep(500);
        assertEquals(1, notifications(user));

        // 답한 것은 답변 목록으로 옮겨 가고, 답변 전 목록엔 남은 것만
        assertTrue(listedIds(adm, "ANSWERED").contains(older));
        var still = listedIds(adm, null);
        assertFalse(still.contains(older));
        assertTrue(still.contains(newer));
    }

    @Test
    void rejectsBlankOrTooLongAnswerAndUnknownInquiry() throws Exception {
        var adm = admin("문의담당2");
        var user = member("빈답변");
        long id = inquiry(user, "탈퇴는 어떻게 해요");
        answer(adm, Role.ROLE_ADMIN, id, "   ").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INQUIRY_ANSWER"));
        answer(adm, Role.ROLE_ADMIN, id, "가".repeat(2001)).andExpect(status().isBadRequest());
        answer(adm, Role.ROLE_ADMIN, id, "가".repeat(2000)).andExpect(status().isOk());
        answer(adm, Role.ROLE_ADMIN, 999_999_999L, "답").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INQUIRY_NOT_FOUND"));
    }
}
