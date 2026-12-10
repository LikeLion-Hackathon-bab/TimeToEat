package com.example.timetoeat.global.auth.service;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.domain.member.entity.SocialAccount;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.provider.Oauth2Provider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

@Slf4j
@Service
public class CustomOauthUserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {
    /** 카카오 사용자 정보(userinfo) 호출 시간 제한. KakaoUnlinkClient 와 같다. */
    static final int CONNECT_TIMEOUT_MS = 3000;
    static final int READ_TIMEOUT_MS = 5000;

    private final MemberService memberService;
    // 이전에는 로그인마다 새로 만들었고, 안의 RestTemplate 은 시간 제한이 없었다(연결·읽기 무제한).
    // 카카오가 연결만 받고 답하지 않으면 로그인 요청 스레드가 끝없이 묶였다(SB-2·PB-2).
    // 시간이 지나면 OAuth2AuthenticationException 이 나고 OAuth2LoginFailureHandler 가 로그인 화면으로 돌려보낸다.
    private final DefaultOAuth2UserService delegate;

    public CustomOauthUserService(MemberService memberService) {
        this.memberService = memberService;
        this.delegate = userInfoClient(CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
    }

    static DefaultOAuth2UserService userInfoClient(int connectMillis, int readMillis) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectMillis);
        factory.setReadTimeout(readMillis);
        RestTemplate restTemplate = new RestTemplate(factory);
        restTemplate.setErrorHandler(new OAuth2ErrorResponseErrorHandler());
        DefaultOAuth2UserService service = new DefaultOAuth2UserService();
        service.setRestOperations(restTemplate);
        return service;
    }

    @Override
    public OAuth2User loadUser(OAuth2UserRequest userRequest) throws OAuth2AuthenticationException {
        ClientRegistration clientRegistration = userRequest.getClientRegistration();
        OAuth2User oAuth2User = delegate.loadUser(userRequest); // 인가 서버와 통신해서 실제 사용자 정보 조회
        Oauth2Provider oauth2Provider = this.getOauth2ProviderUsers(clientRegistration, oAuth2User);

        // 같은 계정의 첫 로그인이 겹쳐도 회원은 하나만 만들고, 늦은 쪽은 그 회원으로 로그인한다(#401).
        MemberService.LoginAccount login = memberService.findOrRegister(oauth2Provider);
        SocialAccount socialAccount = login.account();
        boolean signupRequired = login.created();
        if (!signupRequired) {
            memberService.refreshProviderImage(socialAccount, oauth2Provider);
        }
        Oauth2UserInfo dto = Oauth2UserInfo.from(socialAccount);
        return CustomOauth2User.of(dto, oauth2Provider,signupRequired);
    }

    private Oauth2Provider getOauth2ProviderUsers(ClientRegistration clientRegistration, OAuth2User oAuth2User) {
        String registrationId = clientRegistration.getRegistrationId(); //kakao, google, naver
        Map<String, Object> attributes = oAuth2User.getAttributes();
        return Oauth2Provider.create(attributes, registrationId);
    }
}
