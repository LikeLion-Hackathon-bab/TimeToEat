package com.example.timetoeat.global.auth.model.provider;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 사장님 웹(kakao-owner)으로 들어와도 같은 카카오 계정은 같은 회원으로 찾는다. */
class Oauth2ProviderOwnerTest {
    private static final Map<String, Object> ATTRS = Map.of("id", 42L,
            "kakao_account", Map.of("profile", Map.of("nickname", "사장")));

    @Test void ownerRegistrationIsStoredAsKakao() {
        Oauth2Provider owner = Oauth2Provider.create(ATTRS, Oauth2Provider.KAKAO_OWNER);
        Oauth2Provider app = Oauth2Provider.create(ATTRS, "kakao");
        assertInstanceOf(KakaoUser.class, owner);
        assertEquals("kakao", owner.getRegistrationId());
        assertEquals(app.getProviderId(), owner.getProviderId());
    }
}
