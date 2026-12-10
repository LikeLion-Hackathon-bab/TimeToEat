package com.example.timetoeat.global.config;

import com.example.timetoeat.global.auth.handler.ErrorResponseWriter;
import com.example.timetoeat.global.error.GlobalErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 요청 본문 상한(1 MiB). 이전에는 상한이 없어 로그인한 회원 누구나 큰 JSON 하나로 힙(운영 640m)을 다 쓸 수 있었다(SB-1).
 * 화면이 보내는 가장 큰 JSON 은 글·문의 몇 KB 다. 사진은 Socket 이 S3 presign 으로 받아 Spring 에는 큰 본문이 없다.
 * Spring 에는 multipart 를 받는 API 가 없다(MultipartFile·@RequestPart 0건). 그래서 예외 경로를 두지 않는다.
 * <ul>
 *   <li>Content-Length 가 상한을 넘으면 본문을 읽지 않고 바로 413.</li>
 *   <li>길이를 모르는(chunked) 요청은 읽은 바이트를 세다가 넘으면 {@link BodyTooLargeException}. JSON 변환 오류로 감싸여
 *       CustomExceptionHandler 가 413 으로 바꾼다.</li>
 * </ul>
 * 인증 필터(Spring Security)보다 먼저 돈다. 문자 인코딩 필터(HIGHEST_PRECEDENCE) 바로 뒤다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestBodyLimitFilter extends OncePerRequestFilter {
    public static final long MAX_BYTES = 1024 * 1024;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long length = request.getContentLengthLong();
        if (length > MAX_BYTES) {
            ErrorResponseWriter.write(response, GlobalErrorCode.PAYLOAD_TOO_LARGE);
            return;
        }
        // 길이가 적힌 요청은 Tomcat 이 그 길이까지만 읽게 한다. 길이를 모를 때만 세어 본다.
        chain.doFilter(length >= 0 ? request : new LimitedRequest(request), response);
    }

    /** 본문이 상한을 넘었다. IOException 이라 JSON 변환기가 읽기 실패로 감싼다. */
    public static class BodyTooLargeException extends IOException {
        public BodyTooLargeException() {
            super("request body exceeds " + MAX_BYTES + " bytes");
        }
    }

    private static final class LimitedRequest extends HttpServletRequestWrapper {
        private ServletInputStream stream;
        private BufferedReader reader;

        LimitedRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (stream == null) stream = new LimitedInputStream(super.getInputStream());
            return stream;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            if (reader == null) {
                String enc = getCharacterEncoding();
                Charset cs = enc == null ? StandardCharsets.UTF_8 : Charset.forName(enc);
                reader = new BufferedReader(new InputStreamReader(getInputStream(), cs));
            }
            return reader;
        }
    }

    private static final class LimitedInputStream extends ServletInputStream {
        private final ServletInputStream in;
        private long count;

        LimitedInputStream(ServletInputStream in) {
            this.in = in;
        }

        private void add(long n) throws IOException {
            if (n > 0 && (count += n) > MAX_BYTES) throw new BodyTooLargeException();
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (b >= 0) add(1);
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            add(n);
            return n;
        }

        @Override
        public boolean isFinished() {
            return in.isFinished();
        }

        @Override
        public boolean isReady() {
            return in.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            in.setReadListener(listener);
        }
    }
}
