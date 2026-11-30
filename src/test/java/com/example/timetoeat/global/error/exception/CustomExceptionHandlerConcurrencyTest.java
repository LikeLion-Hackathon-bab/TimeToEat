package com.example.timetoeat.global.error.exception;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.sql.SQLException;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #401: 동시 요청 충돌·잠금 대기 초과·Redis 끊김은 500 이 아니라 409·503 으로 답한다. */
class CustomExceptionHandlerConcurrencyTest {

    @RestController
    static class Probe {
        @GetMapping("/probe/unique")
        String unique() {
            // 응답·로그에 값(이메일 등)이 새지 않는지 본다
            throw new DataIntegrityViolationException("could not execute statement",
                    new org.hibernate.exception.ConstraintViolationException("Duplicate entry 'secret@mail.test' for key 'member.uk_email'",
                            new SQLException("Duplicate entry 'secret@mail.test' for key 'member.uk_email'", "23000", 1062), "member.uk_email"));
        }

        @GetMapping("/probe/fk")
        String fk() { throw new DataIntegrityViolationException("x", new SQLException("Cannot add or update a child row", "23000", 1452)); }

        @GetMapping("/probe/too-long")
        String tooLong() { throw new DataIntegrityViolationException("x", new SQLException("Data too long for column 'nickname'", "22001", 1406)); }

        @GetMapping("/probe/not-null")
        String notNull() { throw new DataIntegrityViolationException("x", new SQLException("Column 'name' cannot be null", "23000", 1048)); }

        @GetMapping("/probe/redisson-script")
        String redissonScript() { throw new org.redisson.client.RedisException("ERR Error running script"); }

        @GetMapping("/probe/query-timeout")
        String queryTimeout() { throw new org.springframework.dao.QueryTimeoutException("Redis command timed out"); }

        @GetMapping("/probe/stale")
        String stale() { throw new ObjectOptimisticLockingFailureException(Object.class, 1L); }

        @GetMapping("/probe/lock-wait")
        String lockWait() { throw new CannotAcquireLockException("Lock wait timeout exceeded", new SQLException("x", "40001", 1205)); }

        @GetMapping("/probe/deadlock")
        String deadlock() { throw new PessimisticLockingFailureException("Deadlock found", new SQLException("x", "40001", 1213)); }

        @GetMapping("/probe/jpa-lock")
        String jpaLock() { throw new jakarta.persistence.LockTimeoutException("timeout"); }

        @GetMapping("/probe/redis")
        String redis() { throw new RedisConnectionFailureException("Unable to connect to Redis"); }

        @GetMapping("/probe/redisson")
        String redisson() { throw new org.redisson.client.RedisConnectionException("Unable to connect"); }

        @GetMapping("/probe/redisson-timeout")
        String redissonTimeout() { throw new org.redisson.client.RedisTimeoutException("timeout"); }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Probe())
                .setControllerAdvice(new CustomExceptionHandler()).build();
    }

    @Test void uniqueKeyRaceIs409WithoutLeakingValues() throws Exception {
        mvc.perform(get("/probe/unique"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("HTTP_409"))
                .andExpect(jsonPath("$.message").value(not(containsString("이미"))))
                .andExpect(content().string(not(containsString("secret@mail.test"))))
                .andExpect(content().string(not(containsString("Duplicate"))));
    }

    @Test void foreignKeyRaceIs409() throws Exception {
        mvc.perform(get("/probe/fk")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HTTP_409"));
    }

    /** 길이 초과·NOT NULL 은 동시성 충돌이 아니라 버그라 409 로 덮지 않는다. */
    @Test void otherIntegrityViolationsStay500() throws Exception {
        for (String p : new String[]{"/probe/too-long", "/probe/not-null"}) {
            mvc.perform(get(p)).andExpect(status().isInternalServerError());
        }
    }

    /** 연결 실패·시간 초과가 아닌 Redisson 오류(스크립트 오류 등)는 503 으로 덮지 않는다. */
    @Test void redissonCommandErrorStays500() throws Exception {
        mvc.perform(get("/probe/redisson-script")).andExpect(status().isInternalServerError());
    }

    @Test void queryTimeoutIs503() throws Exception {
        mvc.perform(get("/probe/query-timeout")).andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"));
    }

    @Test void staleUpdateIs409() throws Exception {
        mvc.perform(get("/probe/stale")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HTTP_409"));
    }

    @Test void lockWaitTimeoutIs503WithRetryAfter() throws Exception {
        for (String p : new String[]{"/probe/lock-wait", "/probe/deadlock", "/probe/jpa-lock"}) {
            mvc.perform(get(p))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "1"))
                    .andExpect(jsonPath("$.code").value("HTTP_503"))
                    .andExpect(jsonPath("$.message").value("잠시 후 다시 시도해 주세요."));
        }
    }

    @Test void redisDownIs503WithRetryAfter() throws Exception {
        for (String p : new String[]{"/probe/redis", "/probe/redisson", "/probe/redisson-timeout"}) {
            mvc.perform(get(p))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().exists("Retry-After"))
                    .andExpect(jsonPath("$.code").value("HTTP_503"));
        }
    }
}
