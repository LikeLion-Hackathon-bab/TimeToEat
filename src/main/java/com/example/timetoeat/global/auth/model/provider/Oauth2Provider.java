package com.example.timetoeat.global.auth.model.provider;

import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.error.GlobalErrorCode;

import java.util.Map;

public abstract class Oauth2Provider {
    private final String registrationId;
    private final Map<String, Object> attributes;

    protected Oauth2Provider(Map<String, Object> attributes, String registrationId) {
        this.registrationId = registrationId;
        this.attributes = attributes;
    }

    /** 사장님 웹 로그인용 카카오 등록. 같은 카카오 앱이고 로그인 뒤 돌아갈 곳만 다르다. */
    public static final String KAKAO_OWNER = "kakao-owner";

    // 팩토리 메서드
    public static Oauth2Provider create(Map<String, Object> attributes, String registrationId) {
        switch (registrationId) {
            case "kakao":
            case KAKAO_OWNER:
                // 사장님 웹으로 들어와도 같은 카카오 계정은 같은 회원이다. 소셜 계정에는 "kakao" 로 남긴다.
                return new KakaoUser(attributes, "kakao");
            default:
                throw new CustomException(GlobalErrorCode.PROVIDER_NOT_FOUND);
        }
    }

    public abstract String getEmail();
    public abstract String getUsername();
    public abstract String getProviderId();
    public abstract String getProfileUrl();
    public String getRegistrationId() {
        return registrationId;
    }
    public Map<String, Object> getAttributes() {
        return attributes;
    }
}
