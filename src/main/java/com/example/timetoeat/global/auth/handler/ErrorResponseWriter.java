package com.example.timetoeat.global.auth.handler;

import com.example.timetoeat.global.common.ApiResponse;
import com.example.timetoeat.global.error.BaseError;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;

import java.io.IOException;

/**
 * 보안 필터 단계(컨트롤러 밖)에서 ApiResponse 모양의 오류 JSON 을 쓴다.
 * 인증 진입점(401), 권한 거부(403), 토큰 예외 필터(401·403)가 같이 쓴다.
 */
public final class ErrorResponseWriter {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ErrorResponseWriter() {
    }

    public static void write(HttpServletResponse response, BaseError error) throws IOException {
        response.setStatus(error.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(MAPPER.writeValueAsString(ApiResponse.fail(error)));
    }
}
