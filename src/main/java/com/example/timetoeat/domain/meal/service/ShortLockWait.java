package com.example.timetoeat.domain.meal.service;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.function.Supplier;

/**
 * 현재 트랜잭션 연결의 MySQL 잠금 대기 제한(innodb_lock_wait_timeout)을 잠깐 줄였다가 되돌린다.
 * 글 작성 뒤 리스너는 요청 스레드에서 돌기 때문에, 기본값 50초를 다 기다리면 글 작성 응답이 그만큼 늦어진다.
 * MySQL이 아니면(H2 시험) 그대로 실행만 한다. 트랜잭션 안에서 불러야 같은 연결에 적용된다.
 */
@Component
@RequiredArgsConstructor
public class ShortLockWait {

    private final JdbcTemplate jdbc;
    private volatile Boolean mysql;

    public <T> T run(int seconds, Supplier<T> work) {
        if (!isMySql()) return work.get();
        Integer previous = jdbc.queryForObject("select @@session.innodb_lock_wait_timeout", Integer.class);
        jdbc.execute("set session innodb_lock_wait_timeout = " + seconds);
        try {
            return work.get();
        } finally {
            // 연결은 풀로 돌아가 다른 요청이 쓰므로 반드시 되돌린다.
            jdbc.execute("set session innodb_lock_wait_timeout = " + previous);
        }
    }

    private boolean isMySql() {
        Boolean m = mysql;
        if (m == null) {
            try {
                m = jdbc.execute((ConnectionCallback<Boolean>) c ->
                        c.getMetaData().getDatabaseProductName().toLowerCase().contains("mysql"));
            } catch (DataAccessException e) {
                m = false;
            }
            mysql = m;
        }
        return Boolean.TRUE.equals(m);
    }

    /** MySQL 교착(오류 1213)인지. 잠금 대기 시간 초과(1205)는 아니다. 둘 다 SQLSTATE 40001이라 오류 번호로 가른다. */
    public static boolean isDeadlock(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof SQLException se && se.getErrorCode() == 1213) return true;
            if (c.getCause() == c) break;
        }
        return false;
    }
}
