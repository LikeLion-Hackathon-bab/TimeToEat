package com.example.timetoeat.domain.meal.service;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShortLockWaitTest {
    @Test
    void onlyDeadlockIsRetryable() {
        // MySQL은 교착(1213)과 잠금 대기 시간 초과(1205)를 둘 다 SQLSTATE 40001로 보낸다
        var deadlock = new CannotAcquireLockException("x", new RuntimeException(new SQLException("Deadlock found", "40001", 1213)));
        var timeout = new CannotAcquireLockException("x", new RuntimeException(new SQLException("Lock wait timeout exceeded", "40001", 1205)));
        assertTrue(ShortLockWait.isDeadlock(deadlock));
        assertFalse(ShortLockWait.isDeadlock(timeout));
        assertFalse(ShortLockWait.isDeadlock(new CannotAcquireLockException("no cause")));
    }
}
