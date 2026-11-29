package com.example.timetoeat.global.auth.handler;

import com.example.timetoeat.global.error.GlobalErrorCode;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** 로그인은 했지만 권한이 없으면 403. 전에는 "유효하지 않은 토큰" 글자 한 줄을 썼다(#241). */
@Slf4j
@Component
public class JwtAccessDeniedHandler implements AccessDeniedHandler {
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException accessDeniedException) throws IOException, ServletException {
        // 보안 기록: 권한 없는 접근(예: 일반 회원의 /api/v1/admin/**). 토큰·본문은 남기지 않는다.
        var auth = SecurityContextHolder.getContext().getAuthentication();
        Object principal = auth == null ? null : auth.getPrincipal();
        Long memberId = principal instanceof com.example.timetoeat.global.auth.model.CustomOauth2User u ? u.getMemberId() : null;
        log.warn("access denied: {} {} memberId={}", request.getMethod(), request.getRequestURI(), memberId);
        ErrorResponseWriter.write(response, GlobalErrorCode.INVALID_PERMISSION);
    }
}
