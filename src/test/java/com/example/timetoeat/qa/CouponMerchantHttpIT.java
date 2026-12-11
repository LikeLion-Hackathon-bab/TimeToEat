package com.example.timetoeat.qa;

import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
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
import java.util.Date;

import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 쿠폰 사용 코드(회원)와 가맹점 직원 승인(직원)을 실제 HTTP 로 확인한다(빈틈 점검 A-API).
 * CouponRedemptionIT 는 서비스를 바로 부른다. 그래서 경로·토큰·본문 검사·응답 칸 이름·상태 코드는 시험한 곳이 없었다.
 * 토큰은 실제 로그인처럼 JwtProvider 로 만들어 JWT 필터와 회원 상태 확인을 그대로 지난다.
 */
class CouponMerchantHttpIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwt;
    @Autowired ObjectMapper om;
    @Autowired CouponCommandService coupons;
    @Autowired DataSource dataSource;

    private static volatile boolean schemaReady;
    private MemberEntity owner, other, staff, staffOther;
    private long merchantId;

    @BeforeEach
    void setUp() {
        if (!schemaReady) {
            var p = new ResourceDatabasePopulator(new FileSystemResource("db/coupon_redemption.sql"));
            p.setContinueOnError(true);
            p.execute(dataSource);
            schemaReady = true;
        }
        merchantId = merchantRow("한빛국밥");
        long otherMerchant = merchantRow("다온분식");
        owner = member("김민수");
        other = member("이서연");
        staff = staff("박직원", merchantId);
        staffOther = staff("최직원", otherMerchant);
    }

    private long merchantRow(String name) {
        jdbc.update("insert into merchant(name, created_at, updated_at) values (?, now(6), now(6))", name);
        return jdbc.queryForObject("select max(id) from merchant", Long.class);
    }

    private MemberEntity staff(String name, long merchant) {
        var m = member(name);
        jdbc.update("insert into merchant_staff(merchant_id, member_id, created_at, updated_at) values (?, ?, now(6), now(6))",
                merchant, m.getId());
        return m;
    }

    private long coupon(MemberEntity m) { return coupons.issueRewardCoupon(m.getId(), "WEEK").getCouponId(); }

    private boolean used(long couponId) {
        return jdbc.queryForObject("select used_at is not null from member_coupon where id=?", Boolean.class, couponId);
    }

    private ResultActions call(MockHttpServletRequestBuilder req, MemberEntity who) throws Exception {
        if (who != null) req.header("Authorization", "Bearer " + jwt.issueToken(who, new Date()).getAccessToken());
        return mvc.perform(req);
    }

    private ResultActions json(MockHttpServletRequestBuilder req, MemberEntity who, String body) throws Exception {
        return call(req.contentType(MediaType.APPLICATION_JSON).content(body), who);
    }

    private JsonNode data(ResultActions r) throws Exception {
        return om.readTree(r.andReturn().getResponse().getContentAsString()).path("data");
    }

    private static String base(long couponId) { return "/api/v1/coupons/" + couponId + "/redemptions"; }

    @Test
    void 토큰이_없으면_쿠폰과_가맹점_경로_모두_401() throws Exception {
        long id = coupon(owner);
        call(post(base(id)), null).andExpect(status().isUnauthorized());
        call(get(base(id) + "/current"), null).andExpect(status().isUnauthorized());
        call(delete(base(id) + "/current"), null).andExpect(status().isUnauthorized());
        call(get("/api/v1/merchant/me"), null).andExpect(status().isUnauthorized());
        json(post("/api/v1/merchant/redemptions/verify"), null, "{\"code\":\"123456\"}").andExpect(status().isUnauthorized());
        json(post("/api/v1/merchant/redemptions/1/approve"), null, "{\"code\":\"123456\"}").andExpect(status().isUnauthorized());
        call(get("/api/v1/merchant/redemptions"), null).andExpect(status().isUnauthorized());
    }

    @Test
    void 코드_받기부터_직원_승인까지_HTTP_계약() throws Exception {
        long id = coupon(owner);
        // 받은 적 없으면 200 이고 data 칸이 빠진다(ApiResponse 는 null 칸을 쓰지 않는다). Client 는 data ?? null 로 읽는다
        call(get(base(id) + "/current"), owner).andExpect(status().isOk()).andExpect(jsonPath("$.data").doesNotExist());

        JsonNode started = data(call(post(base(id)), owner).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.code").value(matchesPattern("\\d{6}")))
                .andExpect(jsonPath("$.data.couponId").value(id)));
        String code = started.path("code").asText();
        long redemptionId = started.path("redemptionId").asLong();
        assertTrue(started.path("remainingSeconds").asLong() > 100);
        // Client RedemptionResponse 칸이 모두 온다
        for (String f : new String[]{"redemptionId", "couponId", "status", "code", "expiresAt", "remainingSeconds", "approvedAt"})
            assertTrue(started.has(f), f);

        call(get("/api/v1/merchant/me"), staff).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.merchantId").value(merchantId))
                .andExpect(jsonPath("$.data.merchantName").value("한빛국밥"));

        // 앞뒤 공백은 받아 준다. 확인만으로는 사용되지 않는다
        json(post("/api/v1/merchant/redemptions/verify"), staff, "{\"code\":\" " + code + " \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.redemptionId").value(redemptionId))
                .andExpect(jsonPath("$.data.memberName").value("김*수"))
                .andExpect(jsonPath("$.data.usable").value(true));
        assertFalse(used(id));

        json(post("/api/v1/merchant/redemptions/" + redemptionId + "/approve"), staff,
                "{\"code\":\"" + code + "\",\"minOrderConfirmed\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.redemptionId").value(redemptionId))
                .andExpect(jsonPath("$.data.memberName").value("김*수"));
        assertTrue(used(id));

        // 다시 승인하면 409, 회원 화면은 APPROVED 를 본다(코드는 가린다)
        json(post("/api/v1/merchant/redemptions/" + redemptionId + "/approve"), staff,
                "{\"code\":\"" + code + "\",\"minOrderConfirmed\":false}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COUPON_CODE_ALREADY_APPROVED"));
        call(get(base(id) + "/current"), owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.code").value(nullValue()));
        // 사용한 쿠폰은 새 코드를 못 받는다
        call(post(base(id)), owner).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COUPON_ALREADY_USED"));

        call(get("/api/v1/merchant/redemptions"), staff).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(1))
                .andExpect(jsonPath("$.data.items[0].redemptionId").value(redemptionId));
        call(get("/api/v1/merchant/redemptions"), staffOther).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(0));
    }

    @Test
    void 남의_쿠폰은_코드받기_조회_취소_모두_404이고_바뀌지_않는다() throws Exception {
        long id = coupon(owner);
        String code = data(call(post(base(id)), owner).andExpect(status().isCreated())).path("code").asText();

        call(post(base(id)), other).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("COUPON_NOT_FOUND"));
        call(get(base(id) + "/current"), other).andExpect(status().isNotFound());
        call(delete(base(id) + "/current"), other).andExpect(status().isNotFound());
        // 남이 취소하지 못했으니 코드는 그대로 PENDING
        call(get(base(id) + "/current"), owner).andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.code").value(code));
        // 없는 쿠폰도 같은 404
        call(post(base(99_999_999)), owner).andExpect(status().isNotFound());
    }

    @Test
    void 잘못된_입력은_400() throws Exception {
        call(post("/api/v1/coupons/0/redemptions"), owner).andExpect(status().isBadRequest());
        call(get("/api/v1/coupons/-1/redemptions/current"), owner).andExpect(status().isBadRequest());
        call(get("/api/v1/coupons/abc/redemptions/current"), owner).andExpect(status().isBadRequest());
        for (String body : new String[]{"{}", "{\"code\":\"\"}", "{\"code\":\"12345\"}", "{\"code\":\"12a456\"}", "{\"code\":\"1234567\"}"})
            json(post("/api/v1/merchant/redemptions/verify"), staff, body).andExpect(status().isBadRequest());
        json(post("/api/v1/merchant/redemptions/verify"), staff, "not json").andExpect(status().isBadRequest());
        json(post("/api/v1/merchant/redemptions/0/approve"), staff, "{\"code\":\"123456\"}").andExpect(status().isBadRequest());
        json(post("/api/v1/merchant/redemptions/1/approve"), staff, "{\"code\":\"abc\"}").andExpect(status().isBadRequest());
        call(get("/api/v1/merchant/redemptions").param("date", "2026-13-01"), staff).andExpect(status().isBadRequest());
    }

    @Test
    void 취소한_코드는_직원이_승인할_수_없고_취소는_다시_눌러도_204() throws Exception {
        long id = coupon(owner);
        JsonNode started = data(call(post(base(id)), owner).andExpect(status().isCreated()));
        String code = started.path("code").asText();
        long redemptionId = started.path("redemptionId").asLong();

        call(delete(base(id) + "/current"), owner).andExpect(status().isNoContent());
        call(delete(base(id) + "/current"), owner).andExpect(status().isNoContent());
        call(get(base(id) + "/current"), owner).andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.code").value(nullValue()));

        json(post("/api/v1/merchant/redemptions/" + redemptionId + "/approve"), staff,
                "{\"code\":\"" + code + "\",\"minOrderConfirmed\":false}")
                .andExpect(status().isConflict());
        assertFalse(used(id));
    }

    @Test
    void 직원이_아니거나_다른_가맹점_직원이면_막히고_쿠폰은_그대로() throws Exception {
        long id = coupon(owner);
        // 이 가맹점 전용 쿠폰(보상 쿠폰은 가맹점이 비어 어느 가맹점이나 받는다)
        jdbc.update("update member_coupon set merchant_id=? where id=?", merchantId, id);
        JsonNode started = data(call(post(base(id)), owner).andExpect(status().isCreated()));
        String code = started.path("code").asText();
        long redemptionId = started.path("redemptionId").asLong();
        String approve = "{\"code\":\"" + code + "\",\"minOrderConfirmed\":false}";

        // 일반 회원(쿠폰 주인 포함)은 가맹점 화면을 못 쓴다
        for (MemberEntity who : new MemberEntity[]{owner, other}) {
            call(get("/api/v1/merchant/me"), who).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("NOT_MERCHANT_STAFF"));
            json(post("/api/v1/merchant/redemptions/verify"), who, "{\"code\":\"" + code + "\"}")
                    .andExpect(status().isForbidden());
            json(post("/api/v1/merchant/redemptions/" + redemptionId + "/approve"), who, approve)
                    .andExpect(status().isForbidden());
            call(get("/api/v1/merchant/redemptions"), who).andExpect(status().isForbidden());
        }
        assertFalse(used(id));

        // 다른 가맹점 직원: 확인·승인 모두 없는 코드(404), 쿠폰은 사용되지 않는다
        json(post("/api/v1/merchant/redemptions/verify"), staffOther, "{\"code\":\"" + code + "\"}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("COUPON_CODE_NOT_FOUND"));
        int s = json(post("/api/v1/merchant/redemptions/" + redemptionId + "/approve"), staffOther, approve)
                .andReturn().getResponse().getStatus();
        assertTrue(s >= 400 && s < 500, "다른 가맹점 직원 승인 상태 " + s);
        assertFalse(used(id));

        // 코드와 다른 redemptionId 로 승인하면 거절(남의 코드를 내 번호로 쓰지 못한다)
        long id2 = coupon(other);
        long otherRedemption = data(call(post(base(id2)), other).andExpect(status().isCreated())).path("redemptionId").asLong();
        int s2 = json(post("/api/v1/merchant/redemptions/" + otherRedemption + "/approve"), staff, approve)
                .andReturn().getResponse().getStatus();
        assertTrue(s2 >= 400 && s2 < 500, "번호와 코드가 다른 승인 상태 " + s2);
        assertFalse(used(id));
        assertFalse(used(id2));
    }
}
