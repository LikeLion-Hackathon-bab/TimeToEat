package com.example.timetoeat.domain.notification.listener;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * 잠시 뒤 다시 하면 될 수 있는 DB 오류인지 본다.
 * 잠금 대기 초과·교착·쿼리 시간 초과(TransientDataAccessException), 연결을 못 얻음(CannotCreateTransactionException),
 * 쓰던 연결이 끊김(DataAccessResourceFailureException, RecoverableDataAccessException).
 * 중복 키·제약 위반 같은 오류는 다시 해도 같아서 넣지 않는다.
 */
final class TransientDbFailure {
    private TransientDbFailure() {
    }

    static boolean is(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof TransientDataAccessException
                    || t instanceof RecoverableDataAccessException
                    || t instanceof DataAccessResourceFailureException
                    || t instanceof CannotCreateTransactionException
                    // Spring 이 Uncategorized·JpaSystemException 으로 감싼 JDBC 일시 오류
                    || t instanceof java.sql.SQLTransientException
                    || t instanceof java.sql.SQLRecoverableException) {
                return true;
            }
        }
        return false;
    }
}
