package com.example.timetoeat.global.auth.filter;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@RequiredArgsConstructor
@Slf4j
public class JwtVerificationFilter extends OncePerRequestFilter {
    private final JwtService jwtService;
    private final JwtProvider jwtProvider;
    private final com.example.timetoeat.domain.member.service.MemberStatusGuard memberStatusGuard;

    /** 시험에서 필터만 따로 만들 때는 없다. 앱에서는 늘 주입된다. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.timetoeat.global.auth.jwt.SessionVersionGuard sessionVersionGuard;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");

        // [수정] try-catch 블록을 제거하여 예외가 발생하면 JwtExceptionFilter가 처리하도록 합니다.
        if (StringUtils.hasText(authHeader) && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7);

            // 토큰 검증. 실패하면 CustomException(401 코드)이 나가고 JwtExceptionFilter 가 401 로 답한다.
            Claims claims = jwtProvider.validateAccess(token);

            // 토큰이 유효하면 인증 정보를 생성하여 SecurityContext에 저장
            Long memberId = Long.valueOf(claims.getSubject());
            // 모든 기기 로그아웃 전에 나간 토큰이면 401(SESSION_REVOKED). 만료 전이어도 막는다.
            if (sessionVersionGuard != null) sessionVersionGuard.requireCurrent(memberId, claims);
            String email = claims.get("email", String.class);
            String role = claims.get("role", String.class);
            String username = claims.get("username", String.class);

            // 탈퇴(401)·정지(403) 회원은 토큰이 아직 살아 있어도 막는다
            memberStatusGuard.requireActive(memberId);

            Oauth2UserInfo userInfo = Oauth2UserInfo.fromJwt(memberId, username, email, Role.valueOf(role));
            CustomOauth2User customOauth2User = new CustomOauth2User(userInfo);

            Authentication authentication = new UsernamePasswordAuthenticationToken(
                    customOauth2User,
                    null,
                    customOauth2User.getAuthorities()
            );
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }

        filterChain.doFilter(request, response);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) throws ServletException {
        String uri = request.getRequestURI();
        // 갱신·로그아웃·시연 로그인·약관 보기는 access 토큰 없이 쓰는 경로다. 낡은 Authorization 헤더가 같이 와도 401 로 막지 않는다.
        return uri.startsWith("/oauth2/") || uri.startsWith("/login/oauth2/")
                || uri.equals("/api/v1/auth/refresh") || uri.equals("/api/v1/auth/logout") || uri.equals("/api/v1/auth/demo-login")
                || uri.equals("/api/v1/terms");
    }
}
