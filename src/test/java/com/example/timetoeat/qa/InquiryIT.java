package com.example.timetoeat.qa;

import com.example.timetoeat.TimeToEatApplication;
import com.example.timetoeat.domain.inquiry.dto.request.CreateInquiryRequest;
import com.example.timetoeat.domain.inquiry.entity.InquiryCategory;
import com.example.timetoeat.domain.inquiry.repository.InquiryRepository;
import com.example.timetoeat.domain.inquiry.service.InquiryService;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #358 고객 문의: 등록·목록·상세, 남의 것 404, 입력 검사, Idempotency-Key, 하루 5건, 인증. */
@AutoConfigureMockMvc
class InquiryIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired InquiryRepository inquiries;
    @Autowired InquiryService service;
    @Autowired DataSource dataSource;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private String body(String category, String title, String content, String email, String version) throws Exception {
        var m = new java.util.LinkedHashMap<String, Object>();
        m.put("category", category);
        m.put("title", title);
        m.put("content", content);
        if (email != null) m.put("replyEmail", email);
        if (version != null) m.put("appVersion", version);
        return json.writeValueAsString(m);
    }

    private String ok(String title) throws Exception {
        return body("BUG", title, "앱이 멈춰요. 다시 켜도 같아요.", null, null);
    }

    private MockHttpServletRequestBuilder create(long me, String body) {
        return post("/api/v1/inquiries").with(as(me)).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private long idOf(String response) throws Exception {
        return json.readTree(response).path("data").path("id").asLong();
    }

    @Test
    void createListAndDetail() throws Exception {
        long me = member("문의나").getId();
        String r1 = mvc.perform(create(me, body("ACCOUNT", "  로그인 문제  ", "  카카오 로그인이 안 돼요. 확인 부탁드려요.  ",
                        "me@example.com", "1.4.0")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        long first = idOf(r1);
        long second = idOf(mvc.perform(create(me, ok("두 번째 문의"))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());

        mvc.perform(get("/api/v1/inquiries/me").with(as(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.content[0].id").value(second))   // 최신순
                .andExpect(jsonPath("$.data.content[1].id").value(first))
                .andExpect(jsonPath("$.data.content[1].category").value("ACCOUNT"))
                .andExpect(jsonPath("$.data.content[1].title").value("로그인 문제"))
                .andExpect(jsonPath("$.data.content[1].status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.content[1].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data.content[1].content").doesNotExist());

        mvc.perform(get("/api/v1/inquiries/" + first).with(as(me)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(first))
                .andExpect(jsonPath("$.data.category").value("ACCOUNT"))
                .andExpect(jsonPath("$.data.title").value("로그인 문제"))
                .andExpect(jsonPath("$.data.content").value("카카오 로그인이 안 돼요. 확인 부탁드려요."))
                .andExpect(jsonPath("$.data.replyEmail").value("me@example.com"))
                .andExpect(jsonPath("$.data.appVersion").value("1.4.0"))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.answer").doesNotExist())
                .andExpect(jsonPath("$.data.answeredAt").doesNotExist());

        // DB에도 앞뒤 공백 뺀 값, 접수 상태로
        Map<String, Object> row = jdbc.queryForMap("select member_id, title, status, idempotency_key from inquiry where id=?", first);
        assertEquals(me, ((Number) row.get("member_id")).longValue());
        assertEquals("로그인 문제", row.get("title"));
        assertEquals("RECEIVED", row.get("status"));
        assertNull(row.get("idempotency_key"));
    }

    @Test
    void someoneElsesInquiryIsNotFound() throws Exception {
        long me = member("문의주인").getId();
        long other = member("문의남").getId();
        long id = idOf(mvc.perform(create(me, ok("내 문의"))).andReturn().getResponse().getContentAsString());
        mvc.perform(get("/api/v1/inquiries/" + id).with(as(other)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INQUIRY_NOT_FOUND"));
        mvc.perform(get("/api/v1/inquiries/987654321").with(as(me)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INQUIRY_NOT_FOUND"));
        mvc.perform(get("/api/v1/inquiries/me").with(as(other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    void invalidInputIs400AndNothingIsSaved() throws Exception {
        long me = member("문의검사").getId();
        String content = "앱이 멈춰요. 다시 켜도 같아요.";
        String[][] cases = {
                {body("BUG", " 가 ", content, null, null), "INVALID_INQUIRY_TITLE"},
                {body("BUG", "가".repeat(61), content, null, null), "INVALID_INQUIRY_TITLE"},
                {body("BUG", "제목", "  짧은 내용  ", null, null), "INVALID_INQUIRY_CONTENT"},
                {body("BUG", "제목", "가".repeat(2001), null, null), "INVALID_INQUIRY_CONTENT"},
                {body("BUG", "제목", content, "not-mail", null), "INVALID_INQUIRY_EMAIL"},
                {body("BUG", "제목", content, null, "v".repeat(33)), "INVALID_INQUIRY_APP_VERSION"},
                {"{\"title\":\"제목\",\"content\":\"" + content + "\"}", "INVALID_INQUIRY_CATEGORY"},
                {body("REFUND", "제목", content, null, null), null},      // 없는 유형
                {"{not json", null},
        };
        for (String[] c : cases) {
            var r = mvc.perform(create(me, c[0])).andExpect(status().isBadRequest());
            if (c[1] != null) r.andExpect(jsonPath("$.code").value(c[1]));
        }
        mvc.perform(create(me, ok("제목")).header("Idempotency-Key", "k".repeat(65)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
        // 경계값은 통과
        mvc.perform(create(me, body("ETC", "가나", "가".repeat(10), null, null))).andExpect(status().isCreated());
        assertEquals(1, jdbc.queryForObject("select count(*) from inquiry where member_id=?", Integer.class, me));
    }

    @Test
    void sameIdempotencyKeyReturnsTheSameInquiry() throws Exception {
        long me = member("문의재전송").getId();
        long other = member("문의재전송남").getId();
        String key = UUID.randomUUID().toString();
        long id = idOf(mvc.perform(create(me, ok("두 번 눌림")).header("Idempotency-Key", key))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        mvc.perform(create(me, ok("두 번 눌림")).header("Idempotency-Key", key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"));
        // 키는 회원마다 따로
        mvc.perform(create(other, ok("다른 사람 같은 키")).header("Idempotency-Key", key)).andExpect(status().isCreated());

        // 동시에 같은 키로 4번 보내도 1건(회원 행 잠금)
        String key2 = UUID.randomUUID().toString();
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<long[]>> jobs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                jobs.add(() -> {
                    var res = service.create(me, key2, new CreateInquiryRequest(InquiryCategory.BUG, "동시 전송",
                            "앱이 멈춰요. 다시 켜도 같아요.", null, null));
                    return new long[]{res.created() ? 201 : 200, res.body().id()};
                });
            }
            var results = pool.invokeAll(jobs);
            long created = 0;
            java.util.Set<Long> ids = new java.util.HashSet<>();
            for (var f : results) {
                long[] r = f.get();
                assertTrue(r[0] == 201 || r[0] == 200, "상태 " + r[0]);
                if (r[0] == 201) created++;
                ids.add(r[1]);
            }
            assertEquals(1, created);
            assertEquals(1, ids.size());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(2, jdbc.queryForObject("select count(*) from inquiry where member_id=?", Integer.class, me));
    }

    @Test
    void sixthInquiryOfTheDayIs429() throws Exception {
        long me = member("문의한도").getId();
        for (int i = 1; i <= 5; i++) {
            mvc.perform(create(me, ok("문의 " + i)).header("Idempotency-Key", "day-" + i)).andExpect(status().isCreated());
        }
        mvc.perform(create(me, ok("문의 6")))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("INQUIRY_DAILY_LIMIT"));
        // 이미 보낸 것의 재전송은 한도와 상관없이 같은 id
        mvc.perform(create(me, ok("문의 1")).header("Idempotency-Key", "day-1")).andExpect(status().isOk());
        // 어제 보낸 것은 오늘 한도에 들지 않는다
        jdbc.update("update inquiry set created_at = created_at - interval 1 day where member_id=? and title='문의 1'", me);
        mvc.perform(create(me, ok("문의 6"))).andExpect(status().isCreated());
        assertEquals(6, jdbc.queryForObject("select count(*) from inquiry where member_id=?", Integer.class, me));
    }

    @Test
    void anonymousIs401() throws Exception {
        mvc.perform(post("/api/v1/inquiries").contentType(MediaType.APPLICATION_JSON).content(ok("제목")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/inquiries/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/inquiries/1")).andExpect(status().isUnauthorized());
    }

    /** 운영 절차대로 db/inquiry.sql 로 표를 만들고 ddl-auto=validate 로 띄워도 엔티티와 맞는다. */
    @Test
    void migrationSqlMatchesTheEntity() throws Exception {
        // 회원 행을 직접 지우므로 동의 기록(member_agreement, 지우지 않는 기록)이 없는 회원으로 만든다.
        long me = memberWithoutAgreements("문의스키마").getId();
        jdbc.execute("drop table if exists inquiry");
        new ResourceDatabasePopulator(new FileSystemResource("db/inquiry.sql")).execute(dataSource);
        long id = idOf(mvc.perform(create(me, ok("스키마 확인")).header("Idempotency-Key", "schema"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        try (var restarted = new SpringApplicationBuilder(TimeToEatApplication.class).properties(
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.main.web-application-type=none",
                "spring.rabbitmq.listener.simple.auto-startup=false",
                "spring.jpa.show-sql=false",
                "logging.level.org.hibernate.SQL=warn").run()) {
            var repo = restarted.getBean(InquiryRepository.class);
            assertTrue(repo.findByIdAndMember_Id(id, me).isPresent());
        }
        // 회원 행을 지우면 문의도 지워진다(ON DELETE CASCADE)
        jdbc.update("delete from member where id=?", me);
        assertEquals(0, jdbc.queryForObject("select count(*) from inquiry where id=?", Integer.class, id));
    }
}
