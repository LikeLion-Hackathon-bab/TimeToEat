package com.example.timetoeat.global.error.exception;

import jakarta.validation.constraints.Positive;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.validation.annotation.Validated;
import org.springframework.validation.beanvalidation.MethodValidationInterceptor;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 클라이언트가 잘못 보낸 요청은 500이 아니라 알맞은 4xx 로 답한다. */
class CustomExceptionHandlerStatusTest {

    @RestController
    static class Probe {
        @GetMapping("/probe/{id}")
        String byId(@PathVariable @Positive Long id) { return "ok"; }

        @PostMapping(value = "/probe/json", consumes = MediaType.APPLICATION_JSON_VALUE)
        String json(@RequestBody Map<String, Object> body) { return "ok"; }

        @GetMapping("/probe/conflict")
        String conflict() { throw new org.springframework.web.ErrorResponseException(org.springframework.http.HttpStatus.CONFLICT); }

        @GetMapping("/probe/room-unavailable")
        String roomUnavailable() {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "대기실 연결을 다시 시도해 주세요.",
                    new java.net.ConnectException("socket down"));
        }

        @GetMapping("/probe/no-connection")
        String noConnection() {
            throw new org.springframework.transaction.CannotCreateTransactionException("Could not open JPA EntityManager",
                    new java.sql.SQLTransientConnectionException("HikariPool-1 - Connection is not available"));
        }

        @GetMapping("/probe/boom")
        String boom() { throw new IllegalStateException("bug"); }
    }

    /** 실제 컨트롤러처럼 클래스에 @Validated 를 붙이면 AOP 검증이 ConstraintViolationException 을 던진다. */
    @Validated
    @RestController
    static class ValidatedProbe {
        @GetMapping("/validated/{id}")
        public String byId(@PathVariable @Positive Long id) { return "ok"; }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        var proxy = new ProxyFactory(new ValidatedProbe());
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new MethodValidationInterceptor((jakarta.validation.Validator) validator));
        mvc = MockMvcBuilders.standaloneSetup(new Probe(), proxy.getProxy())
                .setValidator(validator)
                .setControllerAdvice(new CustomExceptionHandler()).build();
    }

    @Test void nonPositivePathVariableIs400() throws Exception {
        mvc.perform(get("/probe/0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_001"));
    }

    @Test void wrongContentTypeIs415() throws Exception {
        mvc.perform(post("/probe/json").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("REQUEST_009"));
    }

    @Test void nonPositivePathVariableOnValidatedControllerIs400() throws Exception {
        mvc.perform(get("/validated/0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_001"));
        mvc.perform(get("/validated/3")).andExpect(status().isOk());
    }

    @Test void otherSpringClientErrorKeepsItsStatus() throws Exception {
        mvc.perform(get("/probe/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("HTTP_409"))
                .andExpect(jsonPath("$.message").value(CustomExceptionHandler.defaultMessage(409)));
    }

    @Test void realBugIsStill500() throws Exception {
        mvc.perform(get("/probe/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("RESPONSE_001"));
    }

    @Test void validJsonStillWorks() throws Exception {
        mvc.perform(post("/probe/json").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
    }

    @Test void serverSideResponseStatusKeepsMessageAndAddsRetryAfter() throws Exception {
        mvc.perform(get("/probe/room-unavailable"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(jsonPath("$.message").value("대기실 연결을 다시 시도해 주세요."));
    }

    @Test void noDbConnectionIs503NotUnknownError() throws Exception {
        mvc.perform(get("/probe/no-connection"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(jsonPath("$.code").value("HTTP_503"));
    }
}
