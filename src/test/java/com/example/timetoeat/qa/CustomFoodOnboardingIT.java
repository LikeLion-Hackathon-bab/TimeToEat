package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Map;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 직접 입력한 좋아하는/싫어하는 음식(customLikedFoods, customDislikedFoods)이 저장되고 프로필 상세에서 돌아온다. */
@AutoConfigureMockMvc
class CustomFoodOnboardingIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** likedJson·dislikedJson 이 null이면 그 필드를 보내지 않는다. */
    private ResultActions onboard(long me, String likedJson, String dislikedJson) throws Exception {
        return mvc.perform(post("/api/v1/onboarding").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userName\":\"음식\",\"likedCodes\":[\"90010001\"]"
                        + (likedJson == null ? "" : ",\"customLikedFoods\":" + likedJson)
                        + (dislikedJson == null ? "" : ",\"customDislikedFoods\":" + dislikedJson) + "}"));
    }

    /** 가입을 마친 뒤 다시 저장할 때는 프로필 수정의 취향 저장을 쓴다(가입 저장은 한 번만, #499). */
    private ResultActions resave(long me, String likedJson, String dislikedJson) throws Exception {
        return mvc.perform(post("/api/v1/preferences/onboarding").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"likedCodes\":[\"90010001\"]"
                        + (likedJson == null ? "" : ",\"customLikedFoods\":" + likedJson)
                        + (dislikedJson == null ? "" : ",\"customDislikedFoods\":" + dislikedJson) + "}"));
    }

    private ResultActions detail(long me) throws Exception {
        return mvc.perform(get("/api/v1/members/me/profile/detail").with(as(me)));
    }

    @Test
    void customFoodsRoundTripTrimmedAndDeduplicated() throws Exception {
        long me = member("직접음식").getId();
        detail(me).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.customLikedFoods", empty()))
                .andExpect(jsonPath("$.data.customDislikedFoods", empty()));

        onboard(me, "[\" 마라탕 \",\"떡볶이\",\"마라탕\",\"  \",\"쌀국수\"]", "[\"고수\"]").andExpect(status().isNoContent());
        detail(me).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.customLikedFoods", contains("마라탕", "떡볶이", "쌀국수")))
                .andExpect(jsonPath("$.data.customDislikedFoods", contains("고수")))
                .andExpect(jsonPath("$.data.likes[0].code").value("90010001"));

        // 필드가 없으면(예전 앱) 저장된 값을 그대로 둔다. 가입을 마친 뒤라 프로필 수정 저장으로 보낸다(#499).
        resave(me, null, null).andExpect(status().isNoContent());
        detail(me).andExpect(jsonPath("$.data.customLikedFoods", contains("마라탕", "떡볶이", "쌀국수")))
                .andExpect(jsonPath("$.data.customDislikedFoods", contains("고수")));

        // 한 칸만 보내면 그 칸만 바뀐다. 빈 목록은 비운다.
        mvc.perform(post("/api/v1/preferences/onboarding").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customLikedFoods\":[\"피자\"]}"))
                .andExpect(status().isNoContent());
        detail(me).andExpect(jsonPath("$.data.customLikedFoods", contains("피자")))
                .andExpect(jsonPath("$.data.customDislikedFoods", contains("고수")));
        resave(me, null, "[]").andExpect(status().isNoContent());
        detail(me).andExpect(jsonPath("$.data.customLikedFoods", contains("피자")))
                .andExpect(jsonPath("$.data.customDislikedFoods", empty()));
    }

    @Test
    void limitsAreEnforcedPerTypeAfterNormalization() throws Exception {
        long me = member("음식제한").getId();
        String ten = "[\"a1\",\"a2\",\"a3\",\"a4\",\"a5\",\"a6\",\"a7\",\"a8\",\"a9\",\"a10\"";
        // 칸마다 10개: 두 칸 합쳐 20개도 통과, 공백만 다른 중복은 하나로 센다
        onboard(me, ten + ",\" a1 \"]", "[\"b1\",\"b2\",\"b3\",\"b4\",\"b5\",\"b6\",\"b7\",\"b8\",\"b9\",\"b10\"]")
                .andExpect(status().isNoContent());
        resave(me, ten + ",\"a11\"]", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TOO_MANY_CUSTOM_FOODS"));
        resave(me, "[\"  " + "가".repeat(20) + "  \"]", null).andExpect(status().isNoContent());
        resave(me, null, "[\"" + "가".repeat(21) + "\"]")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CUSTOM_FOOD_TOO_LONG"));
        // 실패한 요청은 저장된 값을 바꾸지 않는다
        detail(me).andExpect(jsonPath("$.data.customLikedFoods", contains("가".repeat(20))))
                .andExpect(jsonPath("$.data.customDislikedFoods", contains("b1", "b2", "b3", "b4", "b5", "b6", "b7", "b8", "b9", "b10")));
    }

    @Test
    void sameLabelInBothColumnsIsRejected() throws Exception {
        long me = member("음식겹침").getId();
        onboard(me, "[\"피자\"]", "[\" 피자 \"]")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DUPLICATED_BETWEEN_LIKE_AND_DISLIKE"));

        // 한 칸만 보내도 저장된 반대 칸과 겹치면 막는다
        onboard(me, "[\"피자\"]", "[\"고수\"]").andExpect(status().isNoContent());
        resave(me, null, "[\"피자\"]")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DUPLICATED_BETWEEN_LIKE_AND_DISLIKE"));
        detail(me).andExpect(jsonPath("$.data.customLikedFoods", contains("피자")))
                .andExpect(jsonPath("$.data.customDislikedFoods", contains("고수")));
    }

    /** Hibernate가 만든 열과 db/member_custom_food.sql 이 같은 모양이다(운영은 ddl-auto=validate). */
    @Test
    void typeColumnIsVarchar16() {
        Map<String, Object> col = jdbc.queryForMap("select data_type, character_maximum_length len from information_schema.columns"
                + " where table_schema = database() and table_name = 'member_custom_food' and column_name = 'type'");
        assertEquals("varchar", col.get("data_type").toString().toLowerCase());
        assertEquals(16L, ((Number) col.get("len")).longValue());
    }
}
