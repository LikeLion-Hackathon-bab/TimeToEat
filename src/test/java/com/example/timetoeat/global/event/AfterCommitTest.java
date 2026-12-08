package com.example.timetoeat.global.event;

import com.example.timetoeat.global.event.AfterCommit.NoTransaction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AfterCommitTest {
    private final AtomicInteger runs = new AtomicInteger();

    @AfterEach
    void clear() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @ParameterizedTest
    @EnumSource(NoTransaction.class)
    void inTransactionRunsOnceAfterCommit(NoTransaction mode) {
        TransactionSynchronizationManager.initSynchronization();
        AfterCommit.run(mode, runs::incrementAndGet);
        assertEquals(0, runs.get(), "커밋 전에는 실행하지 않는다");
        TransactionSynchronizationUtils.triggerAfterCommit();
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        assertEquals(1, runs.get());
    }

    @ParameterizedTest
    @EnumSource(NoTransaction.class)
    void rollbackDoesNotRun(NoTransaction mode) {
        TransactionSynchronizationManager.initSynchronization();
        AfterCommit.run(mode, runs::incrementAndGet);
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        assertEquals(0, runs.get());
    }

    @Test
    void withoutTransactionRunNowRunsImmediately() {
        AfterCommit.run(NoTransaction.RUN_NOW, runs::incrementAndGet);
        assertEquals(1, runs.get());
    }

    @Test
    void withoutTransactionFailThrowsAndDoesNotRun() {
        assertThrows(IllegalStateException.class, () -> AfterCommit.run(NoTransaction.FAIL, runs::incrementAndGet));
        assertEquals(0, runs.get());
    }
}
