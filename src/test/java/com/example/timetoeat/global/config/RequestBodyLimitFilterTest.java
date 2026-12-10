package com.example.timetoeat.global.config;

import com.example.timetoeat.global.error.exception.CustomExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** SB-1: 본문 1 MiB 를 넘으면 컨트롤러에 닿기 전에 413. 길이를 모르는(chunked) 본문도 413. */
class RequestBodyLimitFilterTest {

    static final AtomicInteger calls = new AtomicInteger();

    @RestController
    static class Echo {
        @PostMapping(value = "/echo", consumes = MediaType.APPLICATION_JSON_VALUE)
        String echo(@RequestBody Map<String, Object> body) {
            calls.incrementAndGet();
            return "ok";
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        calls.set(0);
        mvc = MockMvcBuilders.standaloneSetup(new Echo())
                .addFilters(new RequestBodyLimitFilter())
                .setControllerAdvice(new CustomExceptionHandler()).build();
    }

    private static byte[] json(int contentChars) {
        return ("{\"content\":\"" + "a".repeat(contentChars) + "\"}").getBytes(StandardCharsets.UTF_8);
    }

    /** Content-Length 없이(chunked) 보낸 것처럼 만든다. */
    private static RequestPostProcessor chunked(byte[] body) {
        return req -> {
            var r = new MockHttpServletRequest(req.getServletContext(), "POST", "/echo") {
                @Override public int getContentLength() { return -1; }
                @Override public long getContentLengthLong() { return -1; }
            };
            r.setContentType(MediaType.APPLICATION_JSON_VALUE);
            r.setContent(body);
            return r;
        };
    }

    @Test
    void bodyOverLimitWithContentLengthIs413AndNeverReachesController() throws Exception {
        mvc.perform(post("/echo").contentType(MediaType.APPLICATION_JSON).content(json(2 * 1024 * 1024)))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_017"));
        assertThat(calls.get()).isZero();
    }

    @Test
    void chunkedBodyOverLimitIs413() throws Exception {
        mvc.perform(post("/echo").with(chunked(json(2 * 1024 * 1024))))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_017"));
        assertThat(calls.get()).isZero();
    }

    @Test
    void bodyUnderLimitPasses() throws Exception {
        mvc.perform(post("/echo").contentType(MediaType.APPLICATION_JSON).content(json(900 * 1024)))
                .andExpect(status().isOk());
        mvc.perform(post("/echo").with(chunked(json(900 * 1024))))
                .andExpect(status().isOk());
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void brokenJsonUnderLimitIsStill400() throws Exception {
        mvc.perform(post("/echo").with(chunked("{\"content\":".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_001"));
    }
}
