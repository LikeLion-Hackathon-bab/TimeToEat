package com.example.timetoeat.global.event;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 지금 트랜잭션이 커밋된 뒤에 할 일을 건다. 롤백되면 하지 않는다.
 * 트랜잭션(동기화)이 없을 때 어떻게 할지는 부르는 쪽이 {@link NoTransaction} 으로 고른다.
 * (Spring 의 {@code @TransactionalEventListener(fallbackExecution = ...)} 와 같은 선택이다.)
 */
public final class AfterCommit {

    /** 트랜잭션 동기화가 없을 때. */
    public enum NoTransaction {
        /** 바로 실행한다. 캐시 지우기처럼 트랜잭션 밖에서 불려도 해야 하는 일. */
        RUN_NOW,
        /** IllegalStateException. 반드시 트랜잭션 안에서 불려야 하는 일(커밋 전에 외부에 알리면 안 되는 일). */
        FAIL
    }

    private AfterCommit() {
    }

    public static void run(NoTransaction whenNone, Runnable task) {
        if (whenNone == NoTransaction.RUN_NOW && !TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        // 동기화가 없으면 registerSynchronization 이 IllegalStateException 을 낸다(FAIL).
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                task.run();
            }
        });
    }
}
