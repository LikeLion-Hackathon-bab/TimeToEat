package com.example.timetoeat.global.config;

import com.example.timetoeat.global.auth.filter.JwtExceptionFilter;
import com.example.timetoeat.global.auth.filter.JwtVerificationFilter;
import com.example.timetoeat.global.auth.handler.JwtAccessDeniedHandler;
import com.example.timetoeat.global.auth.handler.LoginSuccessHandler;
import com.example.timetoeat.global.auth.handler.OAuth2LoginFailureHandler;
import com.example.timetoeat.global.auth.handler.Oauth2EntryPoint;
import com.example.timetoeat.global.auth.service.CustomOauthUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;


@RequiredArgsConstructor
@EnableWebSecurity
// 컨트롤러의 @PreAuthorize 를 실제로 검사한다. 이전에는 이 설정이 없어 애너테이션이 아무 일도 하지 않았고,
// URL 규칙(아래 authorizeHttpRequests)만 막고 있었다(SA-3). 거부는 CustomExceptionHandler 가 403 으로 답한다.
@EnableMethodSecurity
@Configuration
public class SecurityConfig {

    private final CustomOauthUserService customOAuth2UserService;
    private final LoginSuccessHandler oAuth2LoginSuccessHandler;
    private final Oauth2EntryPoint oAuth2EntryPoint;
    private final JwtAccessDeniedHandler jwtAccessDeniedHandler;
    private final JwtVerificationFilter jwtVerificationFilter;
    private final JwtExceptionFilter jwtExceptionFilter;
    private final OAuth2LoginFailureHandler oAuth2LoginFailureHandler;


    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {

        http
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                );

        http
                .oauth2Login(oauth2 -> oauth2
                        .authorizationEndpoint(authorizationEndpointConfig ->
                                        authorizationEndpointConfig
                                                .baseUri("/oauth2/authorization")
                                                .authorizationRequestRepository(new HttpSessionOAuth2AuthorizationRequestRepository())
                                                // 인가 요청(state)은 Spring 기본값인 HTTP 세션에 둔다. 서버 한 대(EC2 1대) 구성이라
                                                // 쿠키 저장소의 이점(다중 인스턴스)이 없고, 쿠키 저장소는 Java 역직렬화 표면만 늘린다.
                        )
                        .userInfoEndpoint(userInfoEndpointConfig ->
                                userInfoEndpointConfig
                                        .userService(customOAuth2UserService)
                        )
                        .successHandler(oAuth2LoginSuccessHandler)
                        .failureHandler(oAuth2LoginFailureHandler)
                );

        // Spring Security 기본 로그아웃 필터는 끈다. 로그아웃은 POST /api/v1/auth/logout(AuthController)이 맡는다.
        // 예전 /api/auth/logout 필터는 쓰는 곳이 없었고, CSRF 를 꺼 둬서 GET 으로도 세션을 끊었다.
        http.logout(AbstractHttpConfigurer::disable);

        http
                .addFilterBefore(jwtVerificationFilter,  UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtExceptionFilter, JwtVerificationFilter.class);

        http
                .exceptionHandling(exceptionHandling ->
                        exceptionHandling
                                .authenticationEntryPoint(oAuth2EntryPoint)
                                .accessDeniedHandler(jwtAccessDeniedHandler)
                );
        http
                .authorizeHttpRequests(auth -> auth
                        // 로그인 전에 부르는 경로와 서버 간 호출(각자 헤더 키로 보호)만 연다. 나머지는 모두 인증 필요.
                        // 이전에는 "/api/v1/**" 전체가 열려 있어 /plans, /members/{id}/profile/detail 등이 토큰 없이 읽혔다.
                        .requestMatchers(
                                "/login/**",
                                "/oauth2/authorization/**",
                                "/login/oauth2/code/**",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/",
                                "/error",
                                "/api/v1/auth/refresh",                   // 리프레시 쿠키로 인증
                                "/api/v1/auth/logout",                    // 만료된 access 토큰으로도 로그아웃
                                "/api/v1/auth/demo-login",                // 시연 로그인(DEMO_LOGIN_ENABLED=true 일 때만 존재, 아니면 404)
                                "/api/v1/terms",                          // 약관·개인정보 처리방침 본문(가입 전에도 보여야 함)
                                "/api/v1/ai/support/**",                  // X-AI-KEY (AI 서버)
                                "/api/v1/suspension-appeal"               // 정지 회원 이의 제기(X-Appeal-Token, 컨트롤러에서 검증)
                        ).permitAll()
                        // 초대 링크 도착 화면(A-08): 로그인 전에 초대한 사람 닉네임과 코드 상태만 본다. GET만 연다.
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/referrals/preview").permitAll()
                        // Socket → Spring 결과 저장(X-Room-Key). POST만 연다. 같은 경로의 GET 상세는 인증 필요.
                        .requestMatchers(org.springframework.http.HttpMethod.POST,
                                "/api/v1/meetings/*/result",
                                "/api/v1/meetings/invitations/*/result",
                                "/api/v1/meetings/invitation-groups/*/result"
                        ).permitAll()
                        // 관리자 API. 서비스에서 DB 역할도 다시 본다(역할을 내린 뒤 남은 토큰 대비)
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated()
                );


        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowCredentials(true);
        configuration.setAllowedOrigins(allowedOrigins(System.getenv("CORS_ALLOWED_ORIGINS")));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"));
        configuration.setAllowedHeaders(List.of(
                "Content-Type",
                "X-Requested-With",
                "accept",
                "Origin",
                "Access-Control-Request-Method",
                "Access-Control-Request-Headers",
                "Authorization",
                "Idempotency-Key",
                "X-Appeal-Token"
        ));
        configuration.addExposedHeader("X-Access-Token");
        // 내 정보 내려받기 파일 이름을 Client 가 읽는다
        configuration.addExposedHeader("Content-Disposition");
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    static final List<String> DEFAULT_ORIGINS = List.of(
            "https://bab-muk-dang-client.vercel.app");
    // 만료 도메인(babmuckdang.site)·반납된 해커톤 IP·localhost는 자격증명 CORS 기본값에 두지 않는다(보안 점검 M2).
    // 운영 주소와 로컬 개발 출처(예 http://localhost:3001)는 CORS_ALLOWED_ORIGINS로 넣는다.

    /** 기본 목록 + CORS_ALLOWED_ORIGINS(쉼표 구분, 끝 슬래시 제거). 와일드카드는 받지 않는다(allowCredentials=true). */
    static List<String> allowedOrigins(String extra) {
        var origins = new java.util.LinkedHashSet<>(DEFAULT_ORIGINS);
        if (extra != null) {
            for (String o : extra.split(",")) {
                String v = o.trim().replaceFirst("/+$", "");
                if (!v.isEmpty() && !v.contains("*")) origins.add(v);
            }
        }
        return List.copyOf(origins);
    }
}
