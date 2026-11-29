package com.example.timetoeat.global.auth.handler;

import com.example.timetoeat.global.error.GlobalErrorCode;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** 토큰 없이 인증이 필요한 경로를 부르면 401. 전에는 JSON 이 아닌 글자 한 줄을 썼다(#241). */
@Component
public class Oauth2EntryPoint implements AuthenticationEntryPoint {
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException authException) throws IOException, ServletException {
        ErrorResponseWriter.write(response, GlobalErrorCode.UNAUTHORIZED);
    }
}
