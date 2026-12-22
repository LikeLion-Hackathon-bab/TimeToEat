package com.example.timetoeat.qa;

import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.domain.member.service.MemberWithdrawalService;
import com.example.timetoeat.domain.member.service.WithdrawnPhotoClient;
import com.example.timetoeat.domain.member.service.WithdrawnPhotoClient.OneResult;
import com.example.timetoeat.domain.merchant.service.OwnerDocumentSweeper;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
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
    @Autowired MemberWithdrawalService withdrawal;
    @Autowired RefreshTokenRepository sessions;
    @MockitoBean WithdrawnPhotoClient photos;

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
        when(photos.deleteUpload(anyLong(), anyString())).thenReturn(OneResult.DELETED);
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

    /** 그 회원이 올린 사진 주소(Socket 의 글 사진 키 모양) */
    private static String photoOf(MemberEntity m, String uuid) {
        return "https://cdn.example.invalid/articles/" + m.getId() + "/2026-12-13/" + uuid + ".jpg";
    }

    private static final String CERT_UUID = "0f0e0d0c-0b0a-4909-8807-060504030201";

    /** 그 회원이 올린 등록증의 비공개 키(Socket 의 owner-docs 키 모양, CDN 주소 아님) */
    private static String certKeyOf(MemberEntity m, String uuid) {
        return "owner-docs/" + m.getId() + "/2026-12-16/" + uuid + ".jpg";
    }

    private static Map<String, Object> application(MemberEntity m, String name, String bn) {
        return application(name, bn, certKeyOf(m, CERT_UUID));
    }

    private static Map<String, Object> application(String name, String bn, String cert) {
        return Map.of("merchantName", name, "address", "서울 마포구 월드컵로 1", "phone", "02-123-4567",
                "kakaoPlaceUrl", "http://place.map.kakao.com/12345678", "businessNumber", bn,
                "certificateImageKey", cert, "termsAgreed", true);
    }

    private long apply(MemberEntity m, String name, String bn) throws Exception {
        json(post("/api/v1/owner/applications"), m, application(m, name, bn)).andExpect(status().isCreated())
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
        assertEquals("OWNER_APPLICATION_PENDING", code(json(post("/api/v1/owner/applications"), m, application(m, "두번째", BN))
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
        assertEquals("OWNER_ALREADY_OWNER", code(json(post("/api/v1/owner/applications"), m, application(m, "두번째", BN))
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
        long again = apply(m, "정가네 본점", BN);
        // 다시 신청해도 가게 줄은 하나. 지난 신청 줄과 거절 이유는 남는다(#817)
        Long firstMerchant = jdbc.queryForObject("select merchant_id from owner_application where id=?", Long.class, appId);
        assertEquals(firstMerchant, jdbc.queryForObject("select merchant_id from owner_application where id=?", Long.class, again));
        assertEquals("PENDING", jdbc.queryForObject("select status from merchant where id=?", String.class, firstMerchant));
        assertEquals("REJECTED", jdbc.queryForObject("select status from owner_application where id=?", String.class, appId));
        assertEquals("등록증이 흐려요", jdbc.queryForObject("select decision_reason from owner_application where id=?", String.class, appId));
        // 관리자 목록의 지난 신청은 그때 적은 값을 보인다(#819)
        assertEquals("정가네", jdbc.queryForObject("select submitted_name from owner_application where id=?", String.class, appId));
        JsonNode rejectedList = data(call(get("/api/v1/admin/owner-applications").param("status", "REJECTED"), admin).andExpect(status().isOk()));
        JsonNode oldRow = null;
        for (JsonNode r : rejectedList.path("content")) if (r.path("id").asLong() == appId) oldRow = r;
        assertNotNull(oldRow);
        assertEquals("정가네", oldRow.path("merchant").path("name").asText());
        assertEquals("정가네 본점", jdbc.queryForObject("select name from merchant where id=?", String.class, firstMerchant));
        JsonNode list = data(call(get("/api/v1/admin/owner-applications").param("status", "PENDING"), admin).andExpect(status().isOk()));
        JsonNode row = null;
        for (JsonNode r : list.path("content")) if (r.path("id").asLong() == again) row = r;
        assertNotNull(row);
        assertTrue(row.path("sameBusinessCount").asLong() >= 1, "같은 사업자번호 신청 수");
        // 목록에는 공개 주소를 싣지 않는다. 있는지만 알린다
        assertTrue(row.path("hasCertificate").asBoolean());
        assertTrue(row.path("certificateImageUrl").isMissingNode());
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
                application("오가게", "220-81-23456", "https://cdn.example.invalid/x.jpg")).andExpect(status().isBadRequest())));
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
    void 남이_올린_사진으로는_신청하지_못한다() throws Exception {
        MemberEntity m = member("남사진");
        MemberEntity other = member("사진주인");
        // 남의 키, 공개 글 사진 주소·키, 프로필 키는 받지 않는다(등록증은 비공개 키만)
        for (String url : List.of(certKeyOf(other, CERT_UUID), photoOf(m, CERT_UUID),
                "articles/" + m.getId() + "/2026-12-13/" + CERT_UUID + ".jpg",
                "https://cdn.example.invalid/" + certKeyOf(m, CERT_UUID),
                "profiles/" + m.getId() + "/2026-12-13/" + CERT_UUID + ".jpg")) {
            assertEquals("OWNER_IMAGE_NOT_ALLOWED", code(json(post("/api/v1/owner/applications"), m, application("남사진가게", BN, url))
                    .andExpect(status().isBadRequest())), url);
        }
    }

    @Test
    void 결정_30일_뒤_등록증_사진_파일과_주소를_지운다() throws Exception {
        MemberEntity m = member("사진사장");
        long id = apply(m, "사진가게", BN);
        json(post("/api/v1/admin/owner-applications/" + id + "/decision"), admin, Map.of("approve", false, "reason", "다시 신청"))
                .andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("select count(*) from owner_application where id=? and certificate_image_key is null",
                Integer.class, id));
        sweeper.purge();
        assertNotNull(jdbc.queryForObject("select certificate_image_key from owner_application where id=?", String.class, id),
                "30일 전에는 남는다");
        verify(photos, never()).deleteUpload(eq(m.getId()), anyString());
        jdbc.update("update owner_application set decided_at=? where id=?", LocalDateTime.now(KST).minusDays(31), id);

        // Socket 이 실패하면 주소를 남겨 다음에 다시 지운다
        String key = certKeyOf(m, CERT_UUID);
        when(photos.deleteUpload(m.getId(), key)).thenReturn(OneResult.FAILED);
        sweeper.purge();
        assertNotNull(jdbc.queryForObject("select certificate_image_key from owner_application where id=?", String.class, id),
                "파일을 못 지우면 주소를 남긴다");

        when(photos.deleteUpload(m.getId(), key)).thenReturn(OneResult.DELETED);
        assertTrue(sweeper.purge() >= 1);
        verify(photos, times(2)).deleteUpload(m.getId(), key);
        Map<String, Object> row = jdbc.queryForMap("select certificate_image_key, certificate_purged_at from owner_application where id=?", id);
        assertNull(row.get("certificate_image_key"));
        assertNotNull(row.get("certificate_purged_at"));
        sweeper.purge();
        verify(photos, times(2)).deleteUpload(m.getId(), key);

        // 확인 중인 신청은 오래돼도 지우지 않는다
        MemberEntity p = member("대기사진");
        long pendingId = apply(p, "대기사진가게", BN);
        jdbc.update("update owner_application set created_at=? where id=?", LocalDateTime.now(KST).minusDays(90), pendingId);
        sweeper.purge();
        assertNotNull(jdbc.queryForObject("select certificate_image_key from owner_application where id=?", String.class, pendingId));
    }

    @Test
    void 운영자는_등록증을_짧은_서명_주소로만_보고_열람이_기록된다() throws Exception {
        MemberEntity m = member("보기사장");
        long id = apply(m, "보기가게", BN);
        String key = certKeyOf(m, CERT_UUID);
        when(photos.ownerDocUrl(m.getId(), key))
                .thenReturn(java.util.Optional.of(new WithdrawnPhotoClient.SignedUrl("https://s3.example.invalid/signed", 300)));
        call(get("/api/v1/admin/owner-applications/" + id + "/certificate"), m).andExpect(status().isForbidden());
        call(get("/api/v1/admin/owner-applications/" + id + "/certificate"), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.url").value("https://s3.example.invalid/signed"))
                .andExpect(jsonPath("$.data.expiresIn").value(300));
        assertEquals(1, jdbc.queryForObject("select count(*) from moderation_action where action='OWNER_CERT_VIEW' and admin_id=?",
                Integer.class, admin.getId()));

        // Socket 이 실패하면 503, 다시 누를 수 있다
        when(photos.ownerDocUrl(m.getId(), key)).thenReturn(java.util.Optional.empty());
        assertEquals("OWNER_CERTIFICATE_UNAVAILABLE", code(call(get("/api/v1/admin/owner-applications/" + id + "/certificate"), admin)
                .andExpect(status().isServiceUnavailable())));

        // 보관 기간이 지나 지운 뒤에는 410
        jdbc.update("update owner_application set certificate_image_key=null, certificate_purged_at=? where id=?",
                LocalDateTime.now(KST), id);
        assertEquals("OWNER_CERTIFICATE_GONE", code(call(get("/api/v1/admin/owner-applications/" + id + "/certificate"), admin)
                .andExpect(status().isGone())));
    }

    @Test
    void 키_모양이_아니면_파일_없이_키만_끊는다() throws Exception {
        MemberEntity m = member("예전사진");
        long id = apply(m, "예전가게", BN);
        json(post("/api/v1/admin/owner-applications/" + id + "/decision"), admin, Map.of("approve", false, "reason", "다시"))
                .andExpect(status().isOk());
        jdbc.update("update owner_application set certificate_image_key='owner/cert.jpg', decided_at=? where id=?",
                LocalDateTime.now(KST).minusDays(31), id);
        sweeper.purge();
        assertNull(jdbc.queryForObject("select certificate_image_key from owner_application where id=?", String.class, id));
        verify(photos, never()).deleteUpload(eq(m.getId()), anyString());
    }

    @Test
    void 지운_소식은_30일_뒤_행과_사진을_지우고_내린_소식은_남긴다() throws Exception {
        MemberEntity owner = approvedOwner("소식정리", "정리가게");
        long gone = postNews(owner, "지운 소식").path("id").asLong();
        long shared = postNews(owner, "같은 사진 소식").path("id").asLong();
        long hidden = postNews(owner, "내린 소식").path("id").asLong();
        String photo = photoOf(owner, "11111111-2222-4333-8444-555555555555");
        String key = "articles/" + owner.getId() + "/2026-12-13/11111111-2222-4333-8444-555555555555.jpg";
        jdbc.update("update owner_news set image_url=? where id in (?, ?)", photo, gone, shared);
        LocalDateTime old = LocalDateTime.now(KST).minusDays(31);
        jdbc.update("update owner_news set status='DELETED', updated_at=? where id=?", old, gone);
        jdbc.update("update owner_news set status='HIDDEN', updated_at=? where id=?", old, hidden);

        // 같은 사진을 다른 소식이 쓰면 행만 지운다
        assertTrue(sweeper.purgeNews() >= 1);
        assertEquals(0, jdbc.queryForObject("select count(*) from owner_news where id=?", Integer.class, gone));
        assertEquals(1, jdbc.queryForObject("select count(*) from owner_news where id=?", Integer.class, hidden), "운영자가 내린 기록은 남긴다");
        verify(photos, never()).deleteUpload(owner.getId(), key);

        // 마지막으로 쓰던 소식이 지워지고 30일이 지나면 사진도 지운다. 실패하면 행을 남긴다
        jdbc.update("update owner_news set status='DELETED', updated_at=? where id=?", LocalDateTime.now(KST).minusDays(29), shared);
        sweeper.purgeNews();
        assertEquals(1, jdbc.queryForObject("select count(*) from owner_news where id=?", Integer.class, shared), "30일 전에는 남는다");
        jdbc.update("update owner_news set updated_at=? where id=?", old, shared);
        when(photos.deleteUpload(owner.getId(), key)).thenReturn(OneResult.FAILED);
        sweeper.purgeNews();
        assertEquals(1, jdbc.queryForObject("select count(*) from owner_news where id=?", Integer.class, shared), "사진을 못 지우면 남긴다");
        when(photos.deleteUpload(owner.getId(), key)).thenReturn(OneResult.DELETED);
        sweeper.purgeNews();
        assertEquals(0, jdbc.queryForObject("select count(*) from owner_news where id=?", Integer.class, shared));
        verify(photos, times(2)).deleteUpload(owner.getId(), key);
    }

    private void withdraw(MemberEntity m) {
        var tokens = jwt.issueToken(m, new Date());
        sessions.save(RefreshToken.create(m.getId(), tokens.getRefreshToken(), new Date(System.currentTimeMillis() + 3_600_000)));
        withdrawal.withdraw(m.getId(), tokens.getRefreshToken(), true, null);
    }

    @Test
    void 카카오맵_링크_없이도_신청하고_확인_중에_탈퇴하면_가게_연락처를_지운다() throws Exception {
        MemberEntity m = member("링크없는사장");
        Map<String, Object> body = new java.util.HashMap<>(application(m, "링크없는가게", BN));
        body.put("kakaoPlaceUrl", "");
        json(post("/api/v1/owner/applications"), m, body).andExpect(status().isCreated());
        long merchant = jdbc.queryForObject("select merchant_id from owner_application where member_id=?", Long.class, m.getId());
        assertNull(jdbc.queryForObject("select kakao_place_url from merchant where id=?", String.class, merchant));

        withdraw(m);

        assertEquals(0, jdbc.queryForObject("select count(*) from merchant where id=?", Integer.class, merchant),
                "쓰인 곳 없는 확인 중 가게는 이름까지 남기지 않는다");
        assertEquals(0, jdbc.queryForObject("select count(*) from owner_application where member_id=?", Integer.class, m.getId()));
    }

    @Test
    void 마지막_사장님이_탈퇴하면_가게_등록이_끝나고_소식이_내려간다() throws Exception {
        MemberEntity owner = approvedOwner("마지막사장", "닫는가게");
        long merchant = merchantOf(owner);
        long newsId = postNews(owner, "닫는가게 소식").path("id").asLong();
        long hiddenId = postNews(owner, "운영자가 내린 소식").path("id").asLong();
        jdbc.update("update owner_news set status='HIDDEN' where id=?", hiddenId);
        MemberEntity viewer = member("구경꾼");
        assertTrue(feedTitles(viewer).contains("닫는가게 소식"));

        withdraw(owner);

        Map<String, Object> m = jdbc.queryForMap("select name, status, address, phone, kakao_place_id, kakao_place_url from merchant where id=?", merchant);
        assertEquals("CLOSED", m.get("status"));
        assertEquals("닫는가게", m.get("name"), "쓰인 쿠폰 기록에 보일 이름은 남긴다");
        assertNull(m.get("address"));
        assertNull(m.get("phone"));
        assertNull(m.get("kakao_place_id"));
        assertNull(m.get("kakao_place_url"));
        assertEquals("DELETED", jdbc.queryForObject("select status from owner_news where id=?", String.class, newsId));
        assertEquals("DELETED", jdbc.queryForObject("select status from owner_news where id=?", String.class, hiddenId),
                "운영자가 내린 소식도 30일 뒤 지우도록 DELETED 로 바꾼다");
        assertEquals(0, jdbc.queryForObject("select count(*) from merchant_staff where merchant_id=?", Integer.class, merchant));
        assertEquals(0, jdbc.queryForObject("select count(*) from owner_application where member_id=?", Integer.class, owner.getId()));
        assertFalse(feedTitles(viewer).contains("닫는가게 소식"));
        // 운영자도 닫힌 가게를 다시 정지·재개하지 못한다
        json(post("/api/v1/admin/merchants/" + merchant + "/suspend"), admin, Map.of("reason", "닫힌 가게 정지 시도"))
                .andExpect(status().is4xxClientError());
        assertEquals("CLOSED", jdbc.queryForObject("select status from merchant where id=?", String.class, merchant));
    }

    @Test
    void 다른_직원이_남으면_가게는_그대로이고_탈퇴한_사장님_소식만_내려간다() throws Exception {
        MemberEntity owner = approvedOwner("떠나는사장", "남는가게");
        long merchant = merchantOf(owner);
        MemberEntity staff = member("남는직원");
        jdbc.update("insert into merchant_staff (merchant_id, member_id, created_at, updated_at) values (?, ?, now(6), now(6))",
                merchant, staff.getId());
        long mine = postNews(owner, "떠나는 사장님 소식").path("id").asLong();
        long theirs = postNews(staff, "남는 직원 소식").path("id").asLong();

        withdraw(owner);

        assertEquals("APPROVED", jdbc.queryForObject("select status from merchant where id=?", String.class, merchant));
        assertNotNull(jdbc.queryForObject("select address from merchant where id=?", String.class, merchant));
        assertEquals("DELETED", jdbc.queryForObject("select status from owner_news where id=?", String.class, mine));
        assertEquals("POSTED", jdbc.queryForObject("select status from owner_news where id=?", String.class, theirs));
    }
}
