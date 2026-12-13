package com.example.timetoeat.qa;

import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.merchant.service.OwnerDocumentSweeper;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 사장님 웹 v1(#805): 신청 → 운영자 승인 → 동네소식 쓰기, 다른 가게 막기, 동네소식 목록 합치기, 사업자번호 저장 모양, 사진 정리.
 * 실제 HTTP(JWT 필터·회원 상태 확인 포함)로 부른다.
 */
class OwnerWebIT extends QaIntegrationSupport {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String BN = "123-45-67891";

    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwt;
    @Autowired ObjectMapper om;
    @Autowired DataSource dataSource;
    @Autowired OwnerDocumentSweeper sweeper;
    @Autowired CouponCommandService coupons;

    private static volatile boolean schemaReady;
    private MemberEntity admin;

    @BeforeEach
    void setUp() {
        if (!schemaReady) {
            var p = new ResourceDatabasePopulator(new FileSystemResource("db/coupon_redemption.sql"));
            p.setContinueOnError(true);
            p.execute(dataSource);
            schemaReady = true;
        }
        var a = member("운영자");
        jdbc.update("update member set role='ROLE_ADMIN' where id=?", a.getId());
        admin = members.findById(a.getId()).orElseThrow();
    }

    // ---- 도움 함수 ----

    private ResultActions call(MockHttpServletRequestBuilder req, MemberEntity who) throws Exception {
        if (who != null) req.header("Authorization", "Bearer " + jwt.issueToken(who, new Date()).getAccessToken());
        return mvc.perform(req);
    }

    private ResultActions json(MockHttpServletRequestBuilder req, MemberEntity who, Object body) throws Exception {
        return call(req.contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsString(body)), who);
    }

    private JsonNode data(ResultActions r) throws Exception {
        return om.readTree(r.andReturn().getResponse().getContentAsString()).path("data");
    }

    private static String code(ResultActions r) throws Exception {
        return new ObjectMapper().readTree(r.andReturn().getResponse().getContentAsString()).path("code").asText();
    }

    private static Map<String, Object> application(String name, String bn) {
        return Map.of("merchantName", name, "address", "서울 마포구 월드컵로 1", "phone", "02-123-4567",
                "kakaoPlaceUrl", "http://place.map.kakao.com/12345678", "businessNumber", bn,
                "certificateImageUrl", "https://cdn.example.invalid/owner/cert.jpg", "termsAgreed", true);
    }

    private long apply(MemberEntity m, String name, String bn) throws Exception {
        json(post("/api/v1/owner/applications"), m, application(name, bn)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.state").value("PENDING"));
        return jdbc.queryForObject("select max(id) from owner_application where member_id=?", Long.class, m.getId());
    }

    private MemberEntity approvedOwner(String name, String shop) throws Exception {
        MemberEntity m = member(name);
        long id = apply(m, shop, BN);
        json(post("/api/v1/admin/owner-applications/" + id + "/decision"), admin, Map.of("approve", true))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));
        return m;
    }

    private long merchantOf(MemberEntity m) {
        return jdbc.queryForObject("select merchant_id from merchant_staff where member_id=?", Long.class, m.getId());
    }

    private static Map<String, Object> news(String kind, String title, LocalDateTime start, LocalDateTime end, Long version) {
        Map<String, Object> b = new java.util.HashMap<>(Map.of("kind", kind, "title", title, "body", "오늘 점심 국밥 1,000원 할인해요"));
        if (start != null) b.put("startAt", start.toString());
        if (end != null) b.put("endAt", end.toString());
        if (version != null) b.put("version", version);
        return b;
    }

    private JsonNode postNews(MemberEntity owner, String title) throws Exception {
        LocalDateTime now = LocalDateTime.now(KST);
        return data(json(post("/api/v1/owner/news"), owner, news("DISCOUNT_NEWS", title, null, now.plusDays(3), null))
                .andExpect(status().isCreated()));
    }

    private List<String> feedTitles(MemberEntity viewer) throws Exception {
        JsonNode arr = data(call(get("/api/v1/notifications").param("category", "LOCAL_NEWS").param("size", "50"), viewer)
                .andExpect(status().isOk()));
        List<String> out = new ArrayList<>();
        arr.forEach(n -> { if ("OWNER".equals(n.path("source").asText())) out.add(n.path("title").asText()); });
        return out;
    }

    // ---- 시험 ----

    @Test
    void 신청_승인_소식_쓰기_고치기_지우기() throws Exception {
        MemberEntity m = member("김사장");
        call(get("/api/v1/owner/me"), m).andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("NONE"));
        long appId = apply(m, "한빛국밥", BN);
        // 승인 전에는 소식을 못 쓴다
        assertEquals("OWNER_NOT_APPROVED", code(json(post("/api/v1/owner/news"), m,
                news("MEAL_NEWS", "오늘의 메뉴", null, LocalDateTime.now(KST).plusDays(1), null)).andExpect(status().isForbidden())));
        // 확인 중이면 다시 신청할 수 없다
        assertEquals("OWNER_APPLICATION_PENDING", code(json(post("/api/v1/owner/applications"), m, application("두번째", BN))
                .andExpect(status().isConflict())));

        JsonNode decided = data(json(post("/api/v1/admin/owner-applications/" + appId + "/decision"), admin,
                Map.of("approve", true)).andExpect(status().isOk()));
        assertEquals("APPROVED", decided.path("merchant").path("status").asText());
        assertEquals("7891", decided.path("businessNumberLast4").asText());
        assertEquals(1, jdbc.queryForObject("select count(*) from moderation_action where action='OWNER_APPROVE' and admin_id=?",
                Integer.class, admin.getId()));
        call(get("/api/v1/owner/me"), m).andExpect(jsonPath("$.data.state").value("APPROVED"))
                .andExpect(jsonPath("$.data.merchant.kakaoPlaceUrl").value("https://place.map.kakao.com/12345678"))
                .andExpect(jsonPath("$.data.merchant.kakaoPlaceId").value("12345678"));
        // 이미 사장님이면 신청할 수 없다
        assertEquals("OWNER_ALREADY_OWNER", code(json(post("/api/v1/owner/applications"), m, application("두번째", BN))
                .andExpect(status().isConflict())));

        JsonNode n = postNews(m, "점심 할인");
        long id = n.path("id").asLong();
        assertEquals(0, n.path("version").asLong());
        assertTrue(n.path("live").asBoolean());

        LocalDateTime now = LocalDateTime.now(KST);
        JsonNode edited = data(json(patch("/api/v1/owner/news/" + id), m,
                news("MEAL_NEWS", "점심 메뉴 바뀜", now, now.plusDays(2), 0L)).andExpect(status().isOk()));
        assertEquals(1, edited.path("version").asLong());
        assertEquals("MEAL_NEWS", edited.path("kind").asText());
        // 옛 version 으로 고치면 409
        assertEquals("OWNER_NEWS_CONFLICT", code(json(patch("/api/v1/owner/news/" + id), m,
                news("MEAL_NEWS", "덮어쓰기", now, now.plusDays(2), 0L)).andExpect(status().isConflict())));
        call(delete("/api/v1/owner/news/" + id).param("version", "0"), m).andExpect(status().isConflict());
        call(delete("/api/v1/owner/news/" + id).param("version", "1"), m).andExpect(status().isOk());
        call(get("/api/v1/owner/news/" + id), m).andExpect(status().isNotFound());
        assertEquals("DELETED", jdbc.queryForObject("select status from owner_news where id=?", String.class, id));
    }

    @Test
    void 소식_입력_검사() throws Exception {
        MemberEntity m = approvedOwner("이사장", "다온분식");
        LocalDateTime now = LocalDateTime.now(KST);
        assertEquals("OWNER_LINK_NOT_ALLOWED", code(json(post("/api/v1/owner/news"), m,
                news("DISCOUNT_NEWS", "할인 www.abc.com", null, now.plusDays(1), null)).andExpect(status().isBadRequest())));
        assertEquals("OWNER_INVALID_KIND", code(json(post("/api/v1/owner/news"), m,
                news("SCHOOL_NEWS", "학교 소식", null, now.plusDays(1), null)).andExpect(status().isBadRequest())));
        assertEquals("OWNER_INVALID_PERIOD", code(json(post("/api/v1/owner/news"), m,
                news("DISCOUNT_NEWS", "너무 긴 행사", now, now.plusDays(61), null)).andExpect(status().isBadRequest())));
        assertEquals("OWNER_INVALID_INPUT", code(json(post("/api/v1/owner/news"), m,
                news("DISCOUNT_NEWS", "가", null, now.plusDays(1), null)).andExpect(status().isBadRequest())));
        for (int i = 0; i < 10; i++) postNews(m, "소식 " + i);
        assertEquals("OWNER_TOO_MANY_NEWS", code(json(post("/api/v1/owner/news"), m,
                news("DISCOUNT_NEWS", "열한번째", null, now.plusDays(1), null)).andExpect(status().isConflict())));
    }

    @Test
    void 다른_가게_소식은_보지도_고치지도_못한다() throws Exception {
        MemberEntity a = approvedOwner("박사장", "가게가");
        MemberEntity b = approvedOwner("최사장", "가게나");
        long id = postNews(a, "가 가게 소식").path("id").asLong();
        LocalDateTime now = LocalDateTime.now(KST);
        call(get("/api/v1/owner/news/" + id), b).andExpect(status().isNotFound());
        json(patch("/api/v1/owner/news/" + id), b, news("MEAL_NEWS", "남의 글 고침", now, now.plusDays(1), 0L))
                .andExpect(status().isNotFound());
        call(delete("/api/v1/owner/news/" + id).param("version", "0"), b).andExpect(status().isNotFound());
        assertEquals(0, data(call(get("/api/v1/owner/news"), b).andExpect(status().isOk())).path("content").size());
        assertEquals("POSTED", jdbc.queryForObject("select status from owner_news where id=?", String.class, id));
        // 일반 회원은 사장님 소식 API 를 못 쓴다
        call(get("/api/v1/owner/news"), member("손님")).andExpect(status().isForbidden());
    }

    @Test
    void 관리자_API_는_관리자만() throws Exception {
        MemberEntity m = member("정사장");
        long appId = apply(m, "정가네", BN);
        MemberEntity user = member("일반회원");
        json(post("/api/v1/admin/owner-applications/" + appId + "/decision"), user, Map.of("approve", true))
                .andExpect(status().isForbidden());
        call(get("/api/v1/admin/owner-applications"), user).andExpect(status().isForbidden());
        call(get("/api/v1/admin/owner-news"), user).andExpect(status().isForbidden());
        json(post("/api/v1/admin/owner-news/1/hide"), user, Map.of("reason", "x")).andExpect(status().isForbidden());
        json(post("/api/v1/admin/merchants/1/suspend"), user, Map.of("reason", "x")).andExpect(status().isForbidden());
        call(get("/api/v1/admin/owner-applications"), null).andExpect(status().isUnauthorized());
        assertEquals("PENDING", jdbc.queryForObject("select status from owner_application where id=?", String.class, appId));

        // 반려는 사유가 있어야 한다. 반려된 회원은 다시 신청할 수 있다
        json(post("/api/v1/admin/owner-applications/" + appId + "/decision"), admin, Map.of("approve", false))
                .andExpect(status().isBadRequest());
        json(post("/api/v1/admin/owner-applications/" + appId + "/decision"), admin, Map.of("approve", false, "reason", "등록증이 흐려요"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("REJECTED"));
        json(post("/api/v1/admin/owner-applications/" + appId + "/decision"), admin, Map.of("approve", true))
                .andExpect(status().isConflict());
        call(get("/api/v1/owner/me"), m).andExpect(jsonPath("$.data.state").value("REJECTED"))
                .andExpect(jsonPath("$.data.application.decisionReason").value("등록증이 흐려요"));
        long again = apply(m, "정가네", BN);
        JsonNode list = data(call(get("/api/v1/admin/owner-applications").param("status", "PENDING"), admin).andExpect(status().isOk()));
        JsonNode row = null;
        for (JsonNode r : list.path("content")) if (r.path("id").asLong() == again) row = r;
        assertNotNull(row);
        assertTrue(row.path("sameBusinessCount").asLong() >= 1, "같은 사업자번호 신청 수");
        assertEquals("https://cdn.example.invalid/owner/cert.jpg", row.path("certificateImageUrl").asText());
    }

    @Test
    void 사업자번호는_원문_없이_HMAC_과_끝_4자리만() throws Exception {
        MemberEntity m = member("한사장");
        long id = apply(m, "한가게", "220-81-23455");
        Map<String, Object> row = jdbc.queryForMap("select * from owner_application where id=?", id);
        assertEquals("3455", row.get("business_number_last4"));
        String hash = (String) row.get("business_number_hash");
        assertTrue(hash.matches("[0-9a-f]{64}"), hash);
        for (Object v : row.values()) {
            if (v == null) continue;
            assertFalse(v.toString().contains("2208123455"), "원문이 남으면 안 됨");
            assertFalse(v.toString().contains("220-81-23455"), "원문이 남으면 안 됨");
        }
        // 검증 숫자가 틀리면 받지 않는다
        assertEquals("OWNER_INVALID_BUSINESS_NUMBER", code(json(post("/api/v1/owner/applications"), member("오사장"),
                application("오가게", "220-81-23456")).andExpect(status().isBadRequest())));
    }

    @Test
    void 동네소식_목록에_게시_중인_사장님_소식만_합친다() throws Exception {
        MemberEntity a = approvedOwner("윤사장", "윤가네");
        MemberEntity b = approvedOwner("장사장", "장가네");
        MemberEntity viewer = member("동네주민");
        LocalDateTime now = LocalDateTime.now(KST);
        String tag = "T" + System.nanoTime() % 100000;
        long live = postNews(a, tag + " 지금").path("id").asLong();
        json(post("/api/v1/owner/news"), a, news("MEAL_NEWS", tag + " 내일", now.plusDays(1), now.plusDays(2), null))
                .andExpect(status().isCreated());
        long expired = postNews(a, tag + " 끝남").path("id").asLong();
        jdbc.update("update owner_news set start_at=?, end_at=? where id=?", now.minusDays(3), now.minusMinutes(1), expired);
        long hidden = postNews(a, tag + " 내림").path("id").asLong();
        json(post("/api/v1/admin/owner-news/" + hidden + "/hide"), admin, Map.of("reason", "광고성 글"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("HIDDEN"));
        postNews(b, tag + " 정지될 가게");

        List<String> titles = feedTitles(viewer).stream().filter(t -> t.startsWith(tag)).toList();
        assertTrue(titles.contains(tag + " 지금"), titles.toString());
        assertTrue(titles.contains(tag + " 정지될 가게"), titles.toString());
        assertFalse(titles.contains(tag + " 내일"));
        assertFalse(titles.contains(tag + " 끝남"));
        assertFalse(titles.contains(tag + " 내림"));

        // 한 줄 모양: 가게 이름·카카오 링크가 붙고 기존 칸은 그대로
        JsonNode arr = data(call(get("/api/v1/notifications").param("category", "LOCAL_NEWS").param("newsType", "DISCOUNT_NEWS"), viewer));
        JsonNode item = null;
        for (JsonNode n : arr) if (n.path("source").asText().equals("OWNER") && n.path("id").asLong() == live) item = n;
        assertNotNull(item, arr.toString());
        assertEquals("윤가네", item.path("merchantName").asText());
        assertEquals("https://place.map.kakao.com/12345678", item.path("kakaoPlaceUrl").asText());
        assertEquals("LOCAL_NEWS", item.path("category").asText());
        assertEquals("DISCOUNT_NEWS", item.path("type").asText());
        assertTrue(item.path("read").asBoolean());
        // 종류를 고르면 그 종류만
        JsonNode meal = data(call(get("/api/v1/notifications").param("category", "LOCAL_NEWS").param("newsType", "MEAL_NEWS"), viewer));
        for (JsonNode n : meal) assertNotEquals("DISCOUNT_NEWS", n.path("type").asText());

        // 운영자가 내린 소식은 사장님이 고칠 수 없다
        long hiddenVersion = jdbc.queryForObject("select version from owner_news where id=?", Long.class, hidden);
        assertEquals("OWNER_NEWS_HIDDEN", code(json(patch("/api/v1/owner/news/" + hidden), a,
                news("MEAL_NEWS", "다시 올림", now, now.plusDays(1), hiddenVersion)).andExpect(status().isConflict())));

        // 가게 정지: 목록에서 빠지고, 사장님 API·쿠폰 승인 API 가 막힌다
        long merchantB = merchantOf(b);
        json(post("/api/v1/admin/merchants/" + merchantB + "/suspend"), admin, Map.of("reason", "민원"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("SUSPENDED"));
        assertFalse(feedTitles(viewer).contains(tag + " 정지될 가게"));
        assertEquals("OWNER_MERCHANT_SUSPENDED", code(call(get("/api/v1/owner/news"), b).andExpect(status().isForbidden())));
        assertEquals("OWNER_MERCHANT_SUSPENDED", code(call(get("/api/v1/merchant/me"), b).andExpect(status().isForbidden())));
        call(get("/api/v1/owner/me"), b).andExpect(jsonPath("$.data.state").value("SUSPENDED"));
        json(post("/api/v1/admin/merchants/" + merchantB + "/activate"), admin, Map.of("reason", "해결"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));
        assertTrue(feedTitles(viewer).contains(tag + " 정지될 가게"));
        assertEquals(1, jdbc.queryForObject("select count(*) from moderation_action where action='MERCHANT_SUSPEND' and target_type='MERCHANT' and target_id=?",
                Integer.class, merchantB));
    }

    @Test
    void 승인된_사장님은_쿠폰_승인_API_를_쓴다() throws Exception {
        MemberEntity owner = approvedOwner("문사장", "문가네");
        MemberEntity customer = member("손님문");
        long couponId = coupons.issueRewardCoupon(customer.getId(), "WEEK").getCouponId();
        call(get("/api/v1/merchant/me"), owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.merchantName").value("문가네"));
        String code = data(call(post("/api/v1/coupons/" + couponId + "/redemptions"), customer).andExpect(status().isCreated()))
                .path("code").asText();
        json(post("/api/v1/merchant/redemptions/verify"), owner, Map.of("code", code)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.usable").value(true));
        // 신청만 한(승인 전) 회원은 쿠폰 API 를 못 쓴다
        MemberEntity pending = member("대기사장");
        apply(pending, "대기가게", BN);
        call(get("/api/v1/merchant/me"), pending).andExpect(status().isForbidden());
    }

    @Test
    void 결정_30일_뒤_등록증_사진_주소를_지운다() throws Exception {
        MemberEntity m = member("사진사장");
        long id = apply(m, "사진가게", BN);
        json(post("/api/v1/admin/owner-applications/" + id + "/decision"), admin, Map.of("approve", false, "reason", "다시 신청"))
                .andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("select count(*) from owner_application where id=? and certificate_image_url is null",
                Integer.class, id));
        sweeper.purge();
        assertNotNull(jdbc.queryForObject("select certificate_image_url from owner_application where id=?", String.class, id),
                "30일 전에는 남는다");
        jdbc.update("update owner_application set decided_at=? where id=?", LocalDateTime.now(KST).minusDays(31), id);
        assertTrue(sweeper.purge() >= 1);
        Map<String, Object> row = jdbc.queryForMap("select certificate_image_url, certificate_purged_at from owner_application where id=?", id);
        assertNull(row.get("certificate_image_url"));
        assertNotNull(row.get("certificate_purged_at"));
        // 확인 중인 신청은 오래돼도 지우지 않는다
        MemberEntity p = member("대기사진");
        long pendingId = apply(p, "대기사진가게", BN);
        jdbc.update("update owner_application set created_at=? where id=?", LocalDateTime.now(KST).minusDays(90), pendingId);
        sweeper.purge();
        assertNotNull(jdbc.queryForObject("select certificate_image_url from owner_application where id=?", String.class, pendingId));
    }
}
